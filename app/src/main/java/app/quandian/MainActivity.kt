package app.quandian

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quandian.ui.QuandianNavHost
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.TextScale
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.delay

/**
 * 单一 Activity。
 *
 * 它只做三件事：装配 Compose、把系统分享/打开进来的 URI 交给导入管线、
 * 把设置里的主题交给 theme。
 */
class MainActivity : ComponentActivity() {

    private var pendingUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as QuandianApp

        pendingUris = extractUris(intent)

        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            var startupTimedOut by remember { mutableStateOf(false) }
            if (settings == null && !startupTimedOut) {
                // Let the first frame of the manuscript use the saved appearance even on cold start.
                LaunchedEffect(Unit) { delay(400); startupTimedOut = true }
                return@setContent
            }
            QuandianTheme(
                mode = settings?.theme ?: ThemeMode.SYSTEM,
                textScale = TextScale.of(settings?.textScale),
            ) {
                QuandianNavHost(
                    incoming = pendingUris,
                    onIncomingConsumed = { pendingUris = emptyList() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val more = extractUris(intent)
        if (more.isNotEmpty()) pendingUris = pendingUris + more
    }

    /** 从 VIEW / SEND / SEND_MULTIPLE 里把文件 URI 拿出来。
     *
     * 只认 content://：别的应用给的是 URI grant，而不是让我们自己读路径。
     * file:// 一律拒收——构造个显式 intent 就能借我们自己的 UID 读私有目录。 */
    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val raw = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(streamUri(intent)) + clipDataUris(intent)
            Intent.ACTION_SEND_MULTIPLE -> streamUris(intent) + clipDataUris(intent)
            else -> emptyList()
        }
        return raw
            .filter { it.scheme == ContentResolver.SCHEME_CONTENT }
            .distinct()
    }

    /** EXTRA_STREAM 单发。类型不对 / 反序列化失败都当没有，绝不崩。 */
    private fun streamUri(intent: Intent): Uri? = runCatching {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
    }.getOrNull()

    /** EXTRA_STREAM 多发。逐个挑出 Uri，其余忽略。 */
    private fun streamUris(intent: Intent): List<Uri> = runCatching {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM).orEmpty()
            .filterIsInstance<Uri>()
    }.getOrNull().orEmpty()

    private fun clipDataUris(intent: Intent): List<Uri> = runCatching {
        val clip = intent.clipData ?: return emptyList()
        (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }.getOrNull().orEmpty()
}
