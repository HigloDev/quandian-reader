package app.quandian.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * ZIP 网页包里的一个文件。
 *
 * 存进 `DocEntity.bundleJson` 的形状是 `[{"path":…,"mime":…,"b64":…}]`，
 * 单文件各自 base64。选 base64 而不是整包存一份原始 zip：WebView 的
 * `shouldInterceptRequest` 是**按文件**要数据的，解一次就能一直按路径吐，
 * 而且 JSON 在 SQLite 里是纯文本，出问题能肉眼查。
 */
@Serializable
data class BundleEntryDto(
    @SerialName("path") val path: String,
    @SerialName("mime") val mime: String,
    @SerialName("b64") val b64: String,
)

/**
 * 解出来的包内文件。
 *
 * [bytes] 参与 equals/hashCode 用内容比较——测试里要断言「解回来和原文件一致」，
 * 默认的引用比较会让断言变成永远失败。
 */
class BundleEntry(
    val path: String,
    val mime: String,
    val bytes: ByteArray,
) {
    val size: Int get() = bytes.size

    /** 文本资源直接给 String，方便虚拟站点与测试用。 */
    fun text(): String = bytes.toString(Charsets.UTF_8)

    fun isHtml(): Boolean = mime == "text/html" || path.endsWith(".html", true) || path.endsWith(".htm", true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BundleEntry) return false
        return path == other.path && mime == other.mime && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var r = path.hashCode()
        r = 31 * r + mime.hashCode()
        r = 31 * r + bytes.contentHashCode()
        return r
    }

    override fun toString(): String = "BundleEntry(path=$path, mime=$mime, size=${bytes.size})"
}
