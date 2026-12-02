package app.quandian.ui.reading

import app.quandian.core.model.Mark
import app.quandian.core.reading.MaterialFactory
import app.quandian.core.reading.MaterialMarkInput
import app.quandian.core.reading.ReadingMaterial
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.reader.resolveMarks

/**
 * 界面侧唯一负责「文档 + 墨迹 → 材料」的地方。
 *
 * 导出、交给 AI、只看批注三处都调这一个函数，段号与出处就不会各写一遍再对不上。
 * 定位失败（`resolved == null`）的墨迹**仍然进材料**：引文和批注是用户的，
 * 能不能找回原位是另一件事，不该因为定位失败就把它从导出里删掉。
 */
fun materialOf(doc: ReaderDoc, marks: List<Mark>): ReadingMaterial {
    val resolved = resolveMarks(marks, doc.plainText)
    val inputs = resolved.map { inked ->
        val r = inked.resolved
        MaterialMarkInput(
            id = inked.id,
            penLabel = inked.mark.reviewScope?.let { it.label + "修改意见" } ?: inked.pen.label,
            reviewScope = inked.mark.reviewScope,
            // 定位不到时给 -1：MaterialFactory 会判成「未定位」，保留原引文与批注
            start = r?.start ?: -1,
            end = r?.end ?: -1,
            quote = inked.mark.anchor.quote,
            note = inked.mark.note,
        )
    }
    return MaterialFactory.from(
        docTitle = doc.title,
        fileName = doc.name,
        blocks = doc.blocks,
        marks = inputs,
        contentDigest = doc.contentDigest,
    )
}
