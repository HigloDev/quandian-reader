package qd.xml

/**
 * 极简 XML 抽象层：事件序列 [XmlSeq] + 轻量树 [XNode]。
 * 事件实现由宿主提供：
 *  - JVM（单元测试/dump 工具）：javax.xml.stream 适配（src/test/qd/StaxXml.kt）
 *  - Android（app 模块）：android.util.Xml PullParser 适配
 * 元素与属性名统一剥掉命名空间前缀（OOXML 场景内本地名不冲突）。
 */
sealed class Xev {
    data class Start(val name: String, val attrs: Map<String, String>) : Xev()
    data class End(val name: String) : Xev()
    data class Text(val text: String) : Xev()
    data object EndDoc : Xev()
}

interface XmlSeq {
    fun next(): Xev
}

object Xml {
    /** 宿主在启动时注入。 */
    lateinit var factory: (ByteArray) -> XmlSeq

    fun parse(bytes: ByteArray): XNode {
        val seq = factory(bytes)
        var ev = seq.next()
        while (ev !is Xev.Start) {
            if (ev is Xev.EndDoc) throw IllegalArgumentException("empty document")
            ev = seq.next()
        }
        return build(ev as Xev.Start, seq, 0, XmlLimit())
    }

    private class XmlLimit(var nodes: Int = 0)

    private fun build(start: Xev.Start, seq: XmlSeq, depth: Int, limit: XmlLimit): XNode {
        require(depth < 128 && ++limit.nodes <= 1_500_000) { "文档的 XML 结构超过可读范围。" }
        val n = XNode(start.name, start.attrs)
        while (true) {
            when (val e = seq.next()) {
                is Xev.Start -> n.children.add(build(e, seq, depth + 1, limit))
                is Xev.End -> return n
                is Xev.Text -> n.appendText(e.text)
                Xev.EndDoc -> return n
            }
        }
    }
}

class XNode internal constructor(
    val name: String,
    val attrsRaw: Map<String, String>,
) {
    val children = ArrayList<XNode>()
    private val ownText = StringBuilder()

    internal fun appendText(t: String) { ownText.append(t) }

    /** 本元素子树全部文本拼接。 */
    val text: String
        get() = if (children.isEmpty()) ownText.toString()
                else ownText.toString() + children.joinToString("") { it.text }

    /** 先按原始名查（可含 r: 前缀，如 attr("r:id")），找不到再按本地名兜底。 */
    fun attr(k: String): String? = attrsRaw[k] ?: attrsRaw[qd.xml.localName(k)]
    fun longAttr(k: String): Long? = attr(k)?.toLongOrNull()
    fun intAttr(k: String): Int? = attr(k)?.toIntOrNull()

    operator fun get(name: String): XNode? = children.firstOrNull { it.name == name }
    fun all(name: String): List<XNode> = children.filter { it.name == name }

    /** 沿路径逐层取第一个子节点。 */
    fun path(vararg names: String): XNode? {
        var n: XNode? = this
        for (nm in names) { n = n?.get(nm) ?: return null }
        return n
    }

    /** 深度优先找第一个同名后代。 */
    fun deepFirst(name: String): XNode? {
        for (c in children) {
            if (c.name == name) return c
            c.deepFirst(name)?.let { return it }
        }
        return null
    }

    /** 深度优先收集全部同名后代（不含自身）。 */
    fun deepAll(name: String): List<XNode> {
        val out = ArrayList<XNode>()
        fun walk(n: XNode) {
            for (c in n.children) {
                if (c.name == name) out.add(c)
                walk(c)
            }
        }
        walk(this)
        return out
    }
}

/** 剥掉 "a:off" -> "off"。 */
fun localName(raw: String): String = raw.substringAfterLast(':')
