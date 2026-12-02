package app.quandian.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.focusable
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Pen
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.Metrics
import app.quandian.ui.theme.ScaledType
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.semantics.role
import app.quandian.ui.theme.LocalTextScale
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledTouch

/**
 * 纸面上的最小零件。
 *
 * 这里没有一个「卡片」。纸上的层次靠三样东西：1px 界行、纸与沉的色差、字距。
 * 圆角只出现在真正浮起来的那一层（页边浮层、面板），其余一律直角。
 */

/** 一条 1px 界行。整份界面的结构都靠它，不靠阴影。 */
@Composable
fun Rule(modifier: Modifier = Modifier, color: Color = LocalPaper.current.rule) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun RuleSoft(modifier: Modifier = Modifier) {
    Rule(modifier, LocalPaper.current.ruleSoft)
}

/** 小标签：13sp、字距拉开、次级墨色。用于分栏标题与状态说明。 */
@Composable
fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalPaper.current.inkFaint,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = ScaledType.micro.sp,
        fontFamily = Fonts.ui,
        letterSpacing = 1.2.sp,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 顶栏。52dp、纸色、下界行。
 *
 * 返回键走系统 Back 的同一套语义（[onBack] 由 NavController.popBackStack 提供），
 * 不做自定义手势，系统预测性返回因此仍然可用。
 */
@Composable
fun PaperTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable () -> Unit = {},
) {
    val paper = LocalPaper.current
    Column(modifier.fillMaxWidth().background(paper.paper)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Metrics.topbar.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = "返回",
                    onClick = onBack,
                )
            } else {
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = paper.ink,
                    fontSize = ScaledType.small.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = paper.inkFaint,
                        fontSize = ScaledType.micro.sp,
                        fontFamily = Fonts.ui,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        Rule()
    }
}

/** 图标按钮。44dp 见方，比 Material 的 48 略小，因为纸面留白够。 */
@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPaper.current.inkSoft,
    enabled: Boolean = true,
) {
    // 图标与命中区一起按档位放大：字大了图标不变，看起来像掉了一颗牙。
    Box(
        modifier = modifier
            .size(scaledTouch.dp)
            .clip(RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else LocalPaper.current.inkFaint.copy(alpha = 0.4f),
            modifier = Modifier.size((20 * scaledIcon).dp),
        )
    }
}

/** 文字按钮。**只有动词**，不写「确定」「取消」以外的抽象词。 */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasis: Boolean = false,
    destructive: Boolean = false,
) {
    val paper = LocalPaper.current
    val color = when {
        !enabled -> paper.inkFaint.copy(alpha = 0.5f)
        destructive -> paper.ju
        emphasis -> paper.focus
        else -> paper.inkSoft
    }
    Box(
        modifier = modifier
            .heightIn(min = Metrics.touch.dp)
            .clip(RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClickLabel = text, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = ScaledType.small.sp,
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 朱印。书架上唯一的装饰性元素，也是唯一的颜色事件：这文件上有多少处墨。
 *
 * 画成一个 1px 朱方框 + 朱字，不用圆角、不用底纹——印章就是盖上去的方框。
 */
@Composable
fun Seal(count: Int, modifier: Modifier = Modifier) {
    val paper = LocalPaper.current
    Box(
        modifier = modifier
            .border(BorderStroke(1.dp, paper.juLine), RoundedCornerShape(2.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
            .semantics { contentDescription = "有 $count 处划线" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$count 处划线",
            color = paper.ju,
            fontSize = ScaledType.micro.sp,
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
        )
    }
}

/** 笔的图形：圈、点、抹。用画的，不用字体符号。 */
@Composable
fun PenGlyph(pen: Pen, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val color = pen.ink()
    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = pen.talk() },
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = w * 0.12f
            when (pen) {
                Pen.JU -> drawCircle(
                    color = color,
                    radius = w * 0.36f,
                    center = Offset(w / 2f, h / 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                )
                Pen.DIAN -> drawCircle(
                    color = color,
                    radius = w * 0.20f,
                    center = Offset(w / 2f, h / 2f),
                )
                Pen.SONG -> drawLine(
                    color = color,
                    start = Offset(w * 0.14f, h * 0.64f),
                    end = Offset(w * 0.86f, h * 0.36f),
                    strokeWidth = stroke * 1.15f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * 分段选择。三项及以下用它，不用下拉菜单。
 *
 * 选中态是「沉纸 + 主墨」，不是朱：朱只属于人动过的地方。
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun <T> SegmentRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
) {
    val paper = LocalPaper.current
    // 用 FlowRow 而不是 Row：特大档 + 360dp 时五个选项一行放不下，
    // 原来的 Row(weight) 会把「网页包」压成「网页」。换行是唯一不解字的办法。
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, paper.rule), RoundedCornerShape(2.dp))
            .semantics { if (label.isNotEmpty()) contentDescription = label },
        horizontalArrangement = Arrangement.Start,
        verticalArrangement = Arrangement.Top,
    ) {
        options.forEach { (value, text) ->
            val on = value == selected
            Box(
                modifier = Modifier
                    .heightIn(min = scaledTouch.dp)
                    .background(if (on) paper.sunken else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    color = if (on) paper.ink else paper.inkSoft,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * 纸面上的刻度滑块。
 *
 * 不用 Material 的 Slider：它带填充色、圆头、48dp 的大拇指，落在纸上是异物。
 * 这里是一条界行 + 五个刻度点 + 一枚小的方块滑块，与界行、印章同一套语法。
 *
 * **语义是滑块，不是开关。** 无障碍要能读出「五档中的第三档」，也要能增减：
 *  - `progressSemantics(位置, 范围, 步数)` → TalkBack 朗读「3 / 5」
 *  - `setProgress` 动作 → TalkBack 的「增大/减小」手势
 *  - `customActions` → 键盘与 TalkBack 都有的「下一档 / 上一档」
 *  - `focusable` + 左右方向键 → 外接键盘可用
 *
 * 选档是**离散**的（五档），不是连续值——字号必须落在设计好的阶上，
 * 连续缩放会让行高与字号的 1.82 比例失效。
 *
 * @param options 档位序列，顺序即刻度顺序
 * @param label 每个档位给用户看的名字
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun <T> TickSlider(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    contentLabel: String = "",
) {
    val paper = LocalPaper.current
    val index = options.indexOf(selected).coerceAtLeast(0)
    val steps = options.size
    if (steps == 0) return
    val last = (steps - 1).coerceAtLeast(1)
    val touch = scaledTouch.dp
    val stepDp = 10.dp
    fun indexAt(x: Float, width: Int): Int =
        (x * steps / width.coerceAtLeast(1)).toInt().coerceIn(options.indices)

    fun pick(i: Int) {
        val clamped = i.coerceIn(0, options.lastIndex)
        if (clamped != index) onSelect(options[clamped])
    }
    // 手势 lambda 只在首次组合时创建一次。若直接让它捕获 index，
    // 点回一个「曾经的档位」会拿旧值去重、判定为没变而不响应。
    // 用 rememberUpdatedState 读当前值：只读，不写，不会引起重组循环。
    val latestIndex by rememberUpdatedState(index)
    fun pickFresh(i: Int) {
        val clamped = i.coerceIn(0, options.lastIndex)
        if (clamped != latestIndex) onSelect(options[clamped])
    }

    // 拖动中的预览档位。null = 不在拖动。
    //
    // 为什么不能每个 move 都 onSelect：那会每帧触发一次全局缩放 → 整页重排 →
    // 一次 DataStore 写入；真机上后续 move 全丢，从 90% 拖到 10% 只停在倒数第二档。
    // 所以拖动期间只动这个本地值（拇指跟着走），松手才提交一次。
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    val shownIndex = dragIndex ?: index

    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .heightIn(min = touch)
                // 滑块语义：范围、步数、当前位置都给全，TalkBack 才能报「5 档中的第 3 档」
                // steps 是「两个端点之间的位置数」：五档 0..4 之间只有 1/2/3 三个位置。
                .progressSemantics(shownIndex.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
                .semantics {
                    if (contentLabel.isNotEmpty()) contentDescription = contentLabel
                    stateDescription = label(options[shownIndex])
                    setProgress { target ->
                        val i = target.roundToInt().coerceIn(0, options.lastIndex)
                        if (i != index) onSelect(options[i])
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction("下一档") { pick(index + 1); true },
                        CustomAccessibilityAction("上一档") { pick(index - 1); true },
                    )
                }
                // 外接键盘：左右方向键换档
                .focusable()
                .onKeyEvent { e ->
                    when (e.type) {
                        KeyEventType.KeyDown -> when (e.key) {
                            Key.DirectionRight, Key.DirectionDown -> { pick(index + 1); true }
                            Key.DirectionLeft, Key.DirectionUp -> { pick(index - 1); true }
                            Key.MoveHome -> { pick(0); true }
                            Key.MoveEnd -> { pick(options.lastIndex); true }
                            else -> false
                        }
                        else -> false
                    }
                }
                .pointerInput(steps) {
                    detectTapGestures { at ->
                        if (steps <= 1) return@detectTapGestures
                        pickFresh(indexAt(at.x, size.width))
                    }
                }
                .pointerInput(steps) {
                    if (steps <= 1) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { at ->
                            dragIndex = indexAt(at.x, size.width)
                        },
                        onHorizontalDrag = { change, _ ->
                            // 只更新本地预览，不碰全局设置
                            dragIndex = indexAt(change.position.x, size.width)
                            change.consume()
                        },
                        onDragEnd = {
                            // 一次提交：松手时的档位写进 Settings / DataStore
                            val target = dragIndex
                            dragIndex = null
                            if (target != null && target != latestIndex) onSelect(options[target])
                        },
                        onDragCancel = {
                            // 取消 = 丢掉预览，界面回到原档位
                            dragIndex = null
                        },
                    )
                },
        ) {
            val w = maxWidth
            val inset = w / (2 * steps)
            val trackWidth = w - inset * 2
            // 一条界行
            Box(
                Modifier
                    .width(trackWidth)
                    .align(Alignment.CenterStart)
                    .offset(x = inset)
                    .height(1.dp)
                    .background(paper.rule),
            )
            // 已选段用朱色实线标出：朱只标「人动过的地方」，这里就是用户的选择
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = inset)
                    .width(trackWidth * (shownIndex.toFloat() / last))
                    .height(1.dp)
                    .background(paper.ju),
            )
            // 刻度点
            options.forEachIndexed { i, _ ->
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset(x = w * ((i + 0.5f) / steps - 0.5f))
                        .size(if (i <= shownIndex) 5.dp else 3.dp)
                        .background(if (i <= shownIndex) paper.ju else paper.rule, CircleShape),
                )
            }
            // 大拇指：一个方块，坐在当前刻度上
            Box(
                Modifier
                    .align(Alignment.Center)
                    .offset(x = w * ((shownIndex + 0.5f) / steps - 0.5f))
                    .size(width = stepDp, height = (22 * scaledIcon).dp)
                    .background(paper.ink),
            )
        }
        Spacer(Modifier.height(6.dp))
        // 刻度下的档位名
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, o ->
                val on = i == shownIndex
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                    Text(
                        text = label(o),
                        color = if (on) paper.ju else paper.inkFaint,
                        fontSize = ScaledType.micro.sp,
                        fontFamily = Fonts.ui,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * 检索框。没有填充底色、没有圆角、只有一条下界行。
 * 空的输入框是纸面上的一道横线——这与「表单」无关，与「写得下」有关。
 */
@Composable
fun PaperField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Search,
    onAction: () -> Unit = {},
    minLines: Int = 1,
    maxLines: Int = 1,
    fieldModifier: Modifier = Modifier,
    readOnly: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val paper = LocalPaper.current
    // 焦点必须看得见：没有它，键盘用户和触屏用户都不知道字会打到哪里。
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).heightIn(min = Metrics.touch.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = maxLines == 1,
                    readOnly = readOnly,
                    minLines = minLines,
                    maxLines = maxLines,
                    interactionSource = interaction,
                    textStyle = TextStyle(
                        color = paper.ink,
                        fontSize = ScaledType.body.sp,
                        fontFamily = Fonts.ui,
                    ),
                    cursorBrush = SolidColor(paper.ink),
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                    keyboardActions = KeyboardActions(onSearch = { onAction() }, onDone = { onAction() }),
                    modifier = fieldModifier
                        .fillMaxWidth()
                        .semantics { contentDescription = placeholder },
                    decorationBox = { inner ->
                        Box {
                            if (value.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    color = paper.inkFaint,
                                    fontSize = ScaledType.body.sp,
                                    fontFamily = Fonts.ui,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            trailing()
        }
        // 未聚焦：界行色 1dp；聚焦：朱色 1.5dp。只改线的权重与颜色，不动布局。
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (focused) 1.5.dp else 1.dp)
                .background(if (focused) paper.ju else paper.ruleSoft),
        )
    }
}

/** 空态。每一条都说清楚「发生了什么」和「下一步做什么」。 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val paper = LocalPaper.current
    Column(
        modifier = modifier.widthIn(max = 360.dp).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = title,
            color = paper.ink,
            fontSize = ScaledType.lead.sp,
            fontFamily = Fonts.reading,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = body,
            color = paper.inkSoft,
            fontSize = ScaledType.small.sp,
            fontFamily = Fonts.ui,
            lineHeight = (ScaledType.small * 1.55f).sp,
        )
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            action()
        }
    }
}

/** 载入骨架：纸色的空行，不是转圈。 */
@Composable
fun SkeletonLines(lines: Int = 4, modifier: Modifier = Modifier) {
    val paper = LocalPaper.current
    Column(modifier.fillMaxWidth()) {
        repeat(lines) { i ->
            Box(
                Modifier
                    .padding(vertical = 7.dp)
                    .fillMaxWidth(if (i % 3 == 2) 0.62f else 1f)
                    .height(11.dp)
                    .background(paper.sunken),
            )
        }
    }
}

/** 一条细的进度线：朱色，宽 = 阅读位置。 */
@Composable
fun ProgressRule(progress: Float, modifier: Modifier = Modifier) {
    val paper = LocalPaper.current
    Box(modifier.fillMaxWidth().height(1.dp).background(paper.ruleSoft)) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(1.dp)
                .background(paper.ju),
        )
    }
}

/**
 * 分栏标题 + 一条界行。用在圈点本、设置里。
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 22.dp)) {
        Label(text, Modifier.padding(bottom = 8.dp))
        RuleSoft()
    }
}

/** 一行「名称 —— 值」的设置项，右侧是控件。 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    stacked: Boolean = false,
    control: @Composable () -> Unit,
) {
    val paper = LocalPaper.current
    val label: @Composable () -> Unit = {
        Text(title, color = paper.ink, fontSize = ScaledType.small.sp, fontFamily = Fonts.ui)
        if (detail != null) {
            Text(
                detail,
                color = paper.inkFaint,
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
                lineHeight = (ScaledType.micro * 1.55f).sp,
            )
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (stacked) {
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                label()
                Spacer(Modifier.height(6.dp))
                control()
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = Metrics.touch.dp).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) { label() }
                control()
            }
        }
        RuleSoft()
    }
}
