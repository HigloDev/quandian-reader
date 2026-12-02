package app.quandian.ui.reader

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import app.quandian.core.model.DocKind
import kotlinx.serialization.Serializable

internal enum class NovelPaper(val label: String, val page: Color, val ink: Color, val muted: Color, val surface: Color, val accent: Color) {
    IVORY("米白", Color(0xFFF7F5EF), Color(0xFF332F2A), Color(0xFF706B61), Color(0xFFFFFDF8), Color(0xFF864E36)),
    PARCHMENT("羊皮纸", Color(0xFFF1E2C5), Color(0xFF3E3428), Color(0xFF73654E), Color(0xFFF9EFD8), Color(0xFF814721)),
    BEAN("绿豆沙", Color(0xFFDBE8CF), Color(0xFF293A2C), Color(0xFF596A55), Color(0xFFF0F5E9), Color(0xFF3C6247)),
    NIGHT("夜间", Color(0xFF101111), Color(0xFFAAAAA4), Color(0xFF8A8C86), Color(0xFF212321), Color(0xFFD2AD8C)),
}

internal enum class NovelFace(val label: String, val native: Typeface) {
    SERIF("衬线", Typeface.SERIF), SANS("无衬线", Typeface.SANS_SERIF), MONO("等宽", Typeface.MONOSPACE)
}

internal enum class NovelSpacing(val label: String, val height: Float, val tracking: Float) {
    COMPACT("紧凑", 1.40f, 0f), NORMAL("适中", 1.65f, .035f), LOOSE("宽松", 1.95f, .08f)
}

@Serializable
internal data class NovelPreferences(
    val size: Int = 20,
    val face: NovelFace = NovelFace.SERIF,
    val line: NovelSpacing = NovelSpacing.NORMAL,
    val tracking: NovelSpacing = NovelSpacing.NORMAL,
    val daylight: NovelPaper = NovelPaper.PARCHMENT,
    val night: Boolean = false,
    val turn: NovelTurn = NovelTurn.COVER,
    val brightness: Float = -1f,
) {
    val palette get() = if (night) NovelPaper.NIGHT else daylight
}

@Serializable
internal data class SavedReaderState(
    val styles: Map<DocKind, NovelPreferences> = emptyMap(),
    val bookmarks: Map<String, List<Int>> = emptyMap(),
    val modes: Map<String, Boolean> = emptyMap(),
)

internal class NovelPreferenceStore(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("novel_reader", Context.MODE_PRIVATE)
    private val modes = context.applicationContext.getSharedPreferences("reader_modes", Context.MODE_PRIVATE)

    fun read(kind: DocKind): NovelPreferences {
        val key = kind.name + "."
        fun <E : Enum<E>> enum(keyName: String, values: Array<E>, default: E): E =
            values.firstOrNull { it.name == store.getString(key + keyName, null) } ?: default
        val paper = enum("paper", NovelPaper.values(), NovelPaper.PARCHMENT)
        return NovelPreferences(
            size = store.getInt(key + "size", 20).coerceIn(12, 48),
            face = enum("font", NovelFace.values(), NovelFace.SERIF),
            line = enum("line", NovelSpacing.values(), NovelSpacing.NORMAL),
            tracking = enum("tracking", NovelSpacing.values(), NovelSpacing.NORMAL),
            daylight = paper.takeUnless { it == NovelPaper.NIGHT } ?: NovelPaper.PARCHMENT,
            night = store.getBoolean(key + "night", false),
            turn = enum("turn", NovelTurn.values(), NovelTurn.COVER),
            brightness = store.getFloat(key + "brightness", -1f).let { if (it >= 0f) it.coerceIn(.03f,1f) else -1f },
        )
    }

    fun save(kind: DocKind, prefs: NovelPreferences) {
        store.edit().apply { writeStyle(kind, prefs) }.apply()
    }

    private fun SharedPreferences.Editor.writeStyle(kind: DocKind, prefs: NovelPreferences) {
        val key = kind.name + "."
        putInt(key + "size", prefs.size).putString(key + "font", prefs.face.name)
            .putString(key + "line", prefs.line.name).putString(key + "tracking", prefs.tracking.name)
            .putString(key + "paper", prefs.daylight.name).putBoolean(key + "night", prefs.night)
            .putString(key + "turn", prefs.turn.name).putFloat(key + "brightness", prefs.brightness)
    }

    fun snapshot(docIds: Set<String>, includeStyles: Boolean = true): SavedReaderState? {
        val keys = store.all.keys
        val styles = if (includeStyles) {
            DocKind.entries.filter { kind -> keys.any { it.startsWith(kind.name + ".") } }.associateWith(::read)
        } else emptyMap()
        val savedBookmarks = docIds.filter { "marks.$it" in keys }.associateWith(::bookmarks).filterValues { it.isNotEmpty() }
        val savedModes = docIds.filter(modes::contains).associateWith { modes.getBoolean(it, false) }
        if (styles.isEmpty() && savedBookmarks.isEmpty() && savedModes.isEmpty()) return null
        return SavedReaderState(styles, savedBookmarks, savedModes)
    }

    fun restore(state: SavedReaderState, documentIds: Map<String, String>): Boolean {
        val editor = store.edit()
        for ((kind, style) in state.styles) editor.writeStyle(kind, style)
        for ((sourceId, incoming) in state.bookmarks) {
            val target = documentIds.getValue(sourceId)
            val combined = (bookmarks(target) + incoming).map(Int::toString).toSet()
            editor.putStringSet("marks." + target, combined)
        }
        val modeEditor = modes.edit()
        for ((sourceId, inNovel) in state.modes) modeEditor.putBoolean(documentIds.getValue(sourceId), inNovel)
        val savedStyles = editor.commit()
        return modeEditor.commit() && savedStyles
    }

    fun bookmarks(docId: String): List<Int> = store.getStringSet("marks." + docId, emptySet()).orEmpty()
        .mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.sorted()

    fun removeDocuments(ids: Set<String>) {
        val bookmarkEditor = store.edit()
        val modeEditor = modes.edit()
        ids.forEach { id ->
            bookmarkEditor.remove("marks.$id")
            modeEditor.remove(id)
        }
        bookmarkEditor.apply()
        modeEditor.apply()
    }

    fun setBookmark(docId: String, offset: Int, present: Boolean): List<Int> {
        val marks = bookmarks(docId).toMutableSet()
        if (present) marks.add(offset) else marks.remove(offset)
        store.edit().putStringSet("marks." + docId, marks.map(Int::toString).toSet()).apply()
        return marks.sorted()
    }
}
