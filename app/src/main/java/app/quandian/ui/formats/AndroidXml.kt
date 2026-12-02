package app.quandian.ui.formats

import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import qd.xml.Xev
import qd.xml.XmlSeq
import qd.xml.localName

/**
 * Android 侧 XML 事件适配：android.util.Xml 的 KXmlParser（平台内建，零第三方依赖）。
 *
 * android.util.Xml.newPullParser() 开启了命名空间处理（getName 返回本地名，
 * getAttributeName 也只返回本地名）——历史上 r:id 与无前缀 id 曾因此互相覆盖，
 * 导致幻灯片原始 sldId 丢失（显示 ID0）。
 * 现按命名空间 URI 构建 canonical 键：
 *  - 关系命名空间属性 -> "r:" + 本地名（r:id / r:embed / r:link）
 *  - 其它有前缀属性 -> "前缀:本地名"
 *  - 无命名空间属性 -> 本地名（保留无前缀 id）
 * 与 JVM StaxXml（原始 前缀:本地名）对同一文件产出一致键集合。
 */
object AndroidXml {

    private const val REL_NS =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    fun newSeq(bytes: ByteArray): XmlSeq {
        val p = android.util.Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)
        return object : XmlSeq {
            override fun next(): Xev {
                when (p.next()) {
                    XmlPullParser.START_TAG -> {
                        val m = HashMap<String, String>()
                        for (i in 0 until p.attributeCount) {
                            val local = p.getAttributeName(i)
                            val prefix = runCatching { p.getAttributePrefix(i) }.getOrNull()
                            val ns = runCatching { p.getAttributeNamespace(i) }.getOrNull()
                            val key = when {
                                !prefix.isNullOrEmpty() -> "$prefix:$local"
                                ns == REL_NS -> "r:$local"
                                else -> local
                            }
                            m[key] = p.getAttributeValue(i)
                        }
                        return Xev.Start(localName(p.name), m)
                    }
                    XmlPullParser.END_TAG -> return Xev.End(localName(p.name))
                    XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF ->
                        return Xev.Text(p.text ?: "")
                    XmlPullParser.END_DOCUMENT -> return Xev.EndDoc
                    else -> return next()
                }
            }
        }
    }
}
