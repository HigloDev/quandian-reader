package app.quandian.ui.formats

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.core.model.Mark
import app.quandian.data.exports.MAX_SHARED_TEXT_LENGTH
import app.quandian.data.exports.copyExportText
import app.quandian.data.exports.formatAnnotationOrder
import app.quandian.core.model.Pen
import app.quandian.quandian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared annotation editor for original pages, slides, spreadsheet cells and EPUB sections. */
internal object FormatAnnotations {
    fun open(
        shell: FormatReaderShell,
        docId: String?,
        fileName: String,
        kind: FormatKind,
        current: () -> FormatAnchor,
        jump: (FormatAnchor) -> Boolean,
        chooseSource: (() -> Unit)? = null,
    ) {
        val activity = shell.activity
        if (docId.isNullOrBlank()) {
            toast(activity, "先把这份文件导入书架，再写批注。")
            return
        }

        val store = activity.quandian
        val anchor = current()
        var editing: Mark? = null
        var pen = Pen.JU
        val root = LinearLayout(shell.dialogContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(shell.dp(16), shell.dp(8), shell.dp(16), shell.dp(12))
        }
        val scroll = ScrollView(shell.dialogContext).apply { addView(root) }
        val source = shell.text(whereLine(anchor), 13f, shell.paper.inkSoft)
        root.addView(source)

        val input = shell.input().apply {
            hint = "写一条批注"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
        }
        root.addView(input)
        val pens = LinearLayout(shell.dialogContext).apply { orientation = LinearLayout.HORIZONTAL }
        val penButtons = ArrayList<Button>(Pen.entries.size)
        fun selectPen(value: Pen) {
            pen = value
            penButtons.forEachIndexed { i, button -> button.isSelected = Pen.entries[i] == value }
        }
        Pen.entries.forEach { option ->
            val button = shell.button(option.label) { selectPen(option) }
            penButtons.add(button)
            pens.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        selectPen(pen)
        root.addView(pens)

        val export = shell.button("导出或交给 AI") {}
        export.isEnabled = false
        root.addView(export)
        val list = LinearLayout(shell.dialogContext).apply { orientation = LinearLayout.VERTICAL }
        root.addView(shell.text("本篇批注", 13f, shell.paper.inkSoft).apply {
            setPadding(0, shell.dp(12), 0, shell.dp(4))
        })
        root.addView(list)

        val dialog = shell.dialog().setTitle("批注 · $fileName").setView(scroll)
            .setPositiveButton("保存", null).setNegativeButton("关闭", null).create()

        chooseSource?.let { choose ->
            root.addView(shell.button("选择对象") {
                dialog.dismiss()
                choose()
            }, 1)
        }

        fun edit(mark: Mark?) {
            editing = mark
            source.text = if (mark == null) whereLine(anchor) else "正在编辑 · " + mark.format?.readerLocation().orEmpty()
            input.setText(mark?.note.orEmpty())
            input.error = null
            input.setSelection(input.text.length)
            selectPen(mark?.pen ?: Pen.JU)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (mark == null) "保存" else "保存修改"
            if (mark != null) {
                input.requestFocus()
                scroll.smoothScrollTo(0, 0)
            }
        }

        fun confirmDelete(mark: Mark) {
            shell.dialog().setTitle("擦掉这条批注？").setNegativeButton("取消", null)
                .setPositiveButton("擦掉") { _, _ ->
                    store.appScope.launch {
                        val ok = runCatching { store.marks.erase(mark.id) }.isSuccess
                        activity.runOnUiThread {
                            if (!alive(activity, dialog)) return@runOnUiThread
                            if (!ok) toast(activity, "未能擦掉批注，请重试")
                            else if (editing?.id == mark.id) edit(null)
                        }
                    }
                }.show()
        }

        fun render(marks: List<Mark>) {
            export.isEnabled = marks.isNotEmpty()
            list.removeAllViews()
            if (marks.isEmpty()) {
                list.addView(shell.text("还没有批注", 13f, shell.paper.inkSoft))
                return
            }
            marks.forEach { mark ->
                val format = mark.format
                val where = format?.readerLocation().orEmpty().ifBlank { "位置待确认" }
                val row = LinearLayout(shell.dialogContext).apply { gravity = Gravity.CENTER_VERTICAL }
                val summary = "$where\n${mark.note.ifBlank { "仅标记" }.take(120)}"
                row.addView(shell.text(summary, 13f).apply {
                    setPadding(0, shell.dp(6), shell.dp(6), shell.dp(6))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (format?.jumps == true) {
                    row.addView(shell.button("定位") {
                        if (jump(format)) dialog.dismiss()
                        else toast(activity, "当前原件无法定位到这处批注")
                    })
                }
                row.addView(shell.button("操作") {
                    shell.dialog().setTitle(where).setItems(arrayOf("编辑", "擦掉")) { _, choice ->
                        if (choice == 0) edit(mark) else confirmDelete(mark)
                    }.setNegativeButton("取消", null).show()
                })
                list.addView(row)
            }
        }

        export.setOnClickListener {
            val actions = arrayOf("复制 Markdown", "另存 Markdown", "另存 HTML", "交给 AI")
            shell.dialog().setTitle("本篇批注").setItems(actions) { _, item ->
                when (item) {
                    1, 2 -> activity.startActivity(FormatMarkdownExportActivity.createIntent(activity, docId, fileName, html = item == 2))
                    else -> store.appScope.launch {
                        val markdown = runCatching { store.exporter.formatMarkdown(docId) }.getOrNull()
                        activity.runOnUiThread {
                            if (!alive(activity, dialog)) return@runOnUiThread
                            if (markdown.isNullOrBlank()) toast(activity, "没有可导出的批注")
                            else if (item == 0) toast(activity, copyExportText(activity, "圈点批注", markdown).message)
                            else handoff(shell, markdown)
                        }
                    }
                }
            }.setNegativeButton("取消", null).show()
        }

        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val text = input.text.toString().trim()
                val mark = editing
                val selectedPen = pen
                if (text.isEmpty() && mark == null) {
                    input.error = "写点什么再保存"
                    return@setOnClickListener
                }
                save.isEnabled = false
                store.appScope.launch {
                    val saved = runCatching {
                        if (mark == null) store.marks.annotate(docId, selectedPen, text, anchor)
                        else checkNotNull(store.marks.note(mark.id, text, selectedPen))
                    }.isSuccess
                    activity.runOnUiThread {
                        if (!alive(activity, dialog)) return@runOnUiThread
                        save.isEnabled = true
                        if (saved) {
                            edit(null)
                            toast(activity, "批注已保存")
                        } else input.error = "未能保存，请重试"
                    }
                }
            }
        }
        dialog.show()
        val updates = store.appScope.launch {
            store.marks.observeForDoc(docId).collectLatest { all ->
                val shown = all.filter { it.format?.kind == kind }.sortedWith(formatAnnotationOrder)
                withContext(Dispatchers.Main) {
                    if (alive(activity, dialog)) render(shown)
                }
            }
        }
        dialog.setOnDismissListener { updates.cancel() }
    }

    private fun handoff(shell: FormatReaderShell, markdown: String) {
        val activity = shell.activity
        if (markdown.length > MAX_SHARED_TEXT_LENGTH) {
            toast(activity, "批注过长，请另存为 Markdown")
            return
        }
        val preview = markdown.take(1_600)
        shell.dialog().setTitle("交给 AI · 本篇批注")
            .setMessage(preview + if (markdown.length > preview.length) "\n\n仅预览前 1,600 字" else "")
            .setNegativeButton("取消", null).setPositiveButton("发送到其他应用") { _, _ ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, markdown)
                }
                if (runCatching { activity.startActivity(Intent.createChooser(intent, "交给 AI")) }.isFailure) {
                    toast(activity, "无法打开分享，请另存为文件")
                }
            }.show()
    }

    private fun whereLine(anchor: FormatAnchor): String {
        val where = anchor.readerLocation().ifBlank { "位置待确认" }
        val value = anchor.value.take(90)
        return if (value.isBlank()) "当前 · $where" else "当前 · $where\n$value"
    }

    private fun alive(activity: Activity, dialog: AlertDialog): Boolean =
        !activity.isFinishing && !activity.isDestroyed && dialog.isShowing

    private fun toast(activity: Activity, message: String) {
        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_SHORT).show()
    }
}
