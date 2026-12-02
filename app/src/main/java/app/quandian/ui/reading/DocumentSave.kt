package app.quandian.ui.reading

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.quandian.core.reading.MaterialFormat
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun interface DocumentSave {
    fun launch(format: MaterialFormat, name: String, render: suspend () -> String?)
}

/** The picker can recreate the activity. Keep only a private cache filename in saved state. */
@Composable
internal fun rememberDocumentSave(onNotice: (String) -> Unit): DocumentSave {
    val context = LocalContext.current.applicationContext
    val notice by rememberUpdatedState(onNotice)
    val scope = rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun finish(uri: Uri?) {
        val staged = pending?.let { File(context.cacheDir, it) }
        pending = null
        busy = true
        scope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    try {
                        when {
                            uri == null -> "已取消保存"
                            staged == null || !staged.isFile -> "导出内容已失效，请重新保存"
                            else -> {
                                val stream = context.contentResolver.openOutputStream(uri, "wt")
                                    ?: error("写入通道不可用")
                                stream.use { out -> staged.inputStream().use { it.copyTo(out) } }
                                "已保存"
                            }
                        }
                    } finally {
                        staged?.delete()
                    }
                }
                notice(message)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice("保存失败，请换个位置再试")
            } finally {
                busy = false
            }
        }
    }

    val html = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html"), ::finish)
    val markdown = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown"), ::finish)
    return DocumentSave { format, name, render ->
        if (busy || pending != null) return@DocumentSave
        busy = true
        scope.launch {
            var staged: File? = null
            try {
                val text = render()
                if (text.isNullOrBlank()) {
                    notice("没有可导出的内容")
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    val file = File.createTempFile("quandian-save-", ".tmp", context.cacheDir)
                    staged = file
                    file.writeText(text, Charsets.UTF_8)
                }
                pending = checkNotNull(staged).name
                when (format) {
                    MaterialFormat.HTML -> html.launch(name)
                    MaterialFormat.MARKDOWN -> markdown.launch(name)
                }
                staged = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pending = null
                notice("未能准备导出，请重试")
            } finally {
                staged?.delete()
                busy = false
            }
        }
    }
}
