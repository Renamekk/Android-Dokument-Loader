package com.renamekk.convertor.data

import android.content.Context
import android.net.Uri
import com.renamekk.convertor.core.DocFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RecentEntry(
    val uri: String,
    val displayName: String,
    val format: DocFormat,
    val lastOpenedAt: Long,
    val sizeBytes: Long,
) {
    val parsedUri: Uri get() = Uri.parse(uri)
}

/**
 * The recent-documents list. Removing an entry removes only the history record — the
 * document on disk is never touched.
 */
class RecentsStore(context: Context) {

    private val file = File(context.filesDir, "recents.json")
    private val state = MutableStateFlow<List<RecentEntry>>(emptyList())
    val entries: StateFlow<List<RecentEntry>> = state.asStateFlow()

    init {
        state.value = runCatching { read() }.getOrDefault(emptyList())
    }

    suspend fun record(uri: Uri, displayName: String, format: DocFormat, sizeBytes: Long) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val updated = buildList {
                add(RecentEntry(uri.toString(), displayName, format, now, sizeBytes))
                addAll(state.value.filterNot { it.uri == uri.toString() })
            }.take(MAX_ENTRIES)
            state.value = updated
            write(updated)
        }

    /** Forgets the history entry only. */
    suspend fun forget(uri: String) = withContext(Dispatchers.IO) {
        val updated = state.value.filterNot { it.uri == uri }
        state.value = updated
        write(updated)
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        state.value = emptyList()
        write(emptyList())
    }

    private fun read(): List<RecentEntry> {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        return buildList {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val format = DocFormat.entries.firstOrNull { it.name == o.optString("format") } ?: continue
                add(
                    RecentEntry(
                        uri = o.optString("uri"),
                        displayName = o.optString("name"),
                        format = format,
                        lastOpenedAt = o.optLong("at"),
                        sizeBytes = o.optLong("size", -1),
                    ),
                )
            }
        }.sortedByDescending { it.lastOpenedAt }
    }

    private fun write(list: List<RecentEntry>) {
        val array = JSONArray()
        list.forEach { e ->
            array.put(
                JSONObject()
                    .put("uri", e.uri)
                    .put("name", e.displayName)
                    .put("format", e.format.name)
                    .put("at", e.lastOpenedAt)
                    .put("size", e.sizeBytes),
            )
        }
        runCatching { file.writeText(array.toString()) }
    }

    private companion object {
        const val MAX_ENTRIES = 40
    }
}
