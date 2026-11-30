package com.wb.mdgw.docgen

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 生成文书模块「AI 填表」结果缓存。
 *
 * 按 (docTypeCode, caseKey) 唯一定位一份表单，缓存：
 *  - 粘贴的法律文书原文（[document]），关闭窗口后不必重新粘贴；
 *  - AI 原始返回 JSON（[rawResult]），直接解析复用，避免重复调用模型浪费 Token；
 *  - 用户上次的选择（模式 / 指令 / 覆盖已填）。
 *
 * 复用 [JsonFileStore] 的读写/静默失败机制，读写失败绝不影响正常编辑。
 */
@Serializable
data class DocGenAiFillCache(
    val docTypeCode: String = "",
    val caseKey: String = "",
    /** 0=粘贴文书拆解 1=指令补全 */
    val mode: Int = 0,
    val instruction: String = "",
    val document: String = "",
    val rawResult: String = "",
    val overwrite: Boolean = false,
    /** v5.2.0：上次勾选应用的字段 key（重开恢复勾选态，避免重算） */
    val selectedKeys: Set<String> = emptySet(),
    /** v5.2.0：上次 AI 填入的字段值快照——字段值被手动清空后可从缓存恢复 */
    val appliedValues: Map<String, String> = emptyMap(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val hasResult: Boolean get() = rawResult.isNotBlank()
    val hasDocument: Boolean get() = document.isNotBlank()
}

object DocGenAiFillCacheStore : JsonFileStore<List<DocGenAiFillCache>>() {
    override val fileName: String = "docgen_ai_fill_cache.json"
    override fun serializer(): KSerializer<List<DocGenAiFillCache>> =
        ListSerializer(DocGenAiFillCache.serializer())

    fun all(context: Context): List<DocGenAiFillCache> = read(context) ?: emptyList()

    fun find(context: Context, docTypeCode: String, caseKey: String): DocGenAiFillCache? =
        all(context).firstOrNull { it.docTypeCode == docTypeCode && it.caseKey == caseKey }

    fun save(context: Context, cache: DocGenAiFillCache) {
        val list = all(context).toMutableList()
        val idx = list.indexOfFirst { it.docTypeCode == cache.docTypeCode && it.caseKey == cache.caseKey }
        val copy = cache.copy(updatedAt = System.currentTimeMillis())
        if (idx >= 0) list[idx] = copy else list.add(copy)
        write(context, list)
    }

    fun delete(context: Context, docTypeCode: String, caseKey: String) {
        val list = all(context).filterNot { it.docTypeCode == docTypeCode && it.caseKey == caseKey }
        write(context, list)
    }
}
