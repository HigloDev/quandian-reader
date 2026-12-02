package app.quandian.ui.ports

import android.net.Uri
import app.quandian.core.format.FormatAnchor
import app.quandian.data.model.ImportChoice
import app.quandian.data.model.ImportConflict
import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt
import androidx.compose.runtime.staticCompositionLocalOf
import app.quandian.core.model.Block
import app.quandian.core.model.DocKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.search.Hit
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow

/**
 * UI 与数据层之间的唯一接缝。
 *
 * 界面不认识 Room、不认识 DataStore、不认识 ContentResolver。它只认识这七个口子。
 * 这样做的直接好处：`ui/` 可以在一份内存实现上跑预览、跑截图、跑「没有设备也能看」
 * 的验收，而不需要数据库。数据层写好之后，只要在 `MainActivity` 里把真实实现
 * provide 进 [LocalQuandianDeps]，界面一行不用改。
 *
 * 见 `docs/UI-CONTRACT.md`。
 */

/** 版心宽度。数值是正文栏的最大宽度（dp），页边栏固定 240dp。 */
enum class LineWidth(val key: String, val label: String, val maxWidthDp: Int) {
    NARROW("narrow", "窄", 500),
    NORMAL("normal", "常", 600),
    WIDE("wide", "宽", 720);

    companion object {
        fun of(raw: String?): LineWidth = entries.firstOrNull { it.key == raw } ?: NORMAL
    }
}

/**
 * 渲染档。默认最严；每一档都要能说清「会发生什么」。
 *
 * [detail] 是设置页里那句长说明；[frameNote] 是原样预览上方那条说明条，
 * 短一截，因为它是挡在内容上的。两处文案必须一致地描述同一件事——
 * 三个字段放一起，改一个就不会漏掉另一个。
 */
enum class ReaderMode(
    val key: String,
    val label: String,
    val detail: String,
    val frameNote: String,
) {
    STATIC(
        key = "static",
        label = "静读",
        detail = "不跑脚本，不联网。文字由本机排版，可以直接划线。",
        frameNote = "不跑脚本，不联网。字由本机排版，可以直接划线。",
    ),
    LIVE(
        key = "live",
        label = "演算",
        detail = "页面脚本可以运行，但拦掉一切网络请求。用于网页 PPT 与图表。这一档里字由页面自己排，圈不了。",
        frameNote = "脚本可以运行，但源不透明：读不到本机档案，外连与表单被断。",
    ),
    SEALED(
        key = "sealed",
        label = "隔离",
        detail = "脚本跑在自己的虚拟站点里，拿不到本机任何东西。弹窗、下载、表单全关。这一档也圈不了。",
        frameNote = "只给脚本执行权，弹窗、下载、表单、父页面通信全部关闭。",
    );

    companion object {
        fun of(raw: String?): ReaderMode = entries.firstOrNull { it.key == raw } ?: STATIC
    }
}

/**
 * 阅读设置。
 *
 * [fontSize] 是正文磅值（sp），14..24。行高按 1.82 倍跟随，所以只存一个数。
 */
@Immutable
data class UiSettings(
    /** 全界面字号档位。一个乘数管正文、标签、按钮、标题。 */
    val textScale: app.quandian.ui.theme.TextScale = app.quandian.ui.theme.TextScale.S,
    val fontSize: Int = 17,
    val lineWidth: LineWidth = LineWidth.NORMAL,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val readerMode: ReaderMode = ReaderMode.STATIC,
) {
    /**
     * 正文实际字号：用户存的基础磅值 × 全局档位乘数。
     *
     * 存的是**基础值**，所以改档位不会把用户精心调过的 19 冲掉——
     * 19 仍是 19，只是按档位再放大一次。
     */
    val scaledFontSize: Int get() = (fontSize * textScale.factor).roundToInt()

    /** 行高按实际字号的 1.82 倍派生，永远跟得上字号。 */
    val scaledLineHeightSp: Int get() = (scaledFontSize * 1.78f).toInt()

    /** 基础行高，只在没有档位的地方用。 */
    val lineHeightSp: Int get() = (fontSize * 1.82f).toInt()

    companion object {
        const val MIN_FONT = 14
        const val MAX_FONT = 24
    }
}

/** 书架上的一张卡片。缩略区要画真实排版，所以带上前几个 Block。 */
@Immutable
data class ShelfDoc(
    val id: String,
    val name: String,
    val title: String,
    val kind: DocKind,
    val addedAt: Long,
    val inkCount: Int,
    val excerpt: List<Block>,
    val sizeBytes: Long = 0L,
    /** 最后一次阅读时间。0 = 没打开过，界面上就不能说「继续阅读」。 */
    val lastOpenedAt: Long = 0L,
    /** 最近一条写了字的批注；null = 还没有写过字的批注。 */
    val recentNote: ShelfNote? = null,
    /** 进度所在章节或原稿位置。 */
    val progressChapter: String? = null,
    val noteCount: Int = 0,
    val shelfGroup: String = "",
)

/** 书架上「最近批注」那一行要的东西。 */
data class ShelfNote(
    val markId: String,
    val text: String,
    val quote: String,
    val penLabel: String,
)

/** 阅读台要的一份文档。文本一字不改地来自 core 的解析结果。 */
@Immutable
data class ReaderDoc(
    val id: String,
    val name: String,
    val title: String,
    val kind: DocKind,
    val blocks: List<Block>,
    val plainText: String,
    /** 演算/隔离档用的原文（HTML 源码）。单文件 HTML 走这条。 */
    val sourceHtml: String? = null,
    /** ZIP 网页包解出来的包内文件。虚拟站点按 path 一个个发。 */
    val bundle: List<BundledFile> = emptyList(),
    val originalPath: String? = null,
    val progress: Int = 0,
    val contentDigest: String? = null,
) {
    /** 这一份能不能进原样预览：有包，或者有 HTML 原文。 */
    val canRenderRaw: Boolean
        get() = bundle.isNotEmpty() || (kind == DocKind.HTML && !sourceHtml.isNullOrBlank())
}

/**
 * 包内一个文件。
 *
 * 界面自己的一份形状，不引 `data.model.BundleEntry`：`ui/ports` 是界面与数据层
 * 之间唯一的接缝，接缝里不该出现对方的类型。适配在 `DataDeps` 里做，一行 map。
 */
class BundledFile(
    val path: String,
    val mime: String,
    val bytes: ByteArray,
) {
    val isHtml: Boolean
        get() = mime == "text/html" || path.endsWith(".html", true) || path.endsWith(".htm", true)

    override fun equals(other: Any?): Boolean =
        other is BundledFile && path == other.path && mime == other.mime && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = (path.hashCode() * 31 + mime.hashCode()) * 31 + bytes.contentHashCode()
}

/** 圈点本里的一条证物。编号在 UI 层生成——它就是「第几处」，属于呈现。 */
@Immutable
data class DossierEntry(
    val no: Int,
    val mark: Mark,
    val docName: String,
    val textSection: String? = null,
)

/** 导入结果。失败要说清楚哪个文件、哪一步，而不是一个布尔。 */
@Immutable
data class ImportResult(
    val added: Int = 0,
    val skipped: Int = 0,
    val problem: String? = null,
    val openedDocId: String? = null,
    val existing: Int = 0,
    val canceled: Int = 0,
)

// ── 口子 ──────────────────────────────────────────────────────────────────

interface ShelfPort {
    val shelf: Flow<List<ShelfDoc>>
    suspend fun removeSelected(ids: Set<String>): Int
    suspend fun groupSelected(ids: Set<String>, group: String): Int
}

interface ReaderPort {
    suspend fun doc(docId: String): ReaderDoc?
    fun marks(docId: String): Flow<List<Mark>>
    suspend fun annotationLocation(docId: String, markId: String): FormatAnchor? = null

    /**
     * 落笔。
     *
     * 参数是**全文偏移**，不是锚点：锚点必须从正文现算（`AnchorResolver.makeAnchor`），
     * 这条规矩放在实现里比放在界面里可靠。返回落定后的墨迹——同一区间再划一次是
     * 换笔色，会复用原 id，所以界面的落笔动画应该等这个返回值。
     */
    suspend fun ink(
        docId: String,
        pen: Pen,
        plainText: String,
        start: Int,
        end: Int,
        note: String = "",
    ): Mark

    suspend fun saveReview(docId: String, plain: String, change: app.quandian.core.model.ReviewChange)
    suspend fun note(markId: String, note: String, pen: Pen)
    suspend fun erase(markId: String)
    suspend fun progress(docId: String, charOffset: Int)
    suspend fun recordReading(docId: String) = Unit
}

interface SearchPort {
    suspend fun search(query: String): List<Hit>
}

interface DossierPort {
    /** [docId] 为 null 时是全部文档的圈点本。 */
    suspend fun entries(docId: String?): List<DossierEntry>
    fun observeAll(): Flow<List<DossierEntry>> = kotlinx.coroutines.flow.flow { emit(entries(null)) }
    suspend fun markdown(docId: String?): String
    suspend fun html(docId: String?): String
}

interface SettingsPort {
    val settings: Flow<UiSettings>
    suspend fun save(next: UiSettings)
}

/** SAF / ACTION_SEND / ACTION_VIEW 都从这里进来。 */
interface ImportPort {
    suspend fun importIncoming(
        uris: List<Uri>,
        choose: suspend (ImportConflict) -> ImportChoice,
    ): ImportResult
}

/** 圈点本的出口。返回 false 表示没能写出文件（要如实告诉用户）。 */
interface ExportPort {
    suspend fun copyMarkdown(docId: String?): app.quandian.data.exports.ExportCopyResult
    suspend fun shareHtml(docId: String?): Boolean
    suspend fun fileText(docId: String?, format: app.quandian.core.reading.MaterialFormat): String? = null
}

interface BackupPort {
    suspend fun export(uri: Uri): String
    suspend fun exportSelected(uri: Uri, ids: Set<String>): String
    suspend fun restore(uri: Uri): String
}

/** 界面需要的全部外部能力。 */
@Immutable
data class QuandianDeps(
    val shelf: ShelfPort,
    val reader: ReaderPort,
    val search: SearchPort,
    val dossier: DossierPort,
    val settings: SettingsPort,
    val imports: ImportPort,
    val exports: ExportPort,
    val backup: BackupPort? = null,
)

/**
 * 真实实现在 App 启动时 provide 进来；没有就退到内存实现（预览、截图、演示都用它）。
 */
val LocalQuandianDeps = staticCompositionLocalOf<QuandianDeps?> { null }
