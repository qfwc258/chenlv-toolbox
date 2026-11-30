package com.wb.mdgw.elementdoc

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 要素式文书「AI 填写要素」结果缓存。
 *
 * 按 (templateId, caseName) 唯一定位一份草稿，缓存三段可复用的东西：
 *  - 粘贴的法律文书原文（[document]），关闭窗口后不必重新粘贴；
 *  - AI 原始返回 JSON（[rawResult]），直接解析复用，避免重复调用模型浪费 Token；
 *  - 用户上次的选择（模式 / 指令 / 覆盖已填）。
 *
 * 复用 [JsonFileStore] 的读写/静默失败机制，读写失败绝不影响正常编辑。
 */
@Serializable
data class ElementAiFillCache(
    val templateId: String = "",
    val caseName: String = "",
    /** 0=粘贴文书拆解 1=指令补全 */
    val mode: Int = 0,
    val instruction: String = "",
    val document: String = "",
    val rawResult: String = "",
    val overwrite: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
) {
    /** 是否含有可复用的 AI 识别结果 */
    val hasResult: Boolean get() = rawResult.isNotBlank()
    /** 是否粘贴过原文 */
    val hasDocument: Boolean get() = document.isNotBlank()
}

object ElementAiFillCacheStore : JsonFileStore<List<ElementAiFillCache>>() {
    override val fileName: String = "element_ai_fill_cache.json"
    override fun serializer(): KSerializer<List<ElementAiFillCache>> =
        ListSerializer(ElementAiFillCache.serializer())

    fun all(context: Context): List<ElementAiFillCache> = read(context) ?: emptyList()

    fun find(context: Context, templateId: String, caseName: String): ElementAiFillCache? =
        all(context).firstOrNull { it.templateId == templateId && it.caseName == caseName }

    /** 保存（同 key 覆盖） */
    fun save(context: Context, cache: ElementAiFillCache) {
        val list = all(context).toMutableList()
        val idx = list.indexOfFirst { it.templateId == cache.templateId && it.caseName == cache.caseName }
        val copy = cache.copy(updatedAt = System.currentTimeMillis())
        if (idx >= 0) list[idx] = copy else list.add(copy)
        write(context, list)
    }

    fun delete(context: Context, templateId: String, caseName: String) {
        val list = all(context).filterNot { it.templateId == templateId && it.caseName == caseName }
        write(context, list)
    }
}
