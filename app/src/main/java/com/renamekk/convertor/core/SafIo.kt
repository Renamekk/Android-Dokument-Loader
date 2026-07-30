package com.renamekk.convertor.core

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Metadata we can learn about a content URI without reading the whole stream. */
data class DocumentMeta(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val declaredMime: String?,
    val writable: Boolean,
)

/** An opened document the rest of the app works against. */
data class DocumentRef(
    val uri: Uri,
    val displayName: String,
    val format: DocFormat,
    val sizeBytes: Long,
    val writable: Boolean,
) {
    val baseName: String get() = displayName.substringBeforeLast('.', displayName)
}

object SafIo {
    private const val TAG = "SafIo"

    /** Hard ceiling; above this we refuse rather than risk an OOM kill. */
    const val MAX_DOCUMENT_BYTES = 512L * 1024 * 1024

    fun queryMeta(context: Context, uri: Uri): DocumentMeta {
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long = -1
        var flags = 0
        var mime: String? = runCatching { resolver.getType(uri) }.getOrNull()

        val projection = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        var cursor: Cursor? = null
        try {
            cursor = resolver.query(uri, projection, null, null, null)
        } catch (e: Exception) {
            // Some providers reject unknown columns; retry with the openable subset.
            Log.d(TAG, "full projection rejected for $uri: ${e.message}")
            cursor = runCatching {
                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null, null, null,
                )
            }.getOrNull()
        }
        cursor?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                    ?.let { if (!c.isNull(it)) name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }
                    ?.let { if (!c.isNull(it)) size = c.getLong(it) }
                c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS).takeIf { it >= 0 }
                    ?.let { if (!c.isNull(it)) flags = c.getInt(it) }
                c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE).takeIf { it >= 0 }
                    ?.let { if (!c.isNull(it)) mime = c.getString(it) }
            }
        }

        if (name == null && uri.scheme == ContentResolver.SCHEME_FILE) {
            name = uri.lastPathSegment
            if (size < 0) size = uri.path?.let { File(it).length() } ?: -1
        }

        val supportsWriteFlag = flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
        val writable = when {
            uri.scheme == ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).canWrite() } ?: false
            supportsWriteFlag -> true
            flags != 0 -> false // provider reported flags and write was not among them
            else -> hasWriteGrant(context, uri) && probeWritable(resolver, uri)
        }

        return DocumentMeta(
            uri = uri,
            displayName = name ?: "document",
            sizeBytes = size,
            declaredMime = mime,
            writable = writable,
        )
    }

    private fun hasWriteGrant(context: Context, uri: Uri): Boolean {
        val granted = context.checkUriPermission(
            uri,
            android.os.Process.myPid(),
            android.os.Process.myUid(),
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        return granted == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /**
     * Opens in "rw" — which, unlike "w", never truncates — purely to learn whether the
     * provider will let us write later.
     */
    private fun probeWritable(resolver: ContentResolver, uri: Uri): Boolean = try {
        resolver.openFileDescriptor(uri, "rw")?.use { true } ?: false
    } catch (e: Exception) {
        false
    }

    /** Keeps access across process death when the provider allows it. */
    fun takePersistablePermission(context: Context, uri: Uri, writable: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            // Expected for one-shot grants (mail attachments, messengers). We still work
            // with the document for the lifetime of this task via the cached copy.
            Log.d(TAG, "non-persistable grant for $uri")
        }
    }

    fun hasPersistedPermission(context: Context, uri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun openInput(context: Context, uri: Uri): InputStream =
        try {
            context.contentResolver.openInputStream(uri)
                ?: throw DocError.SourceUnavailable("provider returned no stream")
        } catch (e: FileNotFoundException) {
            throw DocError.SourceUnavailable(e.message ?: "not found", e)
        } catch (e: SecurityException) {
            throw DocError.SourceUnavailable("access grant expired", e)
        }

    fun openOutput(context: Context, uri: Uri, truncate: Boolean = true): OutputStream =
        try {
            context.contentResolver.openOutputStream(uri, if (truncate) "wt" else "w")
                ?: throw DocError.ReadOnly("provider returned no output stream")
        } catch (e: FileNotFoundException) {
            throw DocError.ReadOnly(e.message ?: "not writable")
        } catch (e: SecurityException) {
            throw DocError.ReadOnly("no write grant")
        } catch (e: UnsupportedOperationException) {
            throw DocError.ReadOnly("provider is read-only")
        }

    /**
     * Copies the document into app-private storage. Everything downstream works on this
     * copy, which is what makes one-shot grants (mail, messengers) behave like real files
     * and guarantees we never write to the original by accident.
     */
    @Throws(DocError::class)
    fun copyToWorkspace(context: Context, uri: Uri, target: File, maxBytes: Long = MAX_DOCUMENT_BYTES): Long {
        target.parentFile?.mkdirs()
        var total = 0L
        try {
            openInput(context, uri).use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            throw DocError.TooLarge(total, maxBytes)
                        }
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
        } catch (e: DocError) {
            target.delete()
            throw e
        } catch (e: IOException) {
            target.delete()
            throw DocError.Io("copy failed: ${e.message}", e)
        }
        return total
    }

    /** Reads the first bytes for content sniffing without consuming the whole document. */
    fun readHead(context: Context, uri: Uri, len: Int = DocFormat.SNIFF_LEN): Pair<ByteArray, Int> {
        val buf = ByteArray(len)
        var read = 0
        openInput(context, uri).use { input ->
            while (read < len) {
                val n = input.read(buf, read, len - read)
                if (n <= 0) break
                read += n
            }
        }
        return buf to read
    }

    /**
     * Resolves a URI handed to us by any app into a supported document, or fails with a
     * precise reason. Never guesses a format we cannot actually open.
     */
    @Throws(DocError::class)
    fun resolveDocument(context: Context, uri: Uri, intentMime: String? = null): DocumentRef {
        val meta = queryMeta(context, uri)
        val (head, headLen) = try {
            readHead(context, uri)
        } catch (e: DocError) {
            throw e
        }
        val format = DocFormat.resolve(head, headLen, meta.declaredMime ?: intentMime, meta.displayName)
            ?: throw DocError.UnsupportedFormat(meta.declaredMime ?: meta.displayName.substringAfterLast('.', ""))

        if (meta.sizeBytes > MAX_DOCUMENT_BYTES) {
            throw DocError.TooLarge(meta.sizeBytes, MAX_DOCUMENT_BYTES)
        }
        return DocumentRef(
            uri = uri,
            displayName = ensureExtension(meta.displayName, format),
            format = format,
            sizeBytes = meta.sizeBytes,
            writable = meta.writable,
        )
    }

    fun ensureExtension(name: String, format: DocFormat): String {
        val current = name.substringAfterLast('.', "").lowercase()
        return if (current == format.extension) name else "$name.${format.extension}"
    }

    fun replaceExtension(name: String, format: DocFormat): String {
        val base = name.substringBeforeLast('.', name)
        return "$base.${format.extension}"
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(stream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
