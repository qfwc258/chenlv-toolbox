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
        val values = columns.filterKeys { it != "案件名" }
        if (values.isEmpty()) null
        else json.encodeToString(
            Snapshot.serializer(),
            Snapshot(templateId, ElementDraft(rowValues = values))
        )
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
