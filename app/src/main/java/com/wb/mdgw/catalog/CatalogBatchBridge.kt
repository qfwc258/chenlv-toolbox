package com.wb.mdgw.catalog

import android.content.Context
import com.wb.mdgw.FileUtils
import com.wb.mdgw.batch.BatchCase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 证据目录批量桥接：把 [EvidenceForm] 与批次快照互转，并提供单案生成。
 * 纯逻辑，便于单测；Compose 层只负责把当前表单交给 snapshotOf。
 */
object CatalogBatchBridge {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 与 EvidenceDraft 同构的快照 DTO（独立于草稿存储，避免耦合） */
    @Serializable
    data class Snapshot(
        val title: String = "证 据 目 录",
        val submitter: String = "",
        val date: String = "",
        val minRows: String = "10",
        val items: List<CatalogDraftBridgeItem> = emptyList()
    )

    @Serializable
    data class CatalogDraftBridgeItem(
        val name: String = "",
        val pages: String = "",
        val purpose: String = "",
        val source: String = ""
    )

    fun snapshot(form: EvidenceForm, minRowsText: String): String = json.encodeToString(
        Snapshot.serializer(),
        Snapshot(
            title = form.title, submitter = form.submitter, date = form.date,
            minRows = minRowsText,
            items = form.items.map {
                CatalogDraftBridgeItem(it.name, it.pages, it.purpose, it.source)
            }
        )
    )

    fun formOf(snapshot: String): EvidenceForm {
        val s = json.decodeFromString<Snapshot>(snapshot)
        return EvidenceForm(
            title = s.title.ifBlank { "证 据 目 录" },
            submitter = s.submitter,
            date = s.date,
            minRows = s.minRows.toIntOrNull()?.coerceIn(0, 999) ?: 10,
            items = s.items.map { EvidenceItem(it.name, it.pages, it.purpose, it.source) }
        )
    }

    fun suggestName(snapshot: String): String = runCatching {
        val s = json.decodeFromString<Snapshot>(snapshot)
        s.submitter.ifBlank { s.items.firstOrNull()?.name.orEmpty() }
    }.getOrDefault("")

    /** CSV/XLSX 多列映射：案件名 + 标题/提交人/日期/最少行数 + 名称N/页数N/证明目的N/来源N */
    fun columnsToSnapshot(columns: Map<String, String>): String? {
        val items = mutableListOf<CatalogDraftBridgeItem>()
        var i = 1
        while (true) {
            val name = columns["名称$i"].orEmpty()
            if (name.isBlank() && columns["页数$i"].isNullOrBlank() && columns["证明目的$i"].isNullOrBlank()) break
            items += CatalogDraftBridgeItem(
                name = name,
                pages = columns["页数$i"].orEmpty(),
                purpose = columns["证明目的$i"].orEmpty(),
                source = columns["来源$i"].orEmpty()
            )
            i++
        }
        val title = columns["标题"].orEmpty()
        val submitter = columns["提交人"].orEmpty()
        val date = columns["日期"].orEmpty()
        val minRows = columns["最少行数"].orEmpty()
        if (items.isEmpty() && title.isBlank() && submitter.isBlank() && date.isBlank() && minRows.isBlank()) return null
        return json.encodeToString(
            Snapshot.serializer(),
            Snapshot(
                title = title.ifBlank { "证 据 目 录" },
                submitter = submitter, date = date,
                minRows = minRows.ifBlank { "10" },
                items = items
            )
        )
    }

    /** 快照 → CSV 列（导出用）：标题/提交人/日期/最少行数 + 名称N… */
    fun columnsOfSnapshot(snapshot: String): Map<String, String> {
        val s = json.decodeFromString<Snapshot>(snapshot)
        val map = LinkedHashMap<String, String>()
        map["标题"] = s.title
        map["提交人"] = s.submitter
        map["日期"] = s.date
        map["最少行数"] = s.minRows
        s.items.forEachIndexed { i, item ->
            val n = i + 1
            map["名称$n"] = item.name
            map["页数$n"] = item.pages
            map["证明目的$n"] = item.purpose
            map["来源$n"] = item.source
        }
        return map
    }

    /** 生成单案：返回产物文件名 */
    fun generate(context: Context, case: BatchCase, subDir: String): String {
        val form = formOf(case.snapshot)
        val safeName = case.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(40).ifBlank { "案件" }
        val fileName = "证据目录_${safeName}_${dateStamp()}.docx"
        val bytes = CatalogDocxBuilder.evidence(form)
        FileUtils.saveToDownloadsInDir(context, subDir, fileName, bytes, FileUtils.DOCX_MIME)
        return fileName
    }

    private fun dateStamp(): String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA).format(java.util.Date())
}
