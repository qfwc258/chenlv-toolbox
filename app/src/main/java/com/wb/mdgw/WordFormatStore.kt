package com.wb.mdgw

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/**
 * 用户自定义 Word 排版方案：可保存多套、随时切换。
 *
 * 一套方案完整固化 [GovDocSpec]（字体/字号/行距/缩进/页边距/对齐/页码/引号等），
 * 外加标题字体覆盖与落款右缩进——与 Word 页现有的排版控制项一一对应。
 * 存 filesDir/word_formats.json，自动纳入 App 备份。
 */
@Serializable
data class WordFormatProfile(
    val id: String,
    val name: String,
    val spec: GovDocSpec,
    val titleFont: String = "",
    val smartQuotes: Boolean = false,
    val pageNumber: Boolean = false,
    val signRightChars: Int = 4,
    val updatedAt: Long = System.currentTimeMillis()
) {
    /** 转成导出引擎所需参数（spec 用方案自带的完整配置） */
    fun toOptions(): MdToGongwen.Options = MdToGongwen.Options(
        spec = spec,
        mainTitleFont = titleFont.ifBlank { spec.mainTitleFont },
        smartQuotes = smartQuotes,
        pageNumber = pageNumber,
        signRightChars = signRightChars
    )

    /** 列表摘要，如「诉讼文书 · 仿宋14pt · 行距25」 */
    fun summary(): String = "${spec.specName} · ${spec.bodyFont}${spec.bodySizePt.toInt()}pt · 行距${spec.lineSpacingPt.toInt()}pt"
}

/** 纯 JVM 增删改查逻辑，便于单测 */
object WordFormatOps {
    fun upsert(all: List<WordFormatProfile>, item: WordFormatProfile): List<WordFormatProfile> =
        listOf(item) + all.filterNot { it.id == item.id }

    fun remove(all: List<WordFormatProfile>, id: String): List<WordFormatProfile> =
        all.filterNot { it.id == id }

    fun find(all: List<WordFormatProfile>, id: String): WordFormatProfile? =
        all.firstOrNull { it.id == id }

    fun newId(): String = UUID.randomUUID().toString()

    /** 从当前 AppSettings 状态固化为一个新方案 */
    fun fromCurrent(
        name: String,
        spec: GovDocSpec,
        titleFont: String,
        smartQuotes: Boolean,
        pageNumber: Boolean,
        signRightChars: Int
    ) = WordFormatProfile(
        id = newId(),
        name = name.trim(),
        spec = spec,
        titleFont = titleFont,
        smartQuotes = smartQuotes,
        pageNumber = pageNumber,
        signRightChars = signRightChars.coerceIn(0, 8)
    )
}

object WordFormatStore : JsonFileStore<List<WordFormatProfile>>() {
    override val fileName: String = "word_formats.json"
    override fun serializer(): KSerializer<List<WordFormatProfile>> = ListSerializer(WordFormatProfile.serializer())

    fun load(context: Context): List<WordFormatProfile> = read(context) ?: emptyList()
    fun save(context: Context, profiles: List<WordFormatProfile>) = write(context, profiles)
}
