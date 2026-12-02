package app.quandian.data.prefs

import android.content.Context
import app.quandian.ui.reader.NovelPreferenceStore

/** PDF uses format:id. The other dedicated readers append a field name. */
internal fun formatPositionDocumentId(key: String): String? =
    key.split(':', limit = 3).getOrNull(1)

internal fun removeDocumentPreferences(context: Context, ids: Set<String>) {
    NovelPreferenceStore(context).removeDocuments(ids)
    val positions = context.getSharedPreferences("format-reading-position", Context.MODE_PRIVATE)
    val editor = positions.edit()
    for (key in positions.all.keys) {
        if (formatPositionDocumentId(key) in ids) editor.remove(key)
    }
    editor.apply()
}
