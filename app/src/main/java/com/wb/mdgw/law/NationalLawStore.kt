package com.wb.mdgw.law

import android.content.Context
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

/**
 * 全国法规离线库加载与索引。
 *
 * assets/law/national-laws.json.gz 由 china-law-mcp 的 laws.db 导出，
 * 运行时解压并构建「法名 → 法律」「法律+条号 → 条文」索引，
 * 供精确核验与全文检索使用。纯 JVM 逻辑在 [NationalLawEngine]。
 */
object NationalLawStore {

    private const val ASSET_GZ = "law/national-laws.json.gz"
    // AGP 打包时会自动解压 assets 内的 .gz（变为 .json），故同时兼容未压缩文件名
    private const val ASSET_JSON = "law/national-laws.json"
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Volatile
    private var cached: NationalLawCorpus? = null
    @Volatile
    private var cachedEntries: List<NationalEntry>? = null

    /** 读取 assets（测试环境资产缺失时返回 null，不抛异常） */
    fun readRaw(context: Context): String? {
        // 优先读 .gz（源码态 / 加 noCompress 后的包）
        try {
            context.assets.open(ASSET_GZ).use { input ->
                GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use { return it.readText() }
            }
        } catch (e: Exception) { /* 继续尝试未压缩文件名 */ }
        // 兼容 AGP 自动解压后的 .json
        try {
            context.assets.open(ASSET_JSON).bufferedReader(Charsets.UTF_8).use { return it.readText() }
        } catch (e: Exception) { /* 两种文件名都不存在 */ }
        return null
    }

    fun load(context: Context): NationalLawCorpus? {
        cached?.let { return it }
        val raw = readRaw(context) ?: return null
        val builtin = runCatching { json.decodeFromString<NationalLawCorpus>(raw) }.getOrNull()
        // 内置只读快照 + 用户自建库合并；用户的隐藏/同名覆盖在这里统一生效
        val corpus = UserLawMerge.mergedCorpus(builtin, UserLawStore.load(context))
        cached = corpus
        return corpus
    }

    fun entries(context: Context): List<NationalEntry> {
        cachedEntries?.let { return it }
        val corpus = load(context) ?: return emptyList()
        val list = NationalLawEngine.buildEntries(corpus)
        cachedEntries = list
        return list
    }

    fun dataAsOf(context: Context): String = load(context)?.dataAsOf?.ifBlank { "2026-11-29" } ?: "2026-11-29"

    /** 供测试注入/重置缓存 */
    fun primeForTest(corpus: NationalLawCorpus) {
        cached = corpus
        cachedEntries = NationalLawEngine.buildEntries(corpus)
    }

    fun clearCache() {
        cached = null
        cachedEntries = null
    }

    /** JSON 解析（供测试与引擎共用） */
    fun parse(raw: String): NationalLawCorpus? =
        runCatching { json.decodeFromString<NationalLawCorpus>(raw) }
            .onFailure { System.err.println("[NationalLawStore] 解析失败: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrNull()
}
