package com.wb.mdgw.law

import android.content.Context
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

/**
 * 全国法规离线库加载与索引。
 *
 * assets/law/national-laws.json.gzip 由 china-law-mcp 的 laws.db 导出，
 * 运行时解压并构建「法名 → 法律」「法律+条号 → 条文」索引，
 * 供精确核验与全文检索使用。纯 JVM 逻辑在 [NationalLawEngine]。
 *
 * 注意：扩展名必须是 .gzip 而非 .gz —— AGP 打包时会自动把 assets 内的 .gz 解压
 * 成同名 .json（11MB 未压缩），导致 APK 体积膨胀 8MB+。改成 .gzip 后 AGP 不再
 * 自动解压，运行时由 [readRaw] 用 GZIPInputStream 解压，体积与加载逻辑都正确。
 */
object NationalLawStore {

    private const val ASSET_GZ = "law/national-laws.json.gzip"
    // 兼容旧包：AGP 自动解压 .gz 后的未压缩文件名
    private const val ASSET_JSON = "law/national-laws.json"
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Volatile
    private var cached: NationalLawCorpus? = null
    @Volatile
    private var cachedEntries: List<NationalEntry>? = null

    /** 读取 assets（测试环境资产缺失时返回 null，不抛异常） */
    fun readRaw(context: Context): String? {
        // 优先读 .gzip（正确打包态：AGP 不再自动解压）
        try {
            context.assets.open(ASSET_GZ).use { input ->
                GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use { return it.readText() }
            }
        } catch (e: Exception) { /* 继续尝试旧包未压缩文件名 */ }
        // 兼容旧包：AGP 曾把 .gz 自动解压成的 .json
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
