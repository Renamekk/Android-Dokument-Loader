package com.renamekk.convertor.core

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * Save pipeline with the property the user cares about most: a failure must never leave
 * the original document damaged or half-written, and "saved" is only reported after the
 * bytes that actually landed on disk have been read back and verified.
 *
 * Sequence:
 *  1. produce the new document into app-private staging;
 *  2. structurally verify the staged file (re-parse it) — a broken result never reaches
 *     the original;
 *  3. snapshot the current target contents into a backup;
 *  4. stream staging -> target;
 *  5. read the target back and compare length + SHA-256 with staging;
 *  6. on any failure in 4-5, restore the target from the backup.
 *
 * Step 3-6 is the best guarantee obtainable through the Storage Access Framework, which
 * offers no rename-into-place primitive across arbitrary providers.
 */
object AtomicSave {
    private const val TAG = "AtomicSave"

    data class Outcome(
        val bytes: Long,
        val sha256: String,
        val warnings: List<DocWarning> = emptyList(),
    )

    /** Thrown internally when a rollback happened; surfaced as a precise DocError. */
    private class WriteFailure(val restored: Boolean, cause: Throwable) : Exception(cause)

    /**
     * @param produce writes the new document into the supplied staging file.
     * @param verify re-parses the staging file and throws if it is not a valid document.
     */
    @Throws(DocError::class)
    fun writeVerified(
        context: Context,
        workspace: Workspace,
        target: Uri,
        format: DocFormat,
        warnings: List<DocWarning> = emptyList(),
        produce: (File) -> Unit,
        verify: (File) -> Unit,
    ): Outcome {
        val staged = workspace.temp("save", format.extension)
        val backup = File(workspace.backups, "backup-${System.currentTimeMillis()}.${format.extension}")

        try {
            // 1. Produce.
            try {
                produce(staged)
            } catch (e: DocError) {
                throw e
            } catch (e: Throwable) {
                throw DocError.Io("could not build the document: ${e.message}", e)
            }
            if (!staged.exists() || staged.length() == 0L) {
                throw DocError.VerificationFailed("writer produced an empty file")
            }

            // 2. Verify before touching the original.
            try {
                verify(staged)
            } catch (e: DocError) {
                throw e
            } catch (e: Throwable) {
                throw DocError.VerificationFailed(e.message ?: e.javaClass.simpleName)
            }

            val stagedHash = SafIo.sha256(staged)
            val stagedLength = staged.length()

            // 3. Snapshot whatever is currently at the target.
            val haveBackup = snapshot(context, target, backup)

            // 4-5. Write, then read back and compare.
            try {
                SafIo.openOutput(context, target, truncate = true).use { out ->
                    staged.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                    out.flush()
                }
                val written = SafIo.openInput(context, target).use { SafIo.sha256(it) }
                if (written != stagedHash) {
                    throw IOException("checksum mismatch after write")
                }
            } catch (e: Throwable) {
                val restored = if (haveBackup) restore(context, target, backup) else false
                Log.w(TAG, "write to $target failed (restored=$restored)", e)
                throw WriteFailure(restored, e)
            }

            return Outcome(stagedLength, stagedHash, warnings)
        } catch (e: WriteFailure) {
            val suffix = if (e.restored) {
                "the original was restored from a backup"
            } else {
                "the original may be incomplete; a backup is kept in the app cache"
            }
            throw DocError.Io("saving failed: ${e.cause?.message ?: "unknown"} — $suffix", e.cause)
        } finally {
            staged.delete()
            // The backup is kept only until the next successful save of anything, so a
            // later manual recovery is still possible if the process died mid-write.
            pruneBackups(workspace)
        }
    }

    /** Copies the current target contents aside. Returns false when there is nothing to back up. */
    private fun snapshot(context: Context, target: Uri, backup: File): Boolean = try {
        SafIo.openInput(context, target).use { input ->
            backup.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
        }
        backup.length() > 0
    } catch (e: Exception) {
        // Brand new file created via ACTION_CREATE_DOCUMENT: nothing to preserve.
        Log.d(TAG, "no pre-existing content at $target: ${e.message}")
        backup.delete()
        false
    }

    private fun restore(context: Context, target: Uri, backup: File): Boolean = try {
        SafIo.openOutput(context, target, truncate = true).use { out ->
            backup.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
            out.flush()
        }
        true
    } catch (e: Exception) {
        Log.e(TAG, "rollback failed for $target", e)
        false
    }

    private fun pruneBackups(workspace: Workspace) {
        val files = workspace.backups.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(3).forEach { it.delete() }
    }
}
