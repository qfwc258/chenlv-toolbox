package com.wb.mdgw.batch

import com.wb.mdgw.catalog.CatalogBatchBridge
import com.wb.mdgw.catalog.EvidenceForm
import com.wb.mdgw.catalog.EvidenceItem
import com.wb.mdgw.docgen.DocGenBatchBridge
import com.wb.mdgw.docgen.RuleLine
import com.wb.mdgw.docgen.FieldDoc
import com.wb.mdgw.elementdoc.ElementBatchBridge
import com.wb.mdgw.elementdoc.ElementDraft
import org.junit.Assert.*
import org.junit.Test

class BatchBridgesTest {

    @Test
    fun evidence_snapshotRoundTrips() {
        val form = EvidenceForm(
            title = "证 据 目 录", submitter = "张三", date = "2026 年 1 月 1 日",
            minRows = 12,
            items = listOf(EvidenceItem("合同", "1-3", "证明关系", "原告"))
        )
        val snap = CatalogBatchBridge.snapshot(form, "12")
        val restored = CatalogBatchBridge.formOf(snap)
        assertEquals("张三", restored.submitter)
        assertEquals(12, restored.minRows)
        assertEquals(1, restored.items.size)
        assertEquals("合同", restored.items[0].name)
        assertEquals("张三", CatalogBatchBridge.suggestName(snap))
    }

    @Test
    fun evidence_columnsMapper() {
        val snap = CatalogBatchBridge.columnsToSnapshot(
            mapOf("名称1" to "借条", "页数1" to "4", "证明目的1" to "借款", "来源1" to "原告")
        )
        assertNotNull(snap)
        val form = CatalogBatchBridge.formOf(snap!!)
        assertEquals("借条", form.items[0].name)
        assertEquals("4", form.items[0].pages)
        assertNull(CatalogBatchBridge.columnsToSnapshot(emptyMap()))
    }

    @Test
    fun docgen_snapshotRoundTrips() {
        val fields = mapOf("weitr" to "张三", "jied" to "一审", "caseName" to "合同纠纷")
        val snap = DocGenBatchBridge.snapshot("2", fields)
        val s = DocGenBatchBridge.snapshotOf(snap)
        assertEquals("2", s.selectedType)
        assertEquals("张三", s.fields["weitr"])
        assertEquals("张三", DocGenBatchBridge.suggestName(snap))
    }

    @Test
    fun docgen_columnsMapper() {
        val snap = DocGenBatchBridge.columnsToSnapshot(
            mapOf("类型" to "3", "weitr" to "李四", "jied" to "二审")
        )
        assertNotNull(snap)
        val s = DocGenBatchBridge.snapshotOf(snap!!)
        assertEquals("3", s.selectedType)
        assertEquals("李四", s.fields["weitr"])
        assertFalse(s.fields.containsKey("案件名"))
    }

    @Test
    fun element_snapshotRoundTrips() {
        val draft = ElementDraft(caseName = "王五案", signerName = "王五", rowValues = mapOf("r1" to "值"))
        val snap = ElementBatchBridge.snapshot("tpl-1", draft)
        val s = ElementBatchBridge.snapshotOf(snap)
        assertEquals("tpl-1", s.templateId)
        assertEquals("王五案", s.draft.caseName)
        assertEquals("值", s.draft.rowValues["r1"])
        assertEquals("王五案", ElementBatchBridge.suggestName(snap))
    }

    @Test
    fun element_columnsMapper() {
        val mapper = ElementBatchBridge.columnsToSnapshot("tpl-2")
        val snap = mapper(mapOf("案件名" to "赵六", "rowA" to "甲", "rowB" to "乙"))
        assertNotNull(snap)
        val s = ElementBatchBridge.snapshotOf(snap!!)
        assertEquals("tpl-2", s.templateId)
        assertEquals(2, s.draft.rowValues.size)
        assertEquals("甲", s.draft.rowValues["rowA"])
        assertNull(mapper(emptyMap()))
    }
}
