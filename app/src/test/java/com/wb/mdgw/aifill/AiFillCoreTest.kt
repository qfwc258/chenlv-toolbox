package com.wb.mdgw.aifill

import org.junit.Assert.*
import org.junit.Test

class AiFillCoreTest {

    // ---------- 提示词 ----------

    @Test
    fun `system prompts carry anti hallucination rules and mode flavor`() {
        val instruct = AiFillCore.systemPrompt(AiFillCore.MODE_INSTRUCT)
        assertTrue("不得编造" in instruct)
        assertTrue("留空" in instruct)
        assertFalse("待核对" in instruct)
        assertFalse("原文明确写出" in instruct)

        val extract = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT)
        assertTrue("原文明确写出" in extract)
        assertTrue("如实照抄" in extract)
        assertFalse("待核对" in extract)
        // 案名（草稿顶部「案名 / 当事人」框）必须在拆解模式被要求识别
        assertTrue("caseName" in extract)
        assertTrue("案名自动识别" in extract)
        assertTrue("案由" in extract)

        val element = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT, AiFillCore.Flavor.ELEMENT)
        assertTrue("官方原表原文骨架" in element)
        assertTrue("勾选框" in element)

        // 法援口径：代理人电话专指受援人法定代理人，不能填成律师电话；两种模式与外部提示词都要带
        for (prompt in listOf(instruct, extract)) {
            assertTrue("dlrdh" in prompt)
            assertTrue("受援人本人的法定代理人" in prompt)
            assertTrue("不是法律援助律师" in prompt || "不是法律援助" in prompt)
        }
        val external = AiFillCore.buildExternalPrompt(emptyList(), "", "", AiFillCore.Flavor.GENERIC, false)
        assertTrue("dlrdh" in external)
        assertTrue("受援人本人的法定代理人" in external)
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
        assertTrue("原文较长" in msg)
        assertFalse(msg.contains("诉".repeat(AiFillCore.MAX_DOCUMENT_SEND_CHARS + 1)))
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

    // ---------- 流式容错解析 ----------

    @Test
    fun `parsePartialValues extracts complete pairs from unfinished json`() {
        val stream = """{"values":{"row_原告":"张三","row_被告":"李四有限公司","row_案由":"民间"""
        val out = AiFillCore.parsePartialValues(stream)
        assertEquals("张三", out["row_原告"])
        assertEquals("李四有限公司", out["row_被告"])
        assertFalse(out.containsKey("row_案由")) // 未闭合的不收
    }

    @Test
    fun `parsePartialValues handles escapes and skips meta keys`() {
        val stream = """{"caseName":"张三与李四纠纷","values":{"a":"第一行\n第二行","b":"他说\"你好\"""""
        val out = AiFillCore.parsePartialValues(stream)
        assertEquals("第一行\n第二行", out["a"])
        assertEquals("他说\"你好\"", out["b"])
        assertFalse(out.containsKey("caseName"))
    }

    @Test
    fun `parsePartialValues empty on blank`() {
        assertTrue(AiFillCore.parsePartialValues("").isEmpty())
    }

    // ---------- 输入瘦身 ----------

    @Test
    fun `smartTruncateDocument keeps short doc untouched`() {
        val doc = "原告：张三\n诉讼请求：还款"
        val (text, truncated) = AiFillCore.smartTruncateDocument(doc)
        assertEquals(doc, text)
        assertFalse(truncated)
    }

    @Test
    fun `smartTruncateDocument keeps key paragraphs and reports truncation`() {
        val body = (1..800).joinToString("\n") { "普通段落填充内容第 $it 行" }
        val doc = "原告：张三\n被告：李四\n诉讼请求：请求判令还款\n" + body +
            "\n事实与理由：2023年签订合同\n此致\n某某人民法院"
        val (text, truncated) = AiFillCore.smartTruncateDocument(doc)
        assertTrue(truncated)
        assertTrue(text.length <= AiFillCore.MAX_DOCUMENT_SEND_CHARS)
        assertTrue(text.contains("原告：张三"))
        assertTrue(text.contains("诉讼请求"))
    }

    @Test
    fun `buildContextJson caps hint length`() {
        val fields = listOf(AiFillCore.FillField("k", "标签", "", hint = "骨".repeat(1000)))
        val json = AiFillCore.buildContextJson(fields)
        assertFalse(json.contains("骨".repeat(AiFillCore.MAX_HINT_CHARS + 1)))
    }

    // ---------- 外部模型模式 ----------

    @Test
    fun `buildExternalPrompt contains system rules fields document and json requirement`() {
        val fields = listOf(AiFillCore.FillField("row_原告", "原告姓名", ""))
        val prompt = AiFillCore.buildExternalPrompt(
            fields, "民事起诉状\n原告：张三", "从原文拆解并填入所有字段"
        )
        assertTrue("系统指令" in prompt)
        assertTrue("字段清单" in prompt)
        assertTrue("row_原告" in prompt)
        assertTrue("原告：张三" in prompt)
        assertTrue("只输出" in prompt)
        assertTrue("不得翻译" in prompt)
        assertTrue("递增序号扩展" in prompt)   // 动态列表字段允许 AI 输出超出清单的 ev_N key
    }

    @Test
    fun `buildExternalPrompt without document omits case text and current values but keeps field skeleton`() {
        // current 里带着已识别的案件信息——「仅复制提示词」绝不能把它带出去
        val fields = listOf(AiFillCore.FillField("row_原告", "原告姓名", "张三"))
        val prompt = AiFillCore.buildExternalPrompt(
            fields, "民事起诉状\n原告：张三", "从原文拆解并填入所有字段",
            includeDocument = false
        )
        assertTrue("系统指令" in prompt)
        assertTrue("字段清单" in prompt)
        assertTrue("row_原告" in prompt)
        assertFalse("原告：张三" in prompt)
        assertFalse("\"current\"" in prompt)
        assertFalse("\"current\":\"张三\"" in prompt)
        assertTrue("单独粘贴法律文书原文" in prompt)
        assertTrue("只依据用户单独提供" in prompt)
        assertTrue("不得翻译" in prompt)
    }

    @Test
    fun `buildExternalPrompt with document keeps current values`() {
        val fields = listOf(AiFillCore.FillField("row_原告", "原告姓名", "张三"))
        val prompt = AiFillCore.buildExternalPrompt(
            fields, "民事起诉状\n原告：张三", "从原文拆解并填入所有字段",
            includeDocument = true
        )
        assertTrue("原告：张三" in prompt)
        assertTrue("\"current\"" in prompt)
        assertTrue("\"张三\"" in prompt)
    }

    @Test
    fun `external model json with markdown fence still parses`() {
        val fenced = "```json\n{\"values\":{\"row_原告\":\"张三\"},\"summary\":\"ok\"}\n```"
        val parsed = AiFillCore.parseResponse(fenced)
        assertEquals("张三", parsed.values["row_原告"])
    }

    // ---------- 智能勾选：只勾有内容的字段 ----------

    @Test
    fun `nonBlankKeys excludes empty values and empty repeated rows`() {
        val r = AiFillCore.AiFillResult(
            values = mapOf(
                "row_原告" to "张三",
                "row_被告" to "   ",
                "row_案号" to ""
            ),
            repeatedRows = mapOf(
                "row_被执行人法人" to listOf("甲公司", ""),
                "row_证人" to listOf("", "  ")
            )
        )
        assertEquals(setOf("row_原告", "row_被执行人法人"), r.nonBlankKeys)
        assertTrue(r.hasValues)
    }

    @Test
    fun `nonBlankKeys empty when all values blank`() {
        val r = AiFillCore.AiFillResult(values = mapOf("a" to "", "b" to "  "))
        assertTrue(r.nonBlankKeys.isEmpty())
        assertFalse(r.hasValues)
    }

    // ---------- 拆解模式提示词：以原文为准 ----------

    @Test
    fun `extract prompt tells AI to overwrite filled fields with document text`() {
        val extract = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT)
        assertTrue("以原文为准" in extract)
        assertTrue("即使 current 非空" in extract)

        val instruct = AiFillCore.systemPrompt(AiFillCore.MODE_INSTRUCT)
        assertTrue("保持原样" in instruct)
        assertFalse("以原文为准" in instruct)
    }
}
