package com.wb.mdgw.docgen

import android.content.Context
import com.wb.mdgw.batch.BatchCase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 生成文书批量桥接：字段表 ↔ 快照 JSON；单案调用现有 [DocGenEngine.generate]。
 */
object DocGenBatchBridge {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Snapshot(
        /** 案件类型 code（生成时筛选模板用） */
        val selectedType: String = "",
        val fields: Map<String, String> = emptyMap()
    )

    fun snapshot(selectedType: String, fields: Map<String, String>): String =
        json.encodeToString(Snapshot.serializer(), Snapshot(selectedType, fields))

    fun snapshotOf(snapshot: String): Snapshot = json.decodeFromString(snapshot)

    fun suggestName(snapshot: String): String = runCatching {
        val s = snapshotOf(snapshot)
        s.fields["weitr"].orEmpty().ifBlank { s.fields["caseName"].orEmpty() }
    }.getOrDefault("")

    /** CSV/XLSX 多列：首列案件名，其余列名即字段 key（另可选「类型」列） */
    fun columnsToSnapshot(columns: Map<String, String>): String? {
        val type = columns["类型"].orEmpty().ifBlank { columns["selectedType"].orEmpty() }
        val fields = columns.filterKeys { it != "类型" && it != "selectedType" && it != "案件名" }
        if (fields.isEmpty()) return null
        return json.encodeToString(Snapshot.serializer(), Snapshot(type, fields))
    }

    /** 快照 → CSV 列（导出用）：「类型」+ 各字段 key（原样输出，便于 Excel 编辑后回导） */
    fun columnsOfSnapshot(snapshot: String): Map<String, String> {
        val s = snapshotOf(snapshot)
        val map = LinkedHashMap<String, String>()
        map["类型"] = s.selectedType
        // 字段 key 原样作列头（用户要求）：保留全部字段，包括空值以维持列并集
        s.fields.forEach { (k, v) -> map[k] = v }
        return map
    }

    /** 生成单案：返回成功产物数量描述（引擎内部已保存到案件子目录） */
    fun generate(context: Context, case: BatchCase, subDir: String, allTemplates: () -> List<DocTemplateFile>): String {
        val s = snapshotOf(case.snapshot)
        val fieldDoc = FieldDoc(
            lines = s.fields.map { (k, v) -> RuleLine.field(k, v) }
        )
        val templates = allTemplates()
        if (templates.isEmpty()) throw IllegalStateException("模板目录为空")
        val out = DocGenEngine.generate(context, setOf(s.selectedType), fieldDoc, templates, dirPrefix = subDir)
        val ok = out.results.count { it.success }
        if (ok == 0) throw IllegalStateException("无符合类型「${s.selectedType}」的模板或生成失败")
        return "$ok 份文书"
    }
}
