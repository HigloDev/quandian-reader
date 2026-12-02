package app.quandian.ui.formats

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import app.quandian.quandian
import app.quandian.data.exports.DossierFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FormatMarkdownExportActivity : ComponentActivity() {
    private val markdownPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) {
        save(it, DossierFormat.MARKDOWN)
    }
    private val htmlPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) {
        save(it, DossierFormat.HTML)
    }

    private fun save(uri: Uri?, format: DossierFormat) {
        if (uri == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val saved = try {
                val id = requireNotNull(intent.getStringExtra(DOC_ID))
                val text = requireNotNull(
                    if (format == DossierFormat.MARKDOWN) quandian.exporter.formatMarkdown(id)
                    else quandian.exporter.fileText(id, format)
                )
                withContext(Dispatchers.IO) {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt"))
                        .use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                true
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            Toast.makeText(
                this@FormatMarkdownExportActivity,
                if (saved) "已另存带出处的批注" else "未能写入文件，请从批注列表重试",
                Toast.LENGTH_SHORT,
            ).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val fileName = intent.getStringExtra(FILE_NAME).orEmpty().substringBeforeLast('.')
            .map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }
            .joinToString("").take(80).ifBlank { "圈点批注" }
        if (intent.getBooleanExtra(HTML, false)) htmlPicker.launch("$fileName-批注.html")
        else markdownPicker.launch("$fileName-批注.md")
    }

    companion object {
        private const val DOC_ID = "doc-id"
        private const val FILE_NAME = "file-name"
        private const val HTML = "html"

        fun createIntent(context: Context, docId: String, fileName: String, html: Boolean = false): Intent =
            Intent(context, FormatMarkdownExportActivity::class.java)
                .putExtra(DOC_ID, docId)
                .putExtra(FILE_NAME, fileName)
                .putExtra(HTML, html)
    }
}
