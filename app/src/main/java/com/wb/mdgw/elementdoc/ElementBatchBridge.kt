package com.wb.mdgw.elementdoc

import android.content.Context
import com.wb.mdgw.FileUtils
import com.wb.mdgw.batch.BatchCase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 要素式文书批量桥接：ElementDraft ↔ 快照；单案用现有 [ElementEngine] + [SpcDocxBuilder] 生成。
 */
object ElementBatchBridge {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 快照含模板 id 与草稿；模板 id 由批次所属板块固定（进入批次时同一模板） */
    @Serializable
    data class Snapshot(
        val templateId: String = "",
        val draft: ElementDraft = ElementDraft()
    )

    fun snapshot(templateId: String, draft: ElementDraft): String =
        json.encodeToString(Snapshot.serializer(), Snapshot(templateId, draft))

    fun snapshotOf(snapshot: String): Snapshot = json.decodeFromString(snapshot)

    fun suggestName(snapshot: String): String =
        snapshotOf(snapshot).draft.caseName.ifBlank {
            snapshotOf(snapshot).draft.signerName
        }

    /** CSV/XLSX 多列：把列名当 rowValues 的 key（原表行 id），值填进去 */
    fun columnsToSnapshot(templateId: String): (Map<String, String>) -> String? = { columns ->
        val meta = columns["__meta"].orEmpty()
        val base = if (meta.isNotBlank())
            runCatching { json.decodeFromString<ElementDraft>(meta) }.getOrNull() ?: ElementDraft()
        else ElementDraft()
        val values = columns.filterKeys { it != "__meta" && it != "案件名" && it.lowercase() != "snapshot" }
        val merged = base.copy(
            templateId = templateId,
            rowValues = if (values.isEmpty()) base.rowValues else LinkedHashMap(values)
        )
        if (merged.rowValues.isEmpty() && merged.caseName.isBlank() && merged.signerName.isBlank()) null
        else json.encodeToString(Snapshot.serializer(), Snapshot(templateId, merged))
    }

    /**
     * 快照 → CSV 列（导出用）：rowValues 的 key 原样作列头，便于 Excel 编辑；
     * 另加 `__meta` 列保存完整草稿 JSON，保留 caseName / grid / 附件 / 追加行等
     * CSV 列无法表达的结构，确保导出→编辑→导入不丢数据。
     */
    fun columnsOfSnapshot(snapshot: String): Map<String, String> {
        val draft = snapshotOf(snapshot).draft
        val map = LinkedHashMap<String, String>()
        draft.rowValues.forEach { (k, v) -> map[k] = v }
        map["__meta"] = json.encodeToString(ElementDraft.serializer(), draft)
        return map
    }

    /** 生成单案：需按 templateId 取到模板对象 */
    fun generate(
        context: Context,
        case: BatchCase,
        subDir: String,
        templateOf: (String) -> SpcTemplate?
    ): String {
        val s = snapshotOf(case.snapshot)
        val template = templateOf(s.templateId)
            ?: throw IllegalStateException("模板不存在或已变更：${s.templateId}")
        val draft = s.draft.copy(templateId = s.templateId)
        val doc = ElementEngine.buildResolved(template, draft)
        val bytes = SpcDocxBuilder.build(doc)
        val safeName = case.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(40).ifBlank { "案件" }
        val fileName = "要素式文书_${safeName}_${dateStamp()}.docx"
        FileUtils.saveToDownloadsInDir(context, subDir, fileName, bytes, FileUtils.DOCX_MIME)
        return fileName
    }

    private fun dateStamp(): String =
        java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA).format(java.util.Date())
}
