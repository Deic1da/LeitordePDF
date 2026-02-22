package com.melqui.leitordepdf

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class RecentPdfStore(
    private val sharedPreferences: SharedPreferences
) {

    fun getAll(): List<RecentPdfItem> {
        val raw = sharedPreferences.getString(KEY_RECENT_ITEMS, null) ?: return emptyList()
        return runCatching {
            val jsonArray = JSONArray(raw)
            buildList {
                for (index in 0 until jsonArray.length()) {
                    val obj = jsonArray.optJSONObject(index) ?: continue
                    val uri = obj.optString(KEY_URI, "")
                    val displayName = obj.optString(KEY_DISPLAY_NAME, "")
                    val lastOpenedAt = obj.optLong(KEY_LAST_OPENED_AT, 0L)
                    if (uri.isNotBlank() && displayName.isNotBlank()) {
                        add(RecentPdfItem(uri = uri, displayName = displayName, lastOpenedAt = lastOpenedAt))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun addOrUpdate(uri: String, displayName: String) {
        val updated = getAll()
            .filterNot { it.uri == uri }
            .toMutableList()
            .apply {
                add(
                    0,
                    RecentPdfItem(
                        uri = uri,
                        displayName = displayName,
                        lastOpenedAt = System.currentTimeMillis()
                    )
                )
                if (size > MAX_ITEMS) {
                    subList(MAX_ITEMS, size).clear()
                }
            }
        persist(updated)
    }

    fun remove(uri: String) {
        val updated = getAll().filterNot { it.uri == uri }
        persist(updated)
    }

    private fun persist(items: List<RecentPdfItem>) {
        val jsonArray = JSONArray()
        items.forEach { item ->
            jsonArray.put(
                JSONObject().apply {
                    put(KEY_URI, item.uri)
                    put(KEY_DISPLAY_NAME, item.displayName)
                    put(KEY_LAST_OPENED_AT, item.lastOpenedAt)
                }
            )
        }
        sharedPreferences.edit().putString(KEY_RECENT_ITEMS, jsonArray.toString()).apply()
    }

    companion object {
        private const val KEY_RECENT_ITEMS = "recent_pdfs"
        private const val KEY_URI = "uri"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_LAST_OPENED_AT = "last_opened_at"
        private const val MAX_ITEMS = 12
    }
}
