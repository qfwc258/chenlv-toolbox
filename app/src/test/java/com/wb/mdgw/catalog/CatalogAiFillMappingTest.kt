package com.wb.mdgw.catalog

import com.wb.mdgw.aifill.AiFillCore
import org.junit.Assert.*
import org.junit.Test

class CatalogAiFillMappingTest {

    private fun form() = EvidenceForm(
        submitter = "张三", date = "2026年1月1日",
        items = listOf(
            EvidenceItem("借条", "1-2", "证明借款事实", "原告持有"),
            EvidenceItem("转账记录", "3", "证明已付款", "银行")
        )
    )

    @Test
    fun `fields include submitter date and all evidence items`() {
        val fields = CatalogAiFillMapping.fields(form())
        assertEquals(10, fields.size)
        assertEquals("提交人", fields[0].label)
        assertEquals("张三", fields[0].current)
        assertEquals("借条", fields.first { it.key == "ev_0_name" }.current)
        assertEquals("证明借款事实", fields.first { it.key == "ev_0_purpose" }.current)
    }

    @Test
    fun `currentValue reads by key`() {
        val f = form()
        assertEquals("张三", CatalogAiFillMapping.currentValue(f, "submitter"))
        assertEquals("1-2", CatalogAiFillMapping.currentValue(f, "ev_0_pages"))
        assertEquals("银行", CatalogAiFillMapping.currentValue(f, "ev_1_source"))
        assertEquals("", CatalogAiFillMapping.currentValue(f, "ev_9_name"))
    }

    @Test
    fun `withApplied writes back and expands items`() {
        val (newForm, applied) = CatalogAiFillMapping.withApplied(form(), mapOf(
            "submitter" to "李四",
            "ev_0_name" to "新借条",
            "ev_2_name" to "新增证据",
            "ev_2_purpose" to "新增证明目的"
        ))
        assertEquals("李四", newForm.submitter)
        assertEquals("新借条", newForm.items[0].name)
        assertEquals("转账记录", newForm.items[1].name) // 未变的保留
        assertEquals(3, newForm.items.size)
        assertEquals("新增证据", newForm.items[2].name)
        assertEquals("新增证明目的", newForm.items[2].purpose)
        assertEquals(setOf("submitter", "ev_0_name", "ev_2_name", "ev_2_purpose"), applied)
    }

    @Test
    fun `mergeValues respects overwrite and selection for catalog`() {
        val fields = CatalogAiFillMapping.fields(form())
        val result = AiFillCore.AiFillResult(values = mapOf(
            "submitter" to "覆盖者", "ev_0_name" to "新名称", "ev_0_pages" to ""
        ))
        val noOverwrite = AiFillCore.mergeValues(fields, result, overwrite = false)
        assertTrue(noOverwrite.values.isEmpty()) // submitter 与 ev_0_name 均已填，默认不覆盖

        val overwritten = AiFillCore.mergeValues(fields, result, overwrite = true)
        assertEquals("新名称", overwritten.values["ev_0_name"])
        val selected = AiFillCore.mergeValues(fields, result, overwrite = true, selectedKeys = setOf("ev_0_pages"))
        assertTrue(selected.values.isEmpty()) // 空值跳过
    }
}
