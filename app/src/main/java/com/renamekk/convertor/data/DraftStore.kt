package com.renamekk.convertor.data

import android.net.Uri
import com.renamekk.convertor.core.DocFormat
import com.renamekk.convertor.core.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * A draft is the in-progress edit of one document, persisted so that a crash, a
 * low-memory kill or a force-stop cannot lose the user's work.
 *
 * The draft lives entirely in app-private storage: the user's original file is never
 * written to as part of autosave.
 */
data class Draft(
    val id: String,
    val sourceUri: String?,
    val displayName: String,
    val format: DocFormat,
    val payload: File,
    val updatedAt: Long,
    val closedCleanly: Boolean,
) {
    val parsedSourceUri: Uri? get() = sourceUri?.let(Uri::parse)
}

class DraftStore(private val workspace: Workspace) {

    private fun metaFile(id: String) = File(workspace.drafts, "$id.json")
    private fun payloadFile(id: String, format: DocFormat) = File(workspace.drafts, "$id.${format.extension}")

    fun payloadFor(id: String, format: DocFormat): File = payloadFile(id, format)

    /**
     * Persists the current working bytes. [write] receives the payload file to fill in;
     * it is written to a sibling temp first so a crash mid-autosave cannot corrupt the
     * previous good draft.
     */
    suspend fun save(
        id: String,
        sourceUri: Uri?,
        displayName: String,
        format: DocFormat,
        write: (File) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val payload = payloadFile(id, format)
        val tmp = File(workspace.drafts, "$id.${format.extension}.tmp")
        write(tmp)
        if (!tmp.exists() || tmp.length() == 0L) {
            tmp.delete()
            return@withContext
        }
        if (payload.exists()) payload.delete()
        tmp.renameTo(payload)

        metaFile(id).writeText(
            JSONObject()
                .put("id", id)
                .put("uri", sourceUri?.toString())
                .put("name", displayName)
                .put("format", format.name)
                .put("at", System.currentTimeMillis())
                .put("clean", false)
                .toString(),
        )
    }

    /** Marks the draft as intentionally finished, so it is not offered for recovery. */
    suspend fun markClosed(id: String) = withContext(Dispatchers.IO) {
        val meta = metaFile(id)
        if (!meta.exists()) return@withContext
        val json = runCatching { JSONObject(meta.readText()) }.getOrNull() ?: return@withContext
        meta.writeText(json.put("clean", true).toString())
    }

    suspend fun discard(id: String) = withContext(Dispatchers.IO) {
        metaFile(id).delete()
        DocFormat.entries.forEach { payloadFile(id, it).delete() }
    }

    /** Drafts left behind by a crash or a force-stop. */
    suspend fun pendingRecoveries(): List<Draft> = withContext(Dispatchers.IO) {
        workspace.drafts.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { readMeta(it) }
            ?.filter { !it.closedCleanly && it.payload.exists() && it.payload.length() > 0 }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    suspend fun purgeClosed() = withContext(Dispatchers.IO) {
        workspace.drafts.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { readMeta(it) }
            ?.filter { it.closedCleanly }
            ?.forEach { draft ->
                metaFile(draft.id).delete()
                draft.payload.delete()
            }
    }

    private fun readMeta(file: File): Draft? = runCatching {
        val json = JSONObject(file.readText())
        val format = DocFormat.entries.firstOrNull { it.name == json.optString("format") } ?: return null
        val id = json.optString("id")
        Draft(
            id = id,
            sourceUri = json.optString("uri").takeIf { it.isNotEmpty() && it != "null" },
            displayName = json.optString("name"),
            format = format,
            payload = payloadFile(id, format),
            updatedAt = json.optLong("at"),
            closedCleanly = json.optBoolean("clean", false),
        )
    }.getOrNull()
}
