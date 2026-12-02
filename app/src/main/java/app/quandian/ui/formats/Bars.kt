package app.quandian.ui.formats

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding

/** Inset the layout once, leaving the paper under the system bars. */
internal object Bars {
    fun apply(root: View) {
        val left = root.paddingLeft
        val top = root.paddingTop
        val right = root.paddingRight
        val bottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            view.updatePadding(left + safeArea.left, top + safeArea.top, right + safeArea.right, bottom + safeArea.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.doOnAttach { ViewCompat.requestApplyInsets(it) }
    }
}
