package com.wb.mdgw.aifill

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 全 App 共用的「AI 填表」结果缓存。
 *
 * 按 [scopeKey] 唯一定位一份表单。scopeKey 由各模块 Adapter 生成，必须包含
 * 类型/案名等隔离维度，例如 `element|<templateId>|<caseName>`、`catalog|evidence`。
 * 这样字段结构变化也不会让缓存失效（不像旧版用字段 key 列表当 key）。
 *
 * 缓存内容：粘贴原文、AI 原始返回 JSON（复用免 Token）、模式/指令/覆盖选项、
 * 上次勾选集合与已填值快照（字段被清空后可恢复）。
 */
@Serializable
data class AiFillCache(
    val scopeKey: String = "",
    val mode: Int = AiFillCore.MODE_EXTRACT,
    val instruction: String = "",
    val document: String = "",
    val rawResult: String = "",
    val overwrite: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val appliedValues: Map<String, String> = emptyMap(),
    /** 用户在预览区手动改过的值（key -> 改后值），重开浮层时保留 */
    val editedValues: Map<String, String> = emptyMap(),
    /** 用户手动改过的案名（空表示未改，沿用 AI 结果） */
    val editedCaseName: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    val hasResult: Boolean get() = rawResult.isNotBlank()
    val hasDocument: Boolean get() = document.isNotBlank()
}

object AiFillCacheStore : JsonFileStore<List<AiFillCache>>() {
    override val fileName: String = "aifill_cache.json"
    override fun serializer(): KSerializer<List<AiFillCache>> = ListSerializer(AiFillCache.serializer())

    fun all(context: Context): List<AiFillCache> = read(context) ?: emptyList()

    fun find(context: Context, scopeKey: String): AiFillCache? =
        all(context).firstOrNull { it.scopeKey == scopeKey }

    fun save(context: Context, cache: AiFillCache) {
        val list = all(context).toMutableList()
        val idx = list.indexOfFirst { it.scopeKey == cache.scopeKey }
        val copy = cache.copy(updatedAt = System.currentTimeMillis())
        if (idx >= 0) list[idx] = copy else list.add(copy)
        write(context, list)
    }

    fun delete(context: Context, scopeKey: String) {
        write(context, all(context).filterNot { it.scopeKey == scopeKey })
    }
}
