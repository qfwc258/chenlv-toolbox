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
        // 2 条已有证据 × 4 + 提交人/日期 = 10；按 minRows=10 预留后共 2 + 10*4 = 42
        assertEquals(2 + 10 * 4, fields.size)
        assertEquals("提交人", fields[0].label)
        assertEquals("张三", fields[0].current)
        assertEquals("借条", fields.first { it.key == "ev_0_name" }.current)
        assertEquals("证明借款事实", fields.first { it.key == "ev_0_purpose" }.current)
        // 预留槽位：超出当前条目数的 key 存在且 current 为空，供 AI 输出多条证据
        assertEquals("", fields.first { it.key == "ev_9_name" }.current)
        assertTrue(fields.any { it.key == "ev_9_source" })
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
    fun `mergeDynamic accepts keys beyond current item count`() {
        // 模拟外部模型返回了 5 条证据，而当前表单只有 2 条
        val result = AiFillCore.AiFillResult(values = mapOf(
            "submitter" to "王五",
            "ev_0_name" to "借条一",
            "ev_3_name" to "微信记录",
            "ev_4_purpose" to "证明交付",
            "ev_9_source" to "原告留存",
            "bogus_key" to "应被丢弃"
        ))
        val outcome = CatalogAiFillMapping.mergeDynamic(form(), result, null, overwrite = true)
        assertEquals(setOf("submitter", "ev_0_name", "ev_3_name", "ev_4_purpose", "ev_9_source"),
            outcome.appliedKeys.toSet())
        assertTrue("bogus_key" in outcome.skippedKeys)

        val (newForm, applied) = CatalogAiFillMapping.withApplied(form(), outcome.values)
        assertEquals(10, newForm.items.size)   // 扩容到 ev_9
        assertEquals("微信记录", newForm.items[3].name)
        assertEquals("证明交付", newForm.items[4].purpose)
        assertEquals("原告留存", newForm.items[9].source)
        assertEquals(5, applied.size)
    }

    @Test
    fun `external model json flows through parse merge and expand`() {
        // 外部模型粘贴回的 JSON：走与 App 内完全相同的 parseResponse → mergeDynamic → withApplied
        val json = """{"caseName":"","values":{"submitter":"赵六","ev_0_name":"合同原件","ev_1_name":"转账凭证","ev_1_pages":"2-3"}}"""
        val parsed = AiFillCore.parseResponse(json)
        val keys = parsed.values.keys + parsed.repeatedRows.keys
        val outcome = CatalogAiFillMapping.mergeDynamic(form(), parsed, keys, overwrite = true)
        val (newForm, applied) = CatalogAiFillMapping.withApplied(form(), outcome.values)
        assertEquals("赵六", newForm.submitter)
        assertEquals("合同原件", newForm.items[0].name)
        assertEquals("转账凭证", newForm.items[1].name)
        assertEquals("2-3", newForm.items[1].pages)
        assertEquals(4, applied.size)
    }

    @Test
    fun `evidence beyond ten expands rows via full chain`() {
        // AI 按提示词扩展说明输出 16 条证据（ev_0 ~ ev_15），走完整外部模型链路
        val entries = (0..15).joinToString(",") { i -> "\"ev_${i}_name\":\"证据${i + 1}\"" }
        val json = "{\"values\":{$entries}}"
        val parsed = AiFillCore.parseResponse(json)
        val keys = parsed.values.keys + parsed.repeatedRows.keys
        val outcome = CatalogAiFillMapping.mergeDynamic(form(), parsed, keys, overwrite = true)
        val (newForm, _) = CatalogAiFillMapping.withApplied(form(), outcome.values)
        assertEquals(16, newForm.items.size)
        assertEquals("证据16", newForm.items[15].name)
        assertEquals(16, outcome.appliedKeys.size)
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
