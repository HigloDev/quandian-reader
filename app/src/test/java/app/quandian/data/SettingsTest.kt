package app.quandian.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.quandian.data.prefs.LineWidth
import app.quandian.data.prefs.ReaderMode
import app.quandian.data.prefs.Settings
import app.quandian.data.prefs.SettingsStore
import app.quandian.data.prefs.SettingsStore.Companion.KEY_SCALE
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 设置读写往返。
 *
 * 用 [PreferenceDataStoreFactory] 指向临时目录而不是 `Context` 的 delegate：
 * delegate 是进程级单例，测试之间共用一个文件会互相污染。
 *
 * 另一个坑：**同一个文件上不能同时存在两个活着的 DataStore**（会抛
 * `There are multiple DataStores active for the same file`）。所以「模拟重启」
 * 这条用例必须先把前一个 scope 取消——这正是真实重启会发生的事。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var scope = newScope()

    /**
     * 注意：**不能在字段初始化时就摸 `tmp.root`**。`@Rule` 的 `before()` 是在
     * 测试实例构造完之后才跑的，构造期访问会抛「the temporary folder has not yet
     * been created」。所以这里用 lazy。
     */
    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }
    private val handles = ArrayList<DataStore<Preferences>>()

    private fun newScope() = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** 每个测试一份新文件 + 新 scope，用完由 [tearDown] 统一关闭。 */
    private fun openStore(): Pair<SettingsStore, DataStore<Preferences>> {
        val ds = PreferenceDataStoreFactory.create(scope = scope) { file }
        handles.add(ds)
        return SettingsStore(ds) to ds
    }

    /**
     * 真正把 DataStore 关掉。
     *
     * `scope.cancel()` 只是发起取消；`FileStorage` 把「这个文件正被哪个 DataStore
     * 占着」记在一张静态表里，注销发生在 scope 的 Job **完成**之后。不等它完成就
     * 在同一文件上建第二个 DataStore，会直接抛
     * `There are multiple DataStores active for the same file`。
     */
    private fun hardClose() = runBlocking {
        scope.coroutineContext[Job]?.cancelAndJoin()
        Unit
    }

    @After
    fun tearDown() {
        // 先关干净再删文件：DataStore 的写是异步的，直接删会丢字节
        hardClose()
        tmp.delete()
    }

    @Test
    fun defaultsAreSane() = runTest {
        val (s, _) = openStore()
        val d = s.settings.first()
        assertEquals(Settings.DEFAULT_FONT, d.fontSize)
        assertEquals("默认档位应为 100%（s），升级不改字号", "s", d.textScale)
        assertEquals(LineWidth.NORMAL, d.lineWidth)
        assertEquals(ThemeMode.SYSTEM, d.theme)
        assertEquals(ReaderMode.STATIC, d.readerMode)
    }

    @Test
    fun writeThenReadBack() = runTest {
        val (s, _) = openStore()
        s.setFontSize(21)
        s.setLineWidth(LineWidth.WIDE)
        s.setTheme(ThemeMode.DARK)
        s.setReaderMode(ReaderMode.SEALED)

        val back = s.settings.first()
        assertEquals(21, back.fontSize)
        assertEquals(LineWidth.WIDE, back.lineWidth)
        assertEquals(ThemeMode.DARK, back.theme)
        assertEquals(ReaderMode.SEALED, back.readerMode)
        assertEquals((21 * 1.82f).toInt(), back.lineHeightSp)
    }

    /**
     * 真正的一次「写 → 关 → 重开 → 读」。
     *
     * 回归场景：写侧有 KEY_SCALE，读侧漏了，
     * 于是 19 sp 留住了、档位却退回 m。这条用例钉住它。
     */
    @Test
    fun textScaleSurvivesProcessRestart() = runTest {
        val (first, _) = openStore()
        first.save(Settings(textScale = "xl", fontSize = 19))
        // 读完再「关机」
        val before = first.settings.first()
        assertEquals("xl", before.textScale)
        assertEquals(19, before.fontSize)

        hardClose()
        scope = newScope()

        val (second, _) = openStore()
        val back = second.settings.first()
        assertEquals("重启后档位没保住", "xl", back.textScale)
        assertEquals("重启后正文字号没保住", 19, back.fontSize)
    }

    /**
     * 1.3.0 的老库没有 textScale 键。
     *
     * 升级到新版后读回必须是 100%（s），否则用户什么都没点，正文就变大了。
     * 这里手工写一个只有 fontSize 的 Preferences 文件来模拟老库。
     */
    @Test
    fun legacySettingsWithoutScaleReadAsHundredPercent() = runTest {
        // 先用当前 API 写一份，再手工抹掉 textScale 键，模拟 1.3.0 落下的文件
        val (first, ds0) = openStore()
        first.save(Settings(textScale = "xl", fontSize = 19))
        assertEquals(19, first.settings.first().fontSize)
        ds0.edit { it.remove(KEY_SCALE) }
        hardClose()
        scope = newScope()

        val (second, _) = openStore()
        val back = second.settings.first()
        assertEquals("老库缺档位键应读回 100%（s）", "s", back.textScale)
        assertEquals("老库的正文字号必须原样保留", 19, back.fontSize)
        // 界面侧换算：100% × 19sp = 19sp，与升级前完全一致
        val ui = app.quandian.ui.ports.UiSettings(
            textScale = app.quandian.ui.theme.TextScale.of(back.textScale),
            fontSize = back.fontSize,
        )
        assertEquals("升级后正文字号不该变", 19, ui.scaledFontSize)
    }

    /** 曾把正文字号调到 19 的老用户，升级后仍是 19。 */
    @Test
    fun legacyUserWithNineteenSpKeepsNineteen() = runTest {
        val (s0, ds) = openStore()
        s0.save(Settings(textScale = "s", fontSize = 19))
        ds.edit { it.remove(KEY_SCALE) }
        hardClose()
        scope = newScope()
        val (s1, _) = openStore()
        val back = s1.settings.first()
        assertEquals(19, back.fontSize)
        assertEquals(app.quandian.ui.theme.TextScale.DEFAULT.key, back.textScale)
    }

    /** 五档各自都要能存住，且不能串档。 */
    @Test
    fun everyScaleKeyRoundTrips() = runTest {
        listOf("xs", "s", "m", "l", "xl").forEach { key ->
            val (s, _) = openStore()
            s.save(Settings(textScale = key))
            assertEquals(key, s.settings.first().textScale)
            hardClose()
            scope = newScope()
        }
    }

    @Test
    fun valuesSurviveANewStoreInstanceOnTheSameFile() = runTest {
        val (first, _) = openStore()
        first.setFontSize(19)
        first.setTheme(ThemeMode.LIGHT)
        // 读完再「关机」
        assertEquals(19, first.settings.first().fontSize)

        hardClose()
        scope = newScope()

        val (second, _) = openStore()
        val back = second.settings.first()
        assertEquals("重启后字号没保住", 19, back.fontSize)
        assertEquals(ThemeMode.LIGHT, back.theme)
    }

    @Test
    fun fontSizeIsClampedOnWrite() = runTest {
        val (s, _) = openStore()
        s.setFontSize(99)
        assertEquals(Settings.MAX_FONT, s.settings.first().fontSize)

        s.setFontSize(-3)
        assertEquals(Settings.MIN_FONT, s.settings.first().fontSize)
    }

    @Test
    fun saveWholeSettingsAtOnce() = runTest {
        val (s, _) = openStore()
        s.save(
            Settings(
                fontSize = 15,
                lineWidth = LineWidth.NARROW,
                theme = ThemeMode.LIGHT,
                readerMode = ReaderMode.LIVE,
            )
        )
        val back = s.settings.first()
        assertEquals(15, back.fontSize)
        assertEquals(LineWidth.NARROW, back.lineWidth)
        assertEquals(ReaderMode.LIVE, back.readerMode)
    }

    /**
     * 旧版本写进去的字面量现在不认识了（比如以后删掉一个主题），
     * 必须退到默认值而不是崩在启动的第一帧。
     */
    @Test
    fun unknownStoredValuesFallBackInsteadOfCrashing() = runTest {
        val (_, ds) = openStore()
        ds.edit { p ->
            p[stringPreferencesKey("theme")] = "SEPIA"
            p[stringPreferencesKey("lineWidth")] = "huge"
            p[stringPreferencesKey("readerMode")] = "unsafe"
            p[intPreferencesKey("fontSize")] = 999
        }

        val s = SettingsStore(ds)
        val back = s.settings.first()
        assertEquals(ThemeMode.SYSTEM, back.theme)
        assertEquals(LineWidth.NORMAL, back.lineWidth)
        assertEquals(ReaderMode.STATIC, back.readerMode)
        assertEquals(Settings.MAX_FONT, back.fontSize)
    }

    @Test
    fun currentReturnsOneShotValue() = runTest {
        val (s, _) = openStore()
        s.setFontSize(23)
        assertEquals(23, s.current().fontSize)
    }

    @Test
    fun emitIsDistinct() = runTest {
        val (s, _) = openStore()
        s.setFontSize(17)
        val a = s.settings.first()
        s.setFontSize(17)
        val b = s.settings.first()
        assertEquals(a, b)
        assertTrue(b.fontSize in Settings.MIN_FONT..Settings.MAX_FONT)
    }

    @Test
    fun clampingHelperMatchesTheDocumentedRange() {
        assertEquals(14, Settings.clampFont(1))
        assertEquals(24, Settings.clampFont(100))
        assertEquals(18, Settings.clampFont(18))
    }
}
