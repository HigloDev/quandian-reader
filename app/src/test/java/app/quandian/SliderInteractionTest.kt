package app.quandian

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.SemanticsNodeInteraction
import app.quandian.ui.components.TickSlider
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.TextScale
import org.junit.Assert.assertEquals
import kotlin.math.roundToInt
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 滑块的真实输入与语义。
 *
 * 通过输入与语义测试覆盖档位修改与回读——
 * 这里跑三种：点刻度、语义 setProgress、无障碍自定义动作。
 * 全部走 Compose 的测试框架，不是看图。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = SliderTestApplication::class)
class SliderInteractionTest {

    @get:Rule
    val rule = createComposeRule()

    private var picked: TextScale? = null

    private fun host(initial: TextScale = TextScale.S) {
        var current by mutableStateOf(initial)
        picked = initial
        rule.setContent {
            QuandianTheme(textScale = current) {
                Column {
                    TickSlider(
                        options = TextScale.entries,
                        selected = current,
                        label = { it.label },
                        onSelect = { current = it; picked = it },
                        contentLabel = "界面字号",
                    )
                }
            }
        }
    }

    private fun slider(): SemanticsNodeInteraction =
        rule.onNodeWithContentDescription("界面字号")

    @Test
    fun sliderExposesProgressSemanticsNotSwitch() {
        host(TextScale.S)
        rule.waitForIdle()
        // 语义是「进度条 / 滑块」，带范围与步数——不是 Role.Switch
        val node = slider()
        node.assertIsDisplayed()
        node.assert(
            androidx.compose.ui.test.hasStateDescription(TextScale.S.label)
        )
    }

    @Test
    fun semanticsSetProgressChangesScaleAndReadsBack() {
        host(TextScale.S)
        rule.waitForIdle()
        // TalkBack 的「增大」手势 → setProgress
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        rule.waitForIdle()
        assertEquals("setProgress 到第 5 档应落到 XL", TextScale.XL, picked)
        // 新的 RangeInfo 读回来 current = 4
        slider().assert(
            androidx.compose.ui.test.hasProgressBarRangeInfo(
                androidx.compose.ui.semantics.ProgressBarRangeInfo(4f, 0f..4f, 3)
            )
        )
    }

    @Test
    fun customActionStepsToNextAndPrevious() {
        host(TextScale.S)
        rule.waitForIdle()
        val actions = slider().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val next = actions.first { it.label == "下一档" }
        rule.runOnIdle { next.action() }
        assertEquals(TextScale.M, picked)
        val previous = slider().fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .first { it.label == "上一档" }
        rule.runOnIdle { previous.action() }
        assertEquals(TextScale.S, picked)
    }

    @Test
    fun tappingTheTrackMovesToThatStep() {
        host(TextScale.S)
        rule.waitForIdle()
        // 右上角 = 最后一档
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 2f, height / 2f)) }
        rule.waitForIdle()
        assertEquals("点最右端应到 XL", TextScale.XL, picked)
        // 左下角 = 第一档
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, height / 2f)) }
        rule.waitForIdle()
        assertEquals("点最左端应到 XS", TextScale.XS, picked)
        // 回到第二档（原标准档）：钉住 rememberUpdatedState 那处修复
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 4f, height / 2f)) }
        rule.waitForIdle()
        assertEquals("回到标准档应响应", TextScale.S, picked)
    }

    /**
     * 真机回归：从 90% 拖到 10% 只到「特大」，没到最小。
     *
     * 原因是每个 move 都提交全局设置 → 整页重排 → 后续 move 全丢。
     * 现在 move 只改本地预览，松手提交一次。这条用例钉住「两端都能到」。
     */
    @Test
    fun dragAcrossWholeTrackReachesBothEnds() {
        host(TextScale.XL)
        rule.waitForIdle()
        // 从最右拖到最左：必须落到 XS
        slider().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width - 2f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.5f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.1f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(2f, height / 2f))
            up()
        }
        rule.waitForIdle()
        assertEquals("一路拖到最左应到 XS", TextScale.XS, picked)

        // 再拖回最右：必须落到 XL
        slider().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(2f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.5f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.9f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width - 2f, height / 2f))
            up()
        }
        rule.waitForIdle()
        assertEquals("拖回最右应到 XL", TextScale.XL, picked)
    }

    /** 拖动期间不提交：中间经过的档位不该写进全局设置。 */
    @Test
    fun dragCommitsOnlyOnce() {
        var commits = 0
        var current by mutableStateOf(TextScale.S)
        rule.setContent {
            QuandianTheme(textScale = current) {
                TickSlider(
                    options = TextScale.entries,
                    selected = current,
                    label = { it.label },
                    onSelect = { current = it; commits += 1 },
                    contentLabel = "界面字号",
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("界面字号").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width - 2f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.8f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.6f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.4f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.2f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(2f, height / 2f))
            up()
        }
        rule.waitForIdle()
        assertEquals("整段拖动只应提交一次", 1, commits)
    }

    /**
     * 标准 → 特小 → 标准，三次都应响应。
     *
     * 钉住 pointerInput stale-index 的问题：手势 lambda 只创建一次，
     * 若它捕获的是首次组合的 index，第三下点回「标准」会被判定为没变化而不响应。
     */
    @Test
    fun clickBackToPreviousStepResponds() {
        host(TextScale.S)
        rule.waitForIdle()
        // 标准 → 特小
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, height / 2f)) }
        rule.waitForIdle()
        assertEquals(TextScale.XS, picked)
        // 特小 → 标准（同一位置第二次点，必须仍然响应）
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 4f, height / 2f)) }
        rule.waitForIdle()
        assertEquals("点回标准档必须响应，不能被旧 index 去重掉", TextScale.S, picked)
        // 再来一轮，确认可重复
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, height / 2f)) }
        rule.waitForIdle()
        assertEquals(TextScale.XS, picked)
    }

    @Test
    fun labelsAreVisible() {
        host(TextScale.S)
        rule.waitForIdle()
        TextScale.entries.forEach { s ->
            rule.onNodeWithText(s.label).assertIsDisplayed()
        }
    }

    @Test
    fun baseFontSizeSurvivesScaleChange() {
        // 基础字号 19 不因换档位被改写（UiSettings 层）
        val base = app.quandian.ui.ports.UiSettings(
            textScale = TextScale.S, fontSize = 19,
        )
        assertEquals(19, base.fontSize)
        assertEquals("100% 档换算后仍是 19", 19, base.scaledFontSize)
        val xl = base.copy(textScale = TextScale.XL)
        assertEquals("基础值不被改写", 19, xl.fontSize)
        assertEquals("100% 之外的档位按比例放大", 28, xl.scaledFontSize)
    }
}


/**
 * 只给这个测试用的 Application。
 *
 * Compose 的 createComposeRule 通过 ActivityScenario 起宿主 Activity，
 * 而 Robolectric 的默认清单里没有 ComponentActivity。在这里补登记，
 * 比给 debug 变体加清单干净——不影响任何产物。
 */
class SliderTestApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        org.robolectric.Shadows.shadowOf(packageManager).addActivityIfNotPresent(
            android.content.ComponentName(packageName, androidx.activity.ComponentActivity::class.java.name)
        )
    }
}
