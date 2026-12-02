package app.quandian

import app.quandian.core.dossier.DossierBuilder
import app.quandian.core.dossier.Exhibit
import app.quandian.core.model.Pen
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 生成一份真实的圈点本样例，落进 dist/。
 *
 * 这不是摆设：它走的是 App 导出时同一条 code path（DossierBuilder），
 * 所以 dist 里那份 HTML 的质量就等于用户拿到手的质量。
 */
class DossierSampleTest {

    private val exhibits = listOf(
        Exhibit(
            1,
            "读的时候手会痒。看到关键句想划一下，想到什么想写在旁边。",
            "整篇的题眼。产品要接住这个动作，不是把它当噪音。",
            Pen.JU, "二〇二六年的本地阅读.md", "今天 02:41",
        ),
        Exhibit(
            2,
            "收藏只能标整个文件",
            "所以「收藏」这个动作在阅读里几乎没有用——读完一份 40 页的报告，收藏它等于什么也没记住。",
            Pen.DIAN, "二〇二六年的本地阅读.md", "今天 02:42",
        ),
        Exhibit(
            3,
            "划线存的是引文，不是坐标",
            "可以引用的定义。文件被改过也能贴回原句，靠的就是这句。",
            Pen.SONG, "二〇二六年的本地阅读.md", "今天 02:43",
        ),
        Exhibit(
            4,
            "页边不是留白。留白是「这里没有内容」，页边是「这里等着内容」。",
            "页边是结构线。位置本身携带信息：批在哪一段旁边，就是批那一段。",
            Pen.JU, "页边.md", "今天 02:44",
        ),
        Exhibit(
            5,
            "古人读书，遇到要紧处在字旁画圈，再紧要处圈里加点。",
            "产品名就从这句来。圈点是一个动作，不是结果。",
            Pen.SONG, "页边.md", "今天 02:45",
        ),
    )

    @Test
    fun writeSample() {
        // 样例产物落在本工程 build/ 下，可用 -Dquandian.samples=... 改。
        val out = File(System.getProperty("quandian.samples") ?: "build/samples").apply { mkdirs() }
        val date = SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date())

        val html = DossierBuilder.toHtml("二〇二六年的本地阅读 · 圈点本", exhibits, date)
        val md = DossierBuilder.toMarkdown("二〇二六年的本地阅读 · 圈点本", exhibits, date)

        File(out, "圈点本-样例.html").writeText(html)
        File(out, "圈点本-样例.md").writeText(md)

        assertTrue(html.contains("第 01 处"))
        assertTrue(html.contains("第 05 处"))
        assertTrue(html.contains("圈点本"))
        assertTrue(!html.contains("http://") && !html.contains("https://"))
        assertTrue(md.contains("## 第 01 处"))
        assertTrue(File(out, "圈点本-样例.html").length() > 3000)
    }
}
