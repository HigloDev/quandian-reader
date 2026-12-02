package app.quandian.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * 版心宽度。数值是正文栏最大宽度（dp），页边栏固定 240dp——与 `ui/ports` 的同名枚举一致，
 * 但这里不带任何 UI 类型，数据层不认识 dp 之外的东西。
 */
enum class LineWidth(val key: String, val maxWidthDp: Int) {
    NARROW("narrow", 500),
    NORMAL("normal", 600),
    WIDE("wide", 720);

    companion object {
        fun of(raw: String?): LineWidth = entries.firstOrNull { it.key == raw } ?: NORMAL
    }
}

/**
 * 渲染档。默认最严。
 *
 * 这一档直接决定「能不能跑脚本」，所以它必须落盘：用户为一份来源不明的网页选了隔离，
 * 下次再打开不能被悄悄放宽成静读。
 */
enum class ReaderMode(val key: String) {
    STATIC("static"),
    LIVE("live"),
    SEALED("sealed");

    companion object {
        fun of(raw: String?): ReaderMode = entries.firstOrNull { it.key == raw } ?: STATIC
    }
}

/**
 * 全部阅读设置。
 *
 * [fontSize] 只存正文磅值，行高按 1.82 倍派生——存两个数就会有两个数打架的一天。
 */
data class Settings(
    /** 全界面字号档位，存 key（xs/s/m/l/xl）。 */
    /**
     * 全界面字号档位，存 key（xs/s/m/l/xl）。
     *
     * 默认 `"s"` = **100%**。1.3.0 的老库里没有这个键，读回时必须落在 100%，
     * 否则「升级即改字号」。新装用户也落这里，与 1.3.0 行为一致。
     */
    val textScale: String = "s",
    val fontSize: Int = DEFAULT_FONT,
    val lineWidth: LineWidth = LineWidth.NORMAL,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val readerMode: ReaderMode = ReaderMode.STATIC,
) {
    val lineHeightSp: Int get() = (fontSize * 1.82f).toInt()

    companion object {
        const val DEFAULT_FONT = 17
        const val MIN_FONT = 14
        const val MAX_FONT = 24

        fun clampFont(n: Int): Int = n.coerceIn(MIN_FONT, MAX_FONT)
    }
}

/** 只在这里出现一次的文件名。改名等于迁移，必须有 Migration 或手动搬运。 */
private const val STORE_NAME = "quandian_settings"

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = STORE_NAME,
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { emptyPreferences() },
    scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
)

/**
 * 设置读写。
 *
 * 两件事刻意做对：
 * 1. **读永不抛**。DataStore 文件损坏时 [ReplaceFileCorruptionHandler] 会换一份空的，
 *    但磁盘读失败（比如外置存储被拔）仍会抛 IOException——`catch` 掉退到默认值，
 *    否则设置页会白屏。
 * 2. **写会夹取**。字号 14..24 在写入侧夹，不在读侧夹：读侧夹会让「用户明明调到 24」
 *    这件事在下次启动后悄悄变成 22，而写侧夹是当场就收住。
 */
class SettingsStore(private val store: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.settingsDataStore)

    val settings: Flow<Settings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toSettings() }
        .distinctUntilChanged()

    /**
     * 一次性读。
     *
     * 用 `first()` 而不是 `collect`：`store.data` 是**无限**流，写 `collect`
     * 会永远挂在这里——这是被单测抓到的真 bug（`currentReturnsOneShotValue`
     * 卡满 60 秒超时），不是测试写法的问题。
     */
    suspend fun current(): Settings = settings.first()

    suspend fun save(next: Settings) {
        store.edit { p ->
            p[KEY_SCALE] = next.textScale
            p[KEY_FONT] = Settings.clampFont(next.fontSize)
            p[KEY_WIDTH] = next.lineWidth.key
            p[KEY_THEME] = next.theme.name
            p[KEY_MODE] = next.readerMode.key
        }
    }

    suspend fun setFontSize(n: Int) = store.edit { it[KEY_FONT] = Settings.clampFont(n) }

    suspend fun setLineWidth(w: LineWidth) = store.edit { it[KEY_WIDTH] = w.key }

    suspend fun setTheme(t: ThemeMode) = store.edit { it[KEY_THEME] = t.name }

    suspend fun setReaderMode(m: ReaderMode) = store.edit { it[KEY_MODE] = m.key }

    private fun Preferences.toSettings(): Settings = Settings(
        // 写侧有 KEY_SCALE，读侧必须对应。漏这一行 =「写进去、读成默认」，
        // 关掉 App 字号档位就退回标准档。
        textScale = this[KEY_SCALE] ?: "s",   // 缺值 = 老版本 = 100%，不改用户字号
        fontSize = Settings.clampFont(this[KEY_FONT] ?: Settings.DEFAULT_FONT),
        lineWidth = LineWidth.of(this[KEY_WIDTH]),
        theme = this[KEY_THEME]?.let { raw ->
            ThemeMode.entries.firstOrNull { it.name == raw }
        } ?: ThemeMode.SYSTEM,
        readerMode = ReaderMode.of(this[KEY_MODE]),
    )

    companion object {
        val KEY_SCALE = stringPreferencesKey("textScale")
        val KEY_FONT = intPreferencesKey("fontSize")
        val KEY_WIDTH = stringPreferencesKey("lineWidth")
        val KEY_THEME = stringPreferencesKey("theme")
        val KEY_MODE = stringPreferencesKey("readerMode")
    }
}
