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
        assertTrue(ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT.contains("待核对"))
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
        assertTrue("应含输出要求", msg.contains("待核对"))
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
}
