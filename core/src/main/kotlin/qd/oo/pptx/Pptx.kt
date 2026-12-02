package qd.oo.pptx

import qd.oo.OOZip
import qd.oo.Rels
import qd.oo.dirOf

/**
 * PPTX 只读解析：按文件内布局坐标（EMU）提取幻灯片原 ID、标题/正文、
 * 表格、图表标签（类别/系列名与值，全部来自 chart part 的缓存）、
 * 图片（media 字节）、备注；未还原对象（外链视频/SmartArt/未知 graphicData）
 * 显式建模为 Unresolved，不隐瞒。
 */

data class PPara(
    val lvl: Int, val text: String, val szHpt: Int?, val bold: Boolean, val color: String?,
    val sourceParagraph: Int = 0,
)

sealed class PShape {
    abstract val x: Long
    abstract val y: Long
    abstract val cx: Long
    abstract val cy: Long
    abstract val name: String
    var sourceId: Long? = null
        internal set
    internal var sourceGeometry = true
}

data class TextBox(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val placeKind: String?,   // "title" / "body" / null（普通文本框）
    val fill: String?,        // srgbClr hex（无填充 null）
    val paras: List<PPara>,
) : PShape()

data class Picture(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val mediaPath: String,
) : PShape()

data class TableShape(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val colWidths: List<Long>,
    val rowHeights: List<Long>,
    val rows: List<List<String>>,
) : PShape()

data class ChartSeries(val name: String, val color: String?, val cats: List<String>, val vals: List<Double>)

data class ChartModel(
    val chartType: String,     // "bar" / "line" / "pie" / ...
    val title: String?,
    val valAxisTitle: String?,   // c:valAx 独立轴标题（如「万元」）
    val catAxisTitle: String?,   // c:catAx 轴标题（如有）
    val series: List<ChartSeries>,
)

data class ChartShape(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val chart: ChartModel,
) : PShape()

data class GroupShape(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val children: List<PShape>,
) : PShape()

/** 明示未还原的对象。 */
data class Unresolved(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val kind: String,          // “视频（外链）”“SmartArt图表” 等
    val detail: String,       // 外链地址 / graphicData uri 等
) : PShape()

/** 连接线（cxnSp）：x/y/cx/cy 为包围盒；实际方向看 start -> end（应用 flipH/flipV）。 */
data class Connector(
    override val x: Long, override val y: Long, override val cx: Long, override val cy: Long,
    override val name: String,
    val color: String?,          // a:ln 内 srgbClr（null 用默认色）
    val widthEmu: Long?,         // a:ln w
    val headArrow: String?,      // headEnd type（"none" 或缺失 -> null）
    val tailArrow: String?,      // tailEnd type（"none" 或缺失 -> null）
    val flipH: Boolean = false,  // a:xfrm flipH（兼容 "1"/"true"）
    val flipV: Boolean = false,  // a:xfrm flipV（兼容 "1"/"true"）
) : PShape() {
    /** 线段实际端点：headArrow 在 start，tailArrow 在 end。 */
    val start: Pair<Long, Long>
        get() = (x + if (flipH) cx else 0L) to (y + if (flipV) cy else 0L)
    val end: Pair<Long, Long>
        get() = (x + if (flipH) 0L else cx) to (y + if (flipV) 0L else cy)
}

class PptxSlide(
    val num: Int,              // 源页序号（1 起）
    val slideId: Long,         // presentation.xml 中的原始 sldId
    val shapes: List<PShape>,
    val notes: String?,
    private val uniqueDeclaredIds: Set<Long> = emptySet(),
) {
    val sourceObjects: List<PShape> by lazy {
        fun flatten(rows: List<PShape>): Sequence<PShape> = rows.asSequence().flatMap { shape ->
            if (shape is GroupShape) sequenceOf(shape) + flatten(shape.children) else sequenceOf(shape)
        }
        if (slideId <= 0) emptyList() else flatten(shapes).filter { shape ->
            shape.sourceGeometry && shape.sourceId in uniqueDeclaredIds && (shape.cx > 0L || shape.cy > 0L)
        }.toList()
    }

    fun sourceObject(id: Long): PShape? = sourceObjects.singleOrNull { it.sourceId == id }

    /** 布局复杂页：含非 title/body 文本对象或对象数 > 6。 */
    val complex: Boolean by lazy {
        shapes.size > 6 || shapes.any { it !is TextBox || (it.placeKind != "title" && it.placeKind != "body") }
    }
}

class PptxDoc(
    val slideW: Long,
    val slideH: Long,
    val slides: List<PptxSlide>,
    /** part 路径 -> 媒体字节（图片真实解码由 UI 层做）。 */
    val media: Map<String, ByteArray>,
    val legacyTextOnly: Boolean = false,
)

object PptxParser {

    fun parse(bytes: ByteArray): PptxDoc {
        val zip = OOZip(bytes)
        val rootRels = Rels.parse(qd.xml.Xml.parse(zip.part("_rels/.rels")!!), "")
        val presPath = rootRels.byType("officeDocument")?.let { rootRels.resolve(it) } ?: "ppt/presentation.xml"
        val presDir = dirOf(presPath)
        val pres = qd.xml.Xml.parse(zip.part(presPath)!!)
        val presRels = Rels.parse(qd.xml.Xml.parse(zip.part(Rels.relsPathOf(presPath))!!), presDir)

        val sldSz = pres["sldSz"]
        val slideW = sldSz?.longAttr("cx") ?: 12192000L
        val slideH = sldSz?.longAttr("cy") ?: 6858000L

        val slides = ArrayList<PptxSlide>()
        val mediaAll = HashMap<String, ByteArray>()
        pres.deepAll("sldId").forEachIndexed { idx, sldIdNode ->
            val rid = sldIdNode.attr("r:id") ?: return@forEachIndexed
            val rel = presRels.byId[rid] ?: return@forEachIndexed
            val slidePath = presRels.resolve(rel)
            val slideNode = qd.xml.Xml.parse(zip.part(slidePath)!!) // slideN.xml
            val slideDir = dirOf(slidePath)
            val slideRels = zip.part(Rels.relsPathOf(slidePath))
                ?.let { Rels.parse(qd.xml.Xml.parse(it), slideDir) }
            val shapes = ArrayList<PShape>()
            val spTree = slideNode.path("cSld", "spTree") ?: return@forEachIndexed
            for (child in spTree.children) {
                parseShape(child, slideRels, zip)?.let { shapes.add(it) }
            }
            // 收集本页全部图片媒体
            collectMedia(shapes, slideRels, zip, mediaAll)
            // 备注
            val notesRel = slideRels?.byType("notesSlide")
            val notes = notesRel?.let {
                val np = slideRels.resolve(it)
                val nn = qd.xml.Xml.parse(zip.part(np)!!)
                val body = nn.deepAll("sp").firstOrNull { sp ->
                    sp.path("nvSpPr", "nvPr", "ph")?.attr("type") == "body"
                } ?: nn.deepAll("sp").firstOrNull()
                body?.let { b -> b.deepAll("t").joinToString("") { t -> t.text } }
            }
            val uniqueIds = spTree.deepAll("cNvPr").mapNotNull { it.longAttr("id") }
                .groupingBy { it }.eachCount().filterValues { it == 1 }.keys
            slides.add(PptxSlide(idx + 1, sldIdNode.longAttr("id") ?: 0L, shapes, notes, uniqueIds))
        }
        return PptxDoc(slideW, slideH, slides, mediaAll)
    }

    /** 组内坐标变换：childOff/chExt -> 父坐标系。 */
    private class Tf(val sx: Double, val sy: Double, val dx: Long, val dy: Long) {
        fun x(v: Long): Long = dx + (v * sx).toLong()
        fun y(v: Long): Long = dy + (v * sy).toLong()
        fun cx(v: Long): Long = (v * sx).toLong()
        fun cy(v: Long): Long = (v * sy).toLong()
        fun compose(child: Tf): Tf = Tf(sx * child.sx, sy * child.sy, x(child.dx), y(child.dy))
    }

    private fun tfOf(grpXfrm: qd.xml.XNode, off: Pair<Long, Long>, ext: Pair<Long, Long>): Tf {
        val chOff = grpXfrm["chOff"]
        val chExt = grpXfrm["chExt"]
        val cox = chOff?.longAttr("x") ?: 0L
        val coy = chOff?.longAttr("y") ?: 0L
        val ccx = (chExt?.longAttr("cx") ?: ext.first).coerceAtLeast(1L)
        val ccy = (chExt?.longAttr("cy") ?: ext.second).coerceAtLeast(1L)
        val sx = ext.first.toDouble() / ccx
        val sy = ext.second.toDouble() / ccy
        return Tf(sx, sy, off.first - (cox * sx).toLong(), off.second - (coy * sy).toLong())
    }

    private fun parseTextBox(node: qd.xml.XNode, tf: Tf?): PShape {
        val spPr = node["spPr"]
        val (off, ext) = xfrmOf(spPr)
        val ph = node.path("nvSpPr", "nvPr", "ph")
        val name = node.path("nvSpPr", "cNvPr")?.attr("name") ?: "shape"
        val paras = ArrayList<PPara>()
        node["txBody"]?.all("p")?.forEachIndexed { index, p ->
            val lvl = p["pPr"]?.intAttr("lvl") ?: 0
            val run = p["r"]
            val txt = p.children.joinToString("") { run ->
                when (run.name) {
                    "br" -> "\n"
                    "r", "fld" -> run["t"]?.text.orEmpty()
                    else -> ""
                }
            }
            if (txt.isNotEmpty() || p.children.isNotEmpty()) {
                val rpr = run?.get("rPr")
                val szHpt = rpr?.intAttr("sz")
                val bold = (rpr?.attr("b") ?: "0") == "1"
                val color = rpr?.deepFirst("srgbClr")?.attr("val")
                    ?: p.path("pPr", "defRPr")?.deepFirst("srgbClr")?.attr("val")
                paras.add(PPara(lvl, txt, szHpt, bold, color, sourceParagraph = index + 1))
            }
        }
        return TextBox(tfX(tf, off.first), tfY(tf, off.second),
            tfCX(tf, ext.first), tfCY(tf, ext.second), name,
            ph?.attr("type"), fillOf(spPr), paras)
    }

    private fun xfrmOf(spPr: qd.xml.XNode?): Pair<Pair<Long, Long>, Pair<Long, Long>> {
        val x = spPr?.path("xfrm", "off")
        val e = spPr?.path("xfrm", "ext")
        val off = Pair(x?.longAttr("x") ?: 0L, x?.longAttr("y") ?: 0L)
        val ext = Pair(e?.longAttr("cx") ?: 0L, e?.longAttr("cy") ?: 0L)
        return off to ext
    }

    /** a:xfrm 布尔属性（flipH/flipV）：OOXML xsd:boolean 兼容 "1"/"true"。 */
    private fun flipOf(v: String?): Boolean = v == "1" || v == "true"

    private fun fillOf(spPr: qd.xml.XNode?): String? =
        spPr?.deepFirst("solidFill")?.deepFirst("srgbClr")?.attr("val")

    private fun parseShape(node: qd.xml.XNode, rels: Rels?, zip: OOZip, tf: Tf? = null): PShape? {
        val metadata = node.children.firstOrNull { it.name.startsWith("nv") }?.get("cNvPr")
        if (flipOf(metadata?.attr("hidden"))) return null
        return decodeShape(node, rels, zip, tf)?.apply {
            sourceId = metadata?.longAttr("id")?.takeIf { it in 1L..0xFFFFFFFFL }
            val transform = node["spPr"]?.get("xfrm") ?: node["grpSpPr"]?.get("xfrm") ?: node["xfrm"]
            val rotated = (transform?.longAttr("rot") ?: 0L) != 0L
            val flippedGroup = this is GroupShape &&
                (flipOf(transform?.attr("flipH")) || flipOf(transform?.attr("flipV")))
            if (rotated || flippedGroup) excludeAnchorGeometry(this)
        }
    }

    private fun excludeAnchorGeometry(shape: PShape) {
        shape.sourceGeometry = false
        if (shape is GroupShape) shape.children.forEach(::excludeAnchorGeometry)
    }

    private fun decodeShape(node: qd.xml.XNode, rels: Rels?, zip: OOZip, tf: Tf?): PShape? {
        when (node.name) {
            "sp" -> {
                return parseTextBox(node, tf)
            }
            "cxnSp" -> {
                val spPr = node["spPr"]
                val (off, ext) = xfrmOf(spPr)
                val xfrm = spPr?.get("xfrm")
                val name = node.path("nvCxnSpPr", "cNvPr")?.attr("name") ?: "connector"
                val ln = spPr?.get("ln")
                val color = ln?.deepFirst("srgbClr")?.attr("val")
                val w = ln?.longAttr("w")
                val head = ln?.get("headEnd")?.attr("type")?.takeIf { it != "none" }
                val tail = ln?.get("tailEnd")?.attr("type")?.takeIf { it != "none" }
                return Connector(tfX(tf, off.first), tfY(tf, off.second),
                    tfCX(tf, ext.first), tfCY(tf, ext.second), name, color, w, head, tail,
                    flipOf(xfrm?.attr("flipH")), flipOf(xfrm?.attr("flipV")))
            }
            "pic" -> {
                val spPr = node["spPr"]
                val (off, ext) = xfrmOf(spPr)
                val name = node.path("nvPicPr", "cNvPr")?.attr("name") ?: "picture"
                val x = tfX(tf, off.first); val y = tfY(tf, off.second)
                val cx = tfCX(tf, ext.first); val cy = tfCY(tf, ext.second)
                val videoLink = node.path("nvPicPr")?.deepFirst("videoFile")?.attr("r:link")
                if (videoLink != null) {
                    val rel = rels?.byId[videoLink]
                    val target = rel?.target ?: videoLink
                    return Unresolved(x, y, cx, cy, name, "视频（外链）", target)
                }
                val embed = node.deepFirst("blip")?.attr("r:embed") ?: return null
                val rel = rels?.byId[embed] ?: return null
                return Picture(x, y, cx, cy, name, rels.resolve(rel))
            }
            "graphicFrame" -> {
                val xfrmNode = node["xfrm"]
                val off = xfrmNode?.get("off")
                val ext = xfrmNode?.get("ext")
                val x = tfX(tf, off?.longAttr("x") ?: 0L)
                val y = tfY(tf, off?.longAttr("y") ?: 0L)
                val cx = tfCX(tf, ext?.longAttr("cx") ?: 0L)
                val cy = tfCY(tf, ext?.longAttr("cy") ?: 0L)
                val name = node.path("nvGraphicFramePr", "cNvPr")?.attr("name") ?: "graphic"
                val gd = node.path("graphic", "graphicData") ?: return null
                val uri = gd.attr("uri") ?: ""
                return when {
                    uri.endsWith("/table") -> parseTable(gd, x, y, cx, cy, name)
                    uri.endsWith("/chart") -> {
                        val rid = gd.deepFirst("chart")?.attr("r:id") ?: return null
                        val rel = rels?.byId[rid] ?: return null
                        val chartPath = rels.resolve(rel)
                        val chartNode = zip.part(chartPath)?.let { qd.xml.Xml.parse(it) } ?: return null
                        ChartShape(x, y, cx, cy, name, parseChart(chartNode))
                    }
                    uri.endsWith("/diagram") -> Unresolved(x, y, cx, cy, name, "SmartArt图表", uri)
                    else -> Unresolved(x, y, cx, cy, name, "未支持图形", uri)
                }
            }
            "grpSp" -> {
                val gpr = node["grpSpPr"]
                val (off, ext) = xfrmOf(gpr)
                val childTransform = gpr?.get("xfrm")?.let { tfOf(it, off, ext) }
                val tfc = childTransform?.let { tf?.compose(it) ?: it } ?: tf
                val name = node.path("nvGrpSpPr", "cNvPr")?.attr("name") ?: "group"
                val children = node.children.mapNotNull { parseShape(it, rels, zip, tfc) }
                return GroupShape(tfX(tf, off.first), tfY(tf, off.second),
                    tfCX(tf, ext.first), tfCY(tf, ext.second), name, children)
            }
            else -> return null
        }
    }

    private fun tfX(tf: Tf?, v: Long): Long = tf?.x(v) ?: v
    private fun tfY(tf: Tf?, v: Long): Long = tf?.y(v) ?: v
    private fun tfCX(tf: Tf?, v: Long): Long = tf?.cx(v) ?: v
    private fun tfCY(tf: Tf?, v: Long): Long = tf?.cy(v) ?: v

    private fun parseTable(gd: qd.xml.XNode, x: Long, y: Long, cx: Long, cy: Long, name: String): PShape? {
        val tbl = gd["tbl"] ?: return null
        val colW = tbl["tblGrid"]?.all("gridCol")?.mapNotNull { it.longAttr("w") } ?: emptyList()
        val rows = ArrayList<List<String>>()
        val rowH = ArrayList<Long>()
        tbl.all("tr").forEach { tr ->
            rowH.add(tr.longAttr("h") ?: 0L)
            rows.add(tr.all("tc").map { tc -> tc.deepAll("t").joinToString("") { it.text } })
        }
        return TableShape(x, y, cx, cy, name, colW, rowH, rows)
    }

    private fun parseChart(node: qd.xml.XNode): ChartModel {
        val chartNode = node["chart"] ?: node
        val title = chartNode.path("title", "tx", "rich")?.deepAll("t")?.joinToString("") { it.text }
        val plotArea = chartNode.path("plotArea") ?: chartNode
        val typeEl = plotArea.children.firstOrNull { it.name.endsWith("Chart") }
        val chartType = typeEl?.name?.removeSuffix("Chart")?.lowercase() ?: "bar"
        val valAxisTitle = plotArea.children.firstOrNull { it.name == "valAx" }
            ?.path("title", "tx", "rich")?.deepAll("t")?.joinToString("") { it.text }
        val catAxisTitle = plotArea.children.firstOrNull { it.name == "catAx" }
            ?.path("title", "tx", "rich")?.deepAll("t")?.joinToString("") { it.text }
        val sers = typeEl?.all("ser")?.map { ser ->
            val sname = ser.path("tx", "strRef", "strCache")?.deepFirst("v")?.text
                ?: ser["tx"]?.get("v")?.text   // 字面系列名 <c:tx><c:v>计划</c:v></c:tx>
                ?: "系列"
            val scolor = ser.path("spPr")?.deepFirst("srgbClr")?.attr("val")
            val cats = ser.path("cat", "strRef", "strCache")?.all("pt")?.mapNotNull { it["v"]?.text }
                ?: ser.path("cat", "strLit")?.all("pt")?.mapNotNull { it["v"]?.text }
                ?: ser.path("cat", "numRef", "numCache")?.all("pt")?.mapNotNull { it["v"]?.text }
                ?: ser.path("cat", "numLit")?.all("pt")?.mapNotNull { it["v"]?.text }
                ?: emptyList()
            val vals = ser.path("val", "numRef", "numCache")?.all("pt")?.mapNotNull { it["v"]?.text?.toDoubleOrNull() }
                ?: ser.path("val", "numLit")?.all("pt")?.mapNotNull { it["v"]?.text?.toDoubleOrNull() }
                ?: emptyList()
            ChartSeries(sname, scolor, cats, vals)
        } ?: emptyList()
        return ChartModel(chartType, title, valAxisTitle, catAxisTitle, sers)
    }

    private fun collectMedia(shapes: List<PShape>, rels: Rels?, zip: OOZip, out: HashMap<String, ByteArray>) {
        fun walk(ss: List<PShape>) {
            for (s in ss) {
                when (s) {
                    is Picture -> {
                        rels?.byId?.values?.find { rels.resolve(it) == s.mediaPath }?.let { rel ->
                            if (!rel.external) zip.part(s.mediaPath)?.let { out[s.mediaPath] = it }
                        }
                    }
                    is GroupShape -> walk(s.children)
                    else -> {}
                }
            }
        }
        walk(shapes)
    }
}
