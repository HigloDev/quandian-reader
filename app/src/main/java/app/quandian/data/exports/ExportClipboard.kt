package app.quandian.data.exports

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

internal const val MAX_SHARED_TEXT_LENGTH = 240_000

enum class ExportCopyResult(val message: String) {
    COPIED("已复制到剪贴板"),
    EMPTY("没有可复制的内容"),
    TOO_LARGE("内容太长，请另存为文件"),
    FAILED("复制失败，请重试或另存为文件"),
}

internal fun copyExportText(context: Context, label: String, text: String): ExportCopyResult {
    if (text.isBlank()) return ExportCopyResult.EMPTY
    if (text.length > MAX_SHARED_TEXT_LENGTH) return ExportCopyResult.TOO_LARGE
    return try {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return ExportCopyResult.FAILED
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        ExportCopyResult.COPIED
    } catch (_: RuntimeException) {
        ExportCopyResult.FAILED
    }
}
