package app.quandian.ui.formats

import android.app.Activity
import android.content.Context
import app.quandian.quandian
import kotlinx.coroutines.launch

internal class OfficePosition(private val activity: Activity, format: String) {
    private val documentId = activity.intent.getStringExtra(LocalReader.DOCUMENT_ID).orEmpty()
    private val preferences = activity.getSharedPreferences("format-reading-position", Context.MODE_PRIVATE)
    private val key = "$format:$documentId:"
    private var lastReadAt = 0L

    fun reading(location: String) {
        if (documentId.isBlank()) return
        val at = maxOf(System.currentTimeMillis(), lastReadAt + 1)
        lastReadAt = at
        val app = activity.quandian
        app.appScope.launch {
            runCatching { app.documents.recordReading(documentId, location, at) }
        }
    }

    fun number(name: String, fallback: Int = 0): Int = preferences.getInt(key + name, fallback)

    fun save(vararg values: Pair<String, Int>) {
        val edit = preferences.edit()
        for ((name,value) in values) edit.putInt(key + name, value)
        edit.apply()
    }
}
