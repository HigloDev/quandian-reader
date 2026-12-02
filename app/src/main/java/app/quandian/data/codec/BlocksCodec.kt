package app.quandian.data.codec

import app.quandian.core.model.Block
import app.quandian.data.model.BlockDto
import app.quandian.data.model.toBlock
import app.quandian.data.model.toDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Block 列表 ⇄ JSON。
 *
 * 落库的 `blocksJson` 全从这里过。三件事必须成立：
 * 1. 往返不丢字段（含 span 的斜体与链接 href）；
 * 2. 旧库里的坏 JSON 不许让书架炸掉 —— 读失败返回空表，由上层退回「重新解析 source」；
 * 3. 空列表编码成 `[]` 而不是 `null`，SQLite 里看着干净。
 */
object BlocksCodec {

    val json: Json = Json {
        // 库里的 JSON 是我们自己写的，但字段会随版本增删，必须容错
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        // 中文直接写出来，方便肉眼查库，也避免 unicode 转义把 JSON 撑大
        // （Block.plain 里全是中文，转义后体积翻三倍）
    }

    fun encode(blocks: List<Block>): String =
        json.encodeToString(ListSerializer(BlockDto.serializer()), blocks.map { it.toDto() })

    fun decode(raw: String): List<Block> {
        if (raw.isBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(BlockDto.serializer()), raw).map { it.toBlock() }
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }
}
