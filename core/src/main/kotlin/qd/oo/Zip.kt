package qd.oo

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** OOXML zip 包：把全部 part 读入内存（样本为小文件，M0 够用）。 */
class OOZip(bytes: ByteArray) {
    val parts: Map<String, ByteArray>

    init {
        val m = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) {
                    val buf = ByteArrayOutputStream()
                    z.copyTo(buf, 1 shl 16)
                    m[e.name] = buf.toByteArray()
                }
                z.closeEntry()
            }
        }
        parts = m
    }

    fun part(name: String): ByteArray? = parts[name]
    fun has(name: String): Boolean = parts.containsKey(name)
}

data class Rel(val id: String, val type: String, val target: String, val external: Boolean)

/** 某个 part 的 .rels 解析结果。 */
class Rels private constructor(
    /** rels 文件所在 part 的目录（用于相对路径解析）。 */
    val baseDir: String,
    val list: List<Rel>,
) {
    val byId: Map<String, Rel> = list.associateBy { it.id }

    fun byType(suffix: String): Rel? =
        list.firstOrNull { it.type.substringAfterLast('/') == suffix || it.type.endsWith(suffix) }

    fun byTypes(vararg suffixes: String): List<Rel> =
        list.filter { r -> suffixes.any { s -> r.type.substringAfterLast('/') == s } }

    /** 解析该 rel 相对 baseDir 的最终 part 路径。 */
    fun resolve(rel: Rel): String {
        if (rel.external || rel.target.startsWith("http")) return rel.target
        return normalize(baseDir, rel.target)
    }

    companion object {
        fun relsPathOf(partPath: String): String {
            val i = partPath.lastIndexOf('/')
            val dir = if (i < 0) "" else partPath.substring(0, i)
            val file = if (i < 0) partPath else partPath.substring(i + 1)
            return if (dir.isEmpty()) "_rels/$file.rels" else "$dir/_rels/$file.rels"
        }

        fun parse(xml: qd.xml.XNode, baseDir: String): Rels {
            val rels = xml.all("Relationship").map {
                Rel(
                    id = it.attr("Id") ?: "",
                    type = it.attr("Type") ?: "",
                    target = it.attr("Target") ?: "",
                    external = it.attr("TargetMode") == "External",
                )
            }
            return Rels(baseDir, rels)
        }
    }
}

/** 规整相对路径："ppt/slides" + "../charts/chart1.xml" -> "ppt/charts/chart1.xml"。
 *  rel 以 "/" 开头时为 OPC 包根绝对路径（如 "/xl/styles.xml"）：不与 dir 拼接，直接从包根解析。 */
fun normalize(dir: String, rel: String): String {
    val out = ArrayList<String>()
    if (!rel.startsWith("/")) dir.split('/').filter { it.isNotEmpty() }.forEach { out.add(it) }
    rel.trimStart('/').split('/').filter { it.isNotEmpty() }.forEach {
        when (it) {
            "." -> {}
            ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
            else -> out.add(it)
        }
    }
    return out.joinToString("/")
}

fun dirOf(partPath: String): String {
    val i = partPath.lastIndexOf('/')
    return if (i < 0) "" else partPath.substring(0, i)
}
