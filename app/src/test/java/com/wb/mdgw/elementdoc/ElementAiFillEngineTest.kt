package com.wb.mdgw.elementdoc

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 要素式文书「AI 按字段回填」引擎单测（纯 JVM）。
 */
class ElementAiFillEngineTest {

    private val json = Json { ignoreUnknownKeys = true }
    private fun corpus(): SpcCorpus {
        val f = listOf(
            File("app/src/main/assets/elementdoc/spc-2025-templates.json"),
            File("src/main/assets/elementdoc/spc-2025-templates.json")
        ).firstOrNull { it.isFile } ?: throw IllegalStateException("找不到要素式模板 JSON")
        return json.decodeFromString(f.readText(Charsets.UTF_8))
    }
    private fun template(): SpcTemplate = corpus().templates.first()

    // ---------- 字段收集 ----------

    @Test
    fun collectFields_containsRowGridAttachmentKeys() {
        val t = template()
        val fields = ElementAiFillEngine.collectFields(t)
        assertTrue("应收集到原表行字段", fields.any { it.key.startsWith(ElementAiFillEngine.ROW_PREFIX) })
        // 每份模板至少有一个可填行
        assertTrue(fields.isNotEmpty())
        // key 唯一
        assertEquals(fields.size, fields.map { it.key }.toSet().size)
    }

    @Test
    fun collectFields_excludesNoticeAndSection() {
        val t = template()
        val noticeIds = t.rows.filter { it.kind == "notice" || it.kind == "section" }.map { "${ElementAiFillEngine.ROW_PREFIX}${it.id}" }
        val keys = ElementAiFillEngine.collectFields(t).map { it.key }
        noticeIds.forEach { assertFalse("说明/章节不应作为可填字段: $it", it in keys) }
    }

    // ---------- 上下文 ----------

    @Test
    fun buildContextJson_isValidJsonAndHasDocTitle() {
        val t = template()
        val ctx = ElementAiFillEngine.buildContextJson(t, ElementDraft(templateId = t.id, caseName = "测试案"))
        val obj = json.parseToJsonElement(ctx)
        assertTrue(obj.toString().contains("docTitle"))
        assertTrue(obj.toString().contains("测试案"))
        assertTrue(obj.toString().contains("fields"))
    }

    // ---------- 解析 ----------

    @Test
    fun parseResponse_standardStructure() {
        val raw = """{"caseName":"张三案","signerName":"李四","signDate":"2026年1月1日","values":{"row_x":"内容A"}}"""
        val r = ElementAiFillEngine.parseResponse(raw)
        assertEquals("张三案", r.caseName)
        assertEquals("内容A", r.values["row_x"])
    }

    @Test
    fun parseResponse_stripsCodeFence() {
        val raw = """```json
{"caseName":"测试","values":{"row_a":"甲"}}
```"""
        val r = ElementAiFillEngine.parseResponse(raw)
        assertEquals("测试", r.caseName)
        assertEquals("甲", r.values["row_a"])
    }

    @Test
    fun parseResponse_flatMapFallback() {
        val raw = """{"row_a":"甲","row_b":"乙","caseName":"扁平"}"""
        val r = ElementAiFillEngine.parseResponse(raw)
        assertEquals("甲", r.values["row_a"])
        assertEquals("乙", r.values["row_b"])
        assertEquals("扁平", r.caseName)
    }

    @Test
    fun parseResponse_invalidReturnsEmpty() {
        val r = ElementAiFillEngine.parseResponse("这不是 JSON")
        assertTrue(r.values.isEmpty())
    }

    // ---------- 合并 ----------

    @Test
    fun merge_fillsBlankFieldWithoutOverwrite() {
        val t = template()
        val firstRow = t.rows.first { it.kind in setOf("field", "guide", "full_input") }
        val key = "${ElementAiFillEngine.ROW_PREFIX}${firstRow.id}"
        val draft = ElementDraft(templateId = t.id) // 空草稿
        val result = ElementAiFillEngine.AiFillResult(values = mapOf(key to "AI补全的内容"))

        val merged = ElementAiFillEngine.merge(t, draft, result, overwriteExisting = false)
        assertEquals("AI补全的内容", merged.draft.rowValues[firstRow.id])
        assertTrue(key in merged.appliedKeys)
    }

    @Test
    fun merge_skipsExistingWhenNotOverwrite() {
        val t = template()
        val firstRow = t.rows.first { it.kind in setOf("field", "guide", "full_input") }
        val key = "${ElementAiFillEngine.ROW_PREFIX}${firstRow.id}"
        val draft = ElementDraft(templateId = t.id, rowValues = mapOf(firstRow.id to "用户已填"))
        val result = ElementAiFillEngine.AiFillResult(values = mapOf(key to "AI内容"))

        val merged = ElementAiFillEngine.merge(t, draft, result, overwriteExisting = false)
        assertEquals("用户已填", merged.draft.rowValues[firstRow.id])
        assertTrue(key in merged.skippedKeys)
    }

    @Test
    fun merge_overwritesExistingWhenRequested() {
        val t = template()
        val firstRow = t.rows.first { it.kind in setOf("field", "guide", "full_input") }
        val key = "${ElementAiFillEngine.ROW_PREFIX}${firstRow.id}"
        val draft = ElementDraft(templateId = t.id, rowValues = mapOf(firstRow.id to "用户已填"))
        val result = ElementAiFillEngine.AiFillResult(values = mapOf(key to "AI内容"))

        val merged = ElementAiFillEngine.merge(t, draft, result, overwriteExisting = true)
        assertEquals("AI内容", merged.draft.rowValues[firstRow.id])
    }

    @Test
    fun merge_ignoresUnknownKeysAndEmptyValues() {
        val t = template()
        val draft = ElementDraft(templateId = t.id)
        val result = ElementAiFillEngine.AiFillResult(
            values = mapOf("row_not_exist" to "值", "row_another" to "  ")
        )
        val merged = ElementAiFillEngine.merge(t, draft, result)
        assertTrue(merged.appliedKeys.isEmpty())
        assertTrue(merged.skippedKeys.isNotEmpty())
    }

    @Test
    fun merge_gridAndAttachment() {
        val t = corpus().templates.firstOrNull { it.rows.any { r -> r.kind == "grid" } } ?: return
        val gridRow = t.rows.first { it.kind == "grid" }
        if (gridRow.cells.isEmpty()) return
        val key = "${ElementAiFillEngine.GRID_PREFIX}${gridRow.id}_0"
        val draft = ElementDraft(templateId = t.id)
        val result = ElementAiFillEngine.AiFillResult(values = mapOf(key to "表格值"))
        val merged = ElementAiFillEngine.merge(t, draft, result)
        assertEquals("表格值", merged.draft.gridValues[gridRow.id]?.get(0))
    }

    // ---------- 粘贴文书拆解 ----------

    @Test
    fun extractPrompts_existAndDistinct() {
        assertTrue(ElementAiFillEngine.EXTRACT_PROMPTS.isNotEmpty())
        assertFalse(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("待核对"))
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("不得追加任何核对类标注"))
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("合理推断"))
        assertNotEquals(ElementAiFillEngine.SYSTEM_PROMPT, ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT)
    }

    @Test
    fun buildUserMessageFromDocument_containsOriginalAndFields() {
        val t = template()
        val original = "民事起诉状\n原告：张三，男，1980年1月1日生，住北京市朝阳区。\n" +
            "诉讼请求：1. 判令被告偿还借款 100000 元及利息。\n事实与理由：2024年3月5日被告向原告借款…"
        val msg = ElementAiFillEngine.buildUserMessageFromDocument(
            t, ElementDraft(templateId = t.id), original, "从原文拆解并填入所有要素"
        )
        assertTrue("应含原文", msg.contains("原告：张三"))
        assertTrue("应含诉讼请求", msg.contains("100000 元"))
        assertTrue("应含字段清单", msg.contains("\"key\""))
        assertTrue("应含输出要求", msg.contains("完整行文本"))
        assertFalse("输出要求不应带待核对", msg.contains("待核对"))
        assertTrue("不含截断提示", !msg.contains("原文过长"))
    }

    @Test
    fun buildUserMessageFromDocument_truncatesLongDocument() {
        val t = template()
        val long = "诉".repeat(ElementAiFillEngine.MAX_DOCUMENT_CHARS + 500)
        val msg = ElementAiFillEngine.buildUserMessageFromDocument(
            t, ElementDraft(templateId = t.id), long, ""
        )
        assertTrue("应提示截断", msg.contains("原文过长"))
        assertTrue("应含上限数字", msg.contains(ElementAiFillEngine.MAX_DOCUMENT_CHARS.toString()))
    }

    @Test
    fun parseResponse_extractWithInferenceMarker() {
        val raw = """{"caseName":"民间借贷纠纷","signerName":"张三（待核对）","values":{"row_a":"判令还款100000元（待核对）"}}"""
        val r = ElementAiFillEngine.parseResponse(raw)
        assertEquals("民间借贷纠纷", r.caseName)
        assertTrue(r.values.values.any { it.contains("待核对") })
    }

    // ---------- 骨架回填（保格式 + 勾选） ----------

    @Test
    fun shouldReflow_checkboxAndMultiline() {
        assertTrue(ElementAiFillEngine.shouldReflow("性别：男□    女□"))
        assertTrue(ElementAiFillEngine.shouldReflow("姓名：\n出生日期：\n民族："))
        assertFalse(ElementAiFillEngine.shouldReflow("张三"))
        assertFalse(ElementAiFillEngine.shouldReflow(""))
    }

    @Test
    fun alignCheckboxes_preservesBoxCountAndAppliesAiState() {
        val skeleton = "性别：男□    女□"
        // AI 判断选「男」
        val ai = "性别：男☑    女□"
        val out = ElementAiFillEngine.alignCheckboxesToSkeleton(ai, skeleton)
        assertEquals(2, out.count { it == '□' || it == '☑' })
        assertTrue("男应被勾选", out.contains("男☑"))
        assertTrue("女应未勾选", out.contains("女□"))
    }

    @Test
    fun alignCheckboxes_byOrderFallback() {
        val skeleton = "是□    否□"
        val ai = "否☑" // AI 只回一个框，按 label 匹配「否」→ 第2个
        val out = ElementAiFillEngine.alignCheckboxesToSkeleton(ai, skeleton)
        assertTrue("否应被勾选", out.contains("否☑"))
        assertTrue("是应保留未勾选", out.contains("是□"))
    }

    @Test
    fun reflow_keepsSameLineElementsTogether() {
        // 骨架同一行有 3 个选项，AI 拆成了 3 行 → 回填后必须回到同一行
        val skeleton = "类型：有限责任公司□   股份有限公司□   上市公司□"
        val ai = "类型：有限责任公司☑\n股份有限公司□\n上市公司□"
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        assertFalse("同行要素不得被拆行", out.contains('\n'))
        assertEquals(3, out.count { it == '□' || it == '☑' })
        assertTrue(out.contains("有限责任公司☑"))
    }

    @Test
    fun reflow_fillsTextKeepsSkeletonLabels() {
        val skeleton = "姓名：\n性别：男□    女□\n民族："
        val ai = "姓名：张三\n性别：男☑\n民族：汉"
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        assertEquals(3, out.lines().size)
        assertTrue(out.contains("姓名： 张三"))
        assertTrue(out.contains("民族： 汉"))
        assertTrue(out.contains("男☑"))
    }

    @Test
    fun extractPrompt_containsOfficialSkeletonRules() {
        // 参照官方批量转写引擎的铁律已吸收
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("逐行通扫"))
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("完整行文本"))
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("missingChecklist"))
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT.contains("原样保留"))
    }

    @Test
    fun contextJson_carriesFullOfficialTemplate() {
        val t = template()
        val withBox = t.rows.firstOrNull { it.kind == "field" && it.templateText.contains('□') }
        if (withBox == null) return
        val ctx = ElementAiFillEngine.buildContextJson(t, ElementDraft(templateId = t.id))
        // 完整原文（含勾选框）应出现在上下文，而非被截断到 80 字。
        // esc() 会把换行转义为 \\n，故取原文中一段连续无换行的片段比对。
        val segment = withBox.templateText.split('\n').filter { it.length >= 12 }.maxByOrNull { it.length }
        if (segment == null) return
        assertTrue("应携带完整官方原文骨架", ctx.contains(segment))
    }

    @Test
    fun parseResponse_missingChecklistAndSummary() {
        val raw = """{"values":{"row_a":"甲"},"missingChecklist":["统一社会信用代码","联系电话"],"summary":"已填入当事人"}"""
        val r = ElementAiFillEngine.parseResponse(raw)
        assertEquals(2, r.missingChecklist.size)
        assertEquals("已填入当事人", r.summary)
        assertEquals("甲", r.values["row_a"])
    }

    @Test
    fun merge_rowAppliesSkeletonReflow() {
        val t = template()
        // 找一个含勾选框的 field 行
        val row = t.rows.firstOrNull { it.kind == "field" && (it.templateText.contains('□')) }
        if (row == null) return
        val key = "${ElementAiFillEngine.ROW_PREFIX}${row.id}"
        val draft = ElementDraft(templateId = t.id)
        // AI 选择第一个 □
        val firstBox = ElementEngine.parseCheckboxTokens(row.templateText).firstOrNull()?.label.orEmpty()
        val aiVal = if (firstBox.isNotBlank()) "$firstBox☑" else row.templateText
        val merged = ElementAiFillEngine.merge(t, draft, ElementAiFillEngine.AiFillResult(values = mapOf(key to aiVal)))
        val result = merged.draft.rowValues[row.id].orEmpty()
        // 框数量应与骨架一致
        assertEquals(row.templateText.count { it == '□' || it == '☑' },
            result.count { it == '□' || it == '☑' })
    }

    // ---------- 自动填入 / 逐条微调 ----------

    @Test
    fun merge_autoFill_allValuesAppliedAtOnce() {
        val t = template()
        // 取两个可填行，构造"识别后完整结果"
        val rows = t.rows.filter { it.kind == "field" || it.kind == "guide" || it.kind == "full_input" }.take(2)
        if (rows.size < 2) return
        val values = rows.associate { "${ElementAiFillEngine.ROW_PREFIX}${it.id}" to "自动填值-${it.id}" }
        val result = ElementAiFillEngine.AiFillResult(values = values)
        val merged = ElementAiFillEngine.merge(t, ElementDraft(templateId = t.id), result)
        // 自动填入：所有识别字段一次性进入草稿
        assertEquals(2, merged.appliedKeys.size)
        rows.forEach { assertEquals("自动填值-${it.id}", merged.draft.rowValues[it.id]) }
    }

    @Test
    fun merge_subsetFromBaseDraft_onlySelectedApplied() {
        val t = template()
        val rows = t.rows.filter { it.kind == "field" || it.kind == "guide" || it.kind == "full_input" }.take(2)
        if (rows.size < 2) return
        val k1 = "${ElementAiFillEngine.ROW_PREFIX}${rows[0].id}"
        val k2 = "${ElementAiFillEngine.ROW_PREFIX}${rows[1].id}"
        // baseDraft：进入浮层时的草稿（两行都为空）
        val baseDraft = ElementDraft(templateId = t.id)
        // AI 识别结果含两项，但用户只勾选了第一项
        val fullResult = ElementAiFillEngine.AiFillResult(values = mapOf(k1 to "值一", k2 to "值二"))
        val selected = fullResult.copy(values = fullResult.values.filterKeys { it == k1 })
        val merged = ElementAiFillEngine.merge(t, baseDraft, selected)
        // 只填入勾选的第一项；未勾选的第二项保持 baseDraft 的空值
        assertEquals(1, merged.appliedKeys.size)
        assertEquals("值一", merged.draft.rowValues[rows[0].id])
        assertFalse(merged.draft.rowValues.containsKey(rows[1].id))
    }

    private fun enforcementItems(): String = corpus().templates
        .first { it.id == "spc2025_075" }.rows.first { it.id == "r16" }.templateText

    @Test
    fun reflow_enforcementItems_fillsCheckedBoxRows() {
        // AI 保留了骨架并填入金额：带 □ 的行也必须把内容写回去，不能只剩勾选状态
        val skeleton = enforcementItems()
        val ai = """
            金钱给付☑：
            　　　　本金☑：100万元
            　　　　一般债务利息□：
            　　　　迟延履行利息□：
            　　　　其他费用□：
            行为执行□
            交付特定物□
            其他□
        """.trimIndent()
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        assertEquals(8, out.lines().size)
        assertTrue(out.contains("金钱给付☑"))
        assertTrue(out.lines()[1].contains("本金☑") && out.lines()[1].contains("100万元"))
        assertTrue(out.contains("一般债务利息□"))
        assertEquals(8, out.count { it == '□' || it == '☑' })
    }

    @Test
    fun reflow_enforcementItems_fillsPlainLabelRows() {
        // AI 只写「标签：值」而不带 □ 时，也要能把值并入骨架行
        val skeleton = enforcementItems()
        val ai = """
            金钱给付：100万元
            本金：80万元
            一般债务利息：5万元
            迟延履行利息：待核对
            其他费用：诉讼费
            行为执行：交付房屋
            交付特定物：车辆一台
            其他：无
        """.trimIndent()
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        assertEquals(8, out.lines().size)
        assertTrue(out.lines()[0].contains("100万元"))
        assertTrue(out.lines()[1].contains("80万元"))
        assertTrue(out.lines()[2].contains("5万元"))
        assertTrue(out.contains("待核对"))
        assertTrue(out.contains("诉讼费"))
        assertTrue(out.contains("交付房屋"))
        assertTrue(out.contains("车辆一台"))
        assertTrue(out.lines().all { it.contains('□') || it.contains('☑') })
    }

    @Test
    fun reflow_enforcementItems_bareValuesByOrder() {
        // AI 完全丢掉骨架只给逐项值时，按骨架行序回填，避免整行覆盖导致要素全丢
        val skeleton = enforcementItems()
        val ai = "100万元\n80万元\n5万元\n待核对\n诉讼费\n交付房屋\n车辆一台\n无"
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        assertEquals(8, out.lines().size)
        assertTrue(out.contains("100万元"))
        assertTrue(out.contains("交付房屋"))
        assertTrue(out.lines().all { it.contains('□') || it.contains('☑') })
    }

    @Test
    fun merge_enforcementItems_valueSurvivesReflow() {
        val t = corpus().templates.first { it.id == "spc2025_075" }
        val skeleton = t.rows.first { it.id == "r16" }.templateText
        val ai = skeleton.lines().mapIndexed { i, line ->
            if (i == 1) line.replace("□", "☑").trimEnd() + "100万元" else line
        }.joinToString("\n")
        val result = ElementAiFillEngine.AiFillResult(
            values = mapOf("${ElementAiFillEngine.ROW_PREFIX}r16" to ai)
        )
        val merged = ElementAiFillEngine.merge(t, ElementDraft(templateId = t.id), result)
        assertTrue(merged.draft.rowValues["r16"]!!.contains("100万元"))
        assertTrue(merged.draft.rowValues["r16"]!!.lines()[1].contains("本金☑"))
    }
}
