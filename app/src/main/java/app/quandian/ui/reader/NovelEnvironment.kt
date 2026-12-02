package app.quandian.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Date

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.hostActivity()
    else -> null
}

@Composable
internal fun NovelWindow(brightness: Float) {
    val view = LocalView.current
    val window = view.context.hostActivity()?.window ?: return
    DisposableEffect(window, view) {
        val controller = WindowCompat.getInsetsController(window, view)
        val flags = window.attributes.flags
        val originalBrightness = window.attributes.screenBrightness
        val behavior = controller.systemBarsBehavior
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        val insets = ViewCompat.getRootWindowInsets(view)
        val statusVisible = insets?.isVisible(status) ?: true
        val navigationVisible = insets?.isVisible(navigation) ?: true
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        window.addFlags(keepOn)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(status or navigation)
        onDispose {
            if (flags and keepOn == 0) window.clearFlags(keepOn)
            window.attributes = window.attributes.apply { screenBrightness = originalBrightness }
            controller.systemBarsBehavior = behavior
            if (statusVisible) controller.show(status) else controller.hide(status)
            if (navigationVisible) controller.show(navigation) else controller.hide(navigation)
        }
    }
    SideEffect {
        if (window.attributes.screenBrightness != brightness)
            window.attributes = window.attributes.apply { screenBrightness = brightness }
    }
}

internal data class NovelDeviceState(val time: String, val battery: Int?)

@Composable
internal fun rememberNovelDeviceState(): NovelDeviceState {
    val context = LocalContext.current
    fun clock() = DateFormat.getTimeFormat(context).format(Date())
    var state by remember(context) { mutableStateOf(NovelDeviceState(clock(), null)) }
    DisposableEffect(context) {
        fun update(intent: Intent?) {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0,100) else state.battery
            state = NovelDeviceState(clock(), pct)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) { update(intent) }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        update(ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}
