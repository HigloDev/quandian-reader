package app.quandian.ui.formats

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import app.quandian.ui.theme.Metrics
import kotlin.math.roundToInt

/** The application's chrome around a format-specific document surface. */
internal class FormatReaderShell(val activity: Activity) {
    private val appearance = LocalReader.appearance(activity)
    val paper = appearance.paper
    val dark get() = appearance.dark
    val textScale = appearance.textScale.factor
    private val touchSize get() = dp(Metrics.touch)
    val dialogContext = ContextThemeWrapper(
        activity,
        if (appearance.dark) android.R.style.Theme_Material_NoActionBar
        else android.R.style.Theme_Material_Light_NoActionBar,
    ).apply {
        val nativeFontScale = activity.resources.configuration.fontScale * textScale
        applyOverrideConfiguration(Configuration().apply { fontScale = nativeFontScale })
    }

    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(paper.paper.toArgb())
    }

    fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    fun header(title: String, vararg actions: Button) {
        val row = actionRow()
        row.addView(button("返回", activity::finish))
        row.addView(
            text(title, 17f, bold = true).apply {
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                tooltipText = title
                contentDescription = title
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(4), dp(5), dp(4))
                ViewCompat.setAccessibilityHeading(this, true)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        actions.forEach { row.addView(it) }
        root.addView(row)
        root.addView(rule())
    }

    fun document(surface: View) {
        root.addView(surface, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun controls(vararg buttons: Button): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(rule())
        addView(actionRow().apply {
            buttons.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        })
        root.addView(this)
    }

    fun status(initial: String = "") = text(initial, 13f, paper.inkSoft).apply {
        setBackgroundColor(paper.chrome.toArgb())
        setPadding(dp(16), dp(6), dp(16), dp(6))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun text(value: CharSequence, size: Float, color: Color = paper.ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size * textScale
            setTextColor(color.toArgb())
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun button(label: String, perform: () -> Unit) = Button(activity).apply {
        text = label
        textSize = 14f * textScale
        isAllCaps = false
        minWidth = touchSize
        minHeight = touchSize
        minimumWidth = touchSize
        minimumHeight = touchSize
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        stateListAnimator = null
        backgroundTintList = null
        background = RippleDrawable(
            ColorStateList.valueOf(paper.focus.copy(alpha = 0.20f).toArgb()),
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), surface(paper.modeFill))
                addState(intArrayOf(), surface(Color.Transparent))
            },
            surface(Color.Black),
        )
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(paper.inkFaint.copy(alpha = 0.57f).toArgb(), paper.modeInk.toArgb(), paper.ink.toArgb()),
        ))
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { perform() }
    }

    fun input() = EditText(dialogContext).apply {
        textSize = 16f
        setTextColor(paper.ink.toArgb())
        setHintTextColor(paper.inkFaint.toArgb())
        backgroundTintList = ColorStateList.valueOf(paper.focus.toArgb())
    }

    fun dialog() = AlertDialog.Builder(dialogContext)

    fun install() {
        prepareWindow(activity.window, root)
        activity.setContentView(root)
    }

    @Suppress("DEPRECATION")
    fun prepareWindow(window: Window, content: View) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(paper.paper.toArgb()))
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.navigationBarDividerColor = AndroidColor.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !appearance.dark
            isAppearanceLightNavigationBars = !appearance.dark
        }
        Bars.apply(content)
    }

    private fun actionRow() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        setPadding(dp(8), 0, dp(8), 0)
        setBackgroundColor(paper.chrome.toArgb())
    }

    private fun rule() = View(activity).apply {
        setBackgroundColor(paper.rule.toArgb())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun surface(color: Color) = GradientDrawable().apply {
        cornerRadius = dp(7).toFloat()
        setColor(color.toArgb())
    }
}
