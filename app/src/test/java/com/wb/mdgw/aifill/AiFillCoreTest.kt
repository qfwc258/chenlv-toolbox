package com.wb.mdgw.aifill

import org.junit.Assert.*
import org.junit.Test

class AiFillCoreTest {

    // ---------- 提示词 ----------

    @Test
    fun `system prompts carry anti hallucination rules and mode flavor`() {
        val instruct = AiFillCore.systemPrompt(AiFillCore.MODE_INSTRUCT)
        assertTrue("不得编造" in instruct)
        assertTrue("待核对" in instruct)
        assertFalse("原文明确写出" in instruct)

        val extract = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT)
        assertTrue("原文明确写出" in extract)
        assertTrue("如实照抄" in extract)
        // 案名（草稿顶部「案名 / 当事人」框）必须在拆解模式被要求识别
        assertTrue("caseName" in extract)
        assertTrue("案名自动识别" in extract)
        assertTrue("案由" in extract)

        val element = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT, AiFillCore.Flavor.ELEMENT)
        assertTrue("官方原表原文骨架" in element)
        assertTrue("勾选框" in element)
    }

    // ---------- 预览区手动修改覆盖 ----------

    @Test
    fun `applyEdits overrides only manually changed fields and case name`() {
        val base = AiFillCore.AiFillResult(
            caseName = "张三与李四民间借贷纠纷",
            values = mapOf("row_原告" to "原告：张三，男", "row_被告" to "被告：李四")
        )
        val edited = AiFillCore.applyEdits(
            base,
            editedValues = mapOf("row_被告" to "被告：李四，男，1980年生"),
            editedCaseName = "张三诉李四借款纠纷"
        )
        assertEquals("张三诉李四借款纠纷", edited.caseName)
        assertEquals("原告：张三，男", edited.values["row_原告"]) // 未改的沿用 AI
        assertEquals("被告：李四，男，1980年生", edited.values["row_被告"]) // 改过的用改后值
    }

    @Test
    fun `applyEdits keeps AI values when no manual edit`() {
        val base = AiFillCore.AiFillResult(
            caseName = "王某盗窃案",
            values = mapOf("row_1" to "甲", "row_2" to "乙")
        )
        val edited = AiFillCore.applyEdits(base, emptyMap(), "")
        assertEquals(base, edited)
    }

    @Test
    fun `case name virtual key constant is stable`() {
        assertEquals("__caseName", AiFillCore.CASE_NAME_KEY)
    }

    // ---------- JSON 容错 ----------

    @Test
    fun `extractJson strips code fences and leading trailing text`() {
        assertEquals("{\"values\":{\"a\":\"b\"}}",
            AiFillCore.extractJson("```json\n{\"values\":{\"a\":\"b\"}}\n```"))
        assertEquals("{\"values\":{}}",
            AiFillCore.extractJson("好的：{\"values\":{}} 以上"))
        assertNull(AiFillCore.extractJson("没有 JSON"))
    }

    @Test
    fun `parseResponse reads standard structure`() {
        val r = AiFillCore.parseResponse("""
            {"caseName":"张三案","signerName":"李四","signDate":"2026年1月1日",
             "values":{"weitr":"张三","ssqq":"还款"},"missingChecklist":["案号"],"summary":"已填2项"}
        """.trimIndent())
        assertEquals("张三案", r.caseName)
        assertEquals("李四", r.signerName)
        assertEquals("2026年1月1日", r.signDate)
        assertEquals(mapOf("weitr" to "张三", "ssqq" to "还款"), r.values)
        assertEquals(listOf("案号"), r.missingChecklist)
        assertEquals("已填2项", r.summary)
        assertTrue(r.hasValues)
    }

    @Test
    fun `parseResponse falls back to flat map`() {
        val r = AiFillCore.parseResponse("""{"weitr":"张三","anhao":"(2026)湘1号","summary":"概述"}""")
        assertEquals("张三", r.values["weitr"])
        assertEquals("(2026)湘1号", r.values["anhao"])
        assertFalse("summary" in r.values)
    }

    @Test
    fun `parseResponse handles broken json gracefully`() {
        val r = AiFillCore.parseResponse("这不是 JSON")
        assertTrue(r.values.isEmpty())
        assertFalse(r.hasValues)
    }

    // ---------- 上下文 ----------

    @Test
    fun `buildContextJson includes hint and escapes special chars`() {
        val fields = listOf(
            AiFillCore.FillField("row_1", "诉讼请求", "旧值", "原告：□要求还款 □解除合同"),
            AiFillCore.FillField("weitr", "委托人", "", "a\"b\\c\nd")
        )
        val json = AiFillCore.buildContextJson(fields)
        assertTrue(json.contains("\"hint\":\"原告：□要求还款 □解除合同\""))
        assertTrue(json.contains("a\\\"b\\\\c\\nd"))
    }

    @Test
    fun `buildUserMessage extracts document only in extract mode`() {
        val fields = listOf(AiFillCore.FillField("a", "甲"))
        val extract = AiFillCore.buildUserMessage(fields, "拆解", AiFillCore.MODE_EXTRACT, "民事起诉状原文")
        assertTrue("法律文书原文" in extract)
        assertTrue("民事起诉状原文" in extract)

        val instruct = AiFillCore.buildUserMessage(fields, "补全", AiFillCore.MODE_INSTRUCT, "民事起诉状原文")
        assertFalse("法律文书原文" in instruct)
        assertFalse("民事起诉状原文" in instruct)
    }

    @Test
    fun `buildUserMessage truncates long document`() {
        val long = "诉".repeat(AiFillCore.MAX_DOCUMENT_CHARS + 500)
        val msg = AiFillCore.buildUserMessage(emptyList(), "拆解", AiFillCore.MODE_EXTRACT, long)
        assertTrue("原文过长" in msg)
        assertFalse(msg.contains("诉".repeat(AiFillCore.MAX_DOCUMENT_CHARS + 1)))
    }

    // ---------- 合并 ----------

    @Test
    fun `mergeValues skips unknown blank and existing`() {
        val fields = listOf(
            AiFillCore.FillField("a", "甲", ""),
            AiFillCore.FillField("b", "乙", "已有"),
            AiFillCore.FillField("c", "丙", "")
        )
        val result = AiFillCore.AiFillResult(values = mapOf(
            "a" to " 新值 ", "b" to "覆盖值", "c" to "", "unknown" to "无用"
        ))
        val out = AiFillCore.mergeValues(fields, result, overwrite = false)
        assertEquals(mapOf("a" to "新值"), out.values)
        assertEquals(listOf("a"), out.appliedKeys)
        assertEquals(3, out.skippedKeys.size)
    }

    @Test
    fun `mergeValues overwrite and selection filter`() {
        val fields = listOf(
            AiFillCore.FillField("a", "甲", "旧"),
            AiFillCore.FillField("b", "乙", "")
        )
        val result = AiFillCore.AiFillResult(values = mapOf("a" to "新甲", "b" to "新乙"))
        val overwritten = AiFillCore.mergeValues(fields, result, overwrite = true)
        assertEquals(setOf("a", "b"), overwritten.values.keys)

        val selected = AiFillCore.mergeValues(fields, result, overwrite = true, selectedKeys = setOf("b"))
        assertEquals(mapOf("b" to "新乙"), selected.values)
    }
}
