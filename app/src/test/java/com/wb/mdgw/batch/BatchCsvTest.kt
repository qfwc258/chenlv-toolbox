package com.wb.mdgw.batch

import com.wb.mdgw.catalog.CatalogBatchBridge
import com.wb.mdgw.catalog.EvidenceForm
import com.wb.mdgw.catalog.EvidenceItem
import com.wb.mdgw.docgen.DocGenBatchBridge
import com.wb.mdgw.elementdoc.ElementBatchBridge
import com.wb.mdgw.elementdoc.ElementDraft
import org.junit.Assert.*
import org.junit.Test

/** CSV 导出：BOM、转义、列并集、三板块往返一致性 */
class BatchCsvTest {

    @Test
    fun csv_hasUtf8BomAndCrLf() {
        val csv = BatchImport.exportCsv(
            Batch(Batch.KIND_DOCGEN, listOf(
                BatchCase("1", "张三", DocGenBatchBridge.snapshot("2", mapOf("weitr" to "张三")))
            ))
        ) { DocGenBatchBridge.columnsOfSnapshot(it) }
        assertTrue(csv.startsWith('\uFEFF'))
        assertTrue(csv.contains("\r\n"))
    }

    @Test
    fun csv_escapesCommaQuoteAndNewline() {
        val csv = BatchImport.exportCsv(
            Batch(Batch.KIND_DOCGEN, listOf(
                BatchCase("1", "案,一", DocGenBatchBridge.snapshot("2", mapOf("note" to "他说\"你好\"\n第二行")))
            ))
        ) { DocGenBatchBridge.columnsOfSnapshot(it) }
        assertTrue(csv.contains("\"案,一\""))
        assertTrue(csv.contains("\"他说\"\"你好\"\"\n第二行\""))
        // 转义后往返仍能解析回原值
        val parsed = BatchImport.parse(
            csv.toByteArray(), "cases.csv", Batch.KIND_DOCGEN,
            snapshotOf = { DocGenBatchBridge.columnsToSnapshot(it) }
        )
        assertNull(parsed.error)
        assertEquals("案,一", parsed.rows[0].name)
        assertEquals("他说\"你好\"\n第二行", DocGenBatchBridge.snapshotOf(parsed.rows[0].snapshot).fields["note"])
    }

    @Test
    fun csv_columnUnionKeepsAllKeysAndMissingBlank() {
        val csv = BatchImport.exportCsv(
            Batch(Batch.KIND_DOCGEN, listOf(
                BatchCase("1", "张三", DocGenBatchBridge.snapshot("2", mapOf("weitr" to "张三", "jied" to "一审"))),
                BatchCase("2", "李四", DocGenBatchBridge.snapshot("2", mapOf("weitr" to "李四")))
            ))
        ) { DocGenBatchBridge.columnsOfSnapshot(it) }
        val header = csv.trimStart('\uFEFF').substringBefore("\r\n")
        assertEquals("案件名,类型,weitr,jied", header)
        val lines = csv.trimStart('\uFEFF').split("\r\n").filter { it.isNotBlank() }
        // 第二案缺 jied 列 → 留空
        assertTrue(lines[2].endsWith(","))
    }

    @Test
    fun docgen_roundTripsThroughCsv() {
        val fields = mapOf("weitr" to "张三", "jied" to "一审", "caseName" to "合同纠纷")
        val batch = Batch(Batch.KIND_DOCGEN, listOf(
            BatchCase("1", "张三案", DocGenBatchBridge.snapshot("2", fields))
        ))
        val csv = BatchImport.exportCsv(batch) { DocGenBatchBridge.columnsOfSnapshot(it) }
        val parsed = BatchImport.parse(
            csv.toByteArray(), "cases.csv", Batch.KIND_DOCGEN,
            snapshotOf = { DocGenBatchBridge.columnsToSnapshot(it) }
        )
        assertNull(parsed.error)
        assertEquals(1, parsed.rows.size)
        assertEquals("张三案", parsed.rows[0].name)
        val s = DocGenBatchBridge.snapshotOf(parsed.rows[0].snapshot)
        assertEquals("2", s.selectedType)
        assertEquals("张三", s.fields["weitr"])
        assertEquals("一审", s.fields["jied"])
    }

    @Test
    fun evidence_roundTripsThroughCsv() {
        val form = EvidenceForm(
            title = "证 据 目 录", submitter = "张三", date = "2026 年 1 月 1 日", minRows = 12,
            items = listOf(EvidenceItem("合同", "1-3", "证明关系", "原告"))
        )
        val batch = Batch(Batch.KIND_EVIDENCE, listOf(
            BatchCase("1", "张三案", CatalogBatchBridge.snapshot(form, "12"))
        ))
        val csv = BatchImport.exportCsv(batch) { CatalogBatchBridge.columnsOfSnapshot(it) }
        val parsed = BatchImport.parse(
            csv.toByteArray(), "cases.csv", Batch.KIND_EVIDENCE,
            snapshotOf = { CatalogBatchBridge.columnsToSnapshot(it) }
        )
        assertNull(parsed.error)
        val restored = CatalogBatchBridge.formOf(parsed.rows[0].snapshot)
        assertEquals("张三", restored.submitter)
        assertEquals("2026 年 1 月 1 日", restored.date)
        assertEquals(12, restored.minRows)
        assertEquals("合同", restored.items[0].name)
        assertEquals("1-3", restored.items[0].pages)
    }

    @Test
    fun element_roundTripsThroughCsv_keepsMeta() {
        val draft = ElementDraft(
            caseName = "王五案", signerName = "王五", signDate = "2026-01-01",
            rowValues = mapOf("rowA" to "甲", "rowB" to "乙"),
            gridValues = mapOf("g1" to listOf("x", "y")),
            excludedRowIds = setOf("hidden1")
        )
        val batch = Batch(Batch.KIND_ELEMENT, listOf(
            BatchCase("1", "王五案", ElementBatchBridge.snapshot("tpl-1", draft))
        ))
        val csv = BatchImport.exportCsv(batch) { ElementBatchBridge.columnsOfSnapshot(it) }
        val parsed = BatchImport.parse(
            csv.toByteArray(), "cases.csv", Batch.KIND_ELEMENT,
            snapshotOf = { ElementBatchBridge.columnsToSnapshot("tpl-1")(it) }
        )
        assertNull(parsed.error)
        val s = ElementBatchBridge.snapshotOf(parsed.rows[0].snapshot)
        assertEquals("tpl-1", s.templateId)
        assertEquals("王五案", s.draft.caseName)
        assertEquals("甲", s.draft.rowValues["rowA"])
        assertEquals("乙", s.draft.rowValues["rowB"])
        // __meta 保留 CSV 列无法表达的结构
        assertEquals(listOf("x", "y"), s.draft.gridValues["g1"])
        assertEquals(setOf("hidden1"), s.draft.excludedRowIds)
    }

    @Test
    fun csv_exportedCanBeImportedWithCustomEditedCell() {
        // 模拟 Excel 编辑：改 CSV 中某字段值后回导
        val batch = Batch(Batch.KIND_DOCGEN, listOf(
            BatchCase("1", "张三", DocGenBatchBridge.snapshot("2", mapOf("weitr" to "张三")))
        ))
        val csv = BatchImport.exportCsv(batch) { DocGenBatchBridge.columnsOfSnapshot(it) }
        val edited = csv.replace(",张三\r\n", ",张三丰\r\n")
        val parsed = BatchImport.parse(
            edited.toByteArray(), "cases.csv", Batch.KIND_DOCGEN,
            snapshotOf = { DocGenBatchBridge.columnsToSnapshot(it) }
        )
        assertNull(parsed.error)
        val fields = DocGenBatchBridge.snapshotOf(parsed.rows[0].snapshot).fields
        assertTrue(fields.values.contains("张三丰"))
    }
}
