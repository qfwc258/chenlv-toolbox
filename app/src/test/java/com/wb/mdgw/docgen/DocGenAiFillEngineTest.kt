package com.wb.mdgw.docgen

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/**
 * 生成文书模块 AI 填表引擎单测：字段收集、上下文、解析容错、合并（不覆盖已填）。
 */
class DocGenAiFillEngineTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun sampleDoc() = FieldDoc(
        lines = listOf(
            RuleLine.group("--委托授权--"),
            RuleLine.field("weitr", "", "受托人"),
            RuleLine.field("weitrdw", "某某律所", "受托单位"),
            RuleLine.field("案件情况", "", "案件情况"),
            RuleLine.comment("#说明"),
            RuleLine.field("gcsj1", "", "办案时间1")
        )
    )

    @Test
    fun `collectFields returns only field lines with label fallback`() {
        val fields = DocGenAiFillEngine.collectFields(sampleDoc())
        assertEquals(4, fields.size)
        assertEquals("受托人", fields[0].label)
        assertEquals("某某律所", fields[1].current)
        assertTrue(fields[2].label.isNotBlank()) // 案件情况 别名
        assertTrue(fields[3].key.isNotBlank())
    }

    @Test
    fun `buildContextJson contains all keys and current values`() {
        val ctx = DocGenAiFillEngine.buildContextJson(sampleDoc())
        assertTrue(ctx.contains("\"key\":\"weitr\""))
        assertTrue(ctx.contains("某某律所"))
        assertTrue(ctx.contains("\"current\":\"\""))
    }

    @Test
    fun `parseResponse handles standard json with markdown fence`() {
        val raw = """
            ```json
            {"values":{"weitr":"张三"},"missingChecklist":["案号"],"summary":"已填受托人"}
            ```
        """.trimIndent()
        val r = DocGenAiFillEngine.parseResponse(raw)
        assertEquals("张三", r.values["weitr"])
        assertEquals(listOf("案号"), r.missingChecklist)
        assertEquals("已填受托人", r.summary)
    }

    @Test
    fun `parseResponse handles flat map fallback`() {
        val r = DocGenAiFillEngine.parseResponse("{\"weitr\":\"李四\",\"weitrdw\":\"某律所\"}")
        assertEquals("李四", r.values["weitr"])
        assertEquals("某律所", r.values["weitrdw"])
    }

    @Test
    fun `parseResponse returns empty on garbage`() {
        val r = DocGenAiFillEngine.parseResponse("抱歉，我无法完成")
        assertTrue(r.values.isEmpty())
    }

    @Test
    fun `merge fills blank fields only and keeps user filled`() {
        val doc = sampleDoc()
        val result = DocGenAiFillEngine.AiFillResult(
            values = mapOf(
                "weitr" to "张三",
                "weitrdw" to "不应覆盖",
                "gcsj1" to "2026-01-01",
                "unknown_key" to "忽略"
            )
        )
        val merged = DocGenAiFillEngine.merge(doc, result)
        val map = merged.lines.filter { it.isField }.associate { it.key to it.value }
        assertEquals("张三", map["weitr"])
        assertEquals("某某律所", map["weitrdw"]) // 用户已填，保留
        assertEquals("2026-01-01", map["gcsj1"])
        assertEquals(2, merged.appliedKeys.size)
        assertTrue(merged.skippedKeys.contains("unknown_key"))
        assertTrue(merged.skippedKeys.contains("weitrdw"))
        // 分组/注释结构保留
        assertTrue(merged.lines.any { it.isGroup })
        assertTrue(merged.lines.any { it.isComment })
    }

    @Test
    fun `merge with overwrite replaces filled fields`() {
        val doc = sampleDoc()
        val result = DocGenAiFillEngine.AiFillResult(values = mapOf("weitrdw" to "新律所"))
        val merged = DocGenAiFillEngine.merge(doc, result, overwriteExisting = true)
        assertEquals("新律所", merged.lines.first { it.isField && it.key == "weitrdw" }.value)
    }

    @Test
    fun `external paste overwrite fills an already filled form`() {
        // 复现「外部粘贴 JSON 提示已填入 0 项」的修复语义：
        // 表单字段本就非空（默认结构自带值/上一轮填过），overwrite=false 全跳过，
        // overwrite=true（外部强制覆盖）则整体填入。
        val filledDoc = FieldDoc(
            lines = listOf(
                RuleLine.field("leib", "刑事"),
                RuleLine.field("weitr", "旧值"),
                RuleLine.field("anyou", "旧案由"),
                RuleLine.field("wtxm", "旧项目")
            )
        )
        val incoming = DocGenAiFillEngine.AiFillResult(
            values = mapOf(
                "leib" to "刑事", "weitr" to "邓立辉", "anyou" to "非法经营罪", "wtxm" to "刑事辩护（一审）"
            )
        )
        val skipped = DocGenAiFillEngine.merge(filledDoc, incoming, overwriteExisting = false)
        assertEquals("外部不覆盖时全部跳过 → 0 项", 0, skipped.appliedKeys.size)

        val applied = DocGenAiFillEngine.merge(filledDoc, incoming, overwriteExisting = true)
        assertEquals("外部强制覆盖时全部填入", 4, applied.appliedKeys.size)
        val map = applied.lines.filter { it.isField }.associate { it.key to it.value }
        assertEquals("邓立辉", map["weitr"])
        assertEquals("非法经营罪", map["anyou"])
        assertEquals("刑事辩护（一审）", map["wtxm"])
    }

    @Test
    fun `buildUserMessageFromDocument embeds original text and fields`() {
        val msg = DocGenAiFillEngine.buildUserMessageFromDocument(
            sampleDoc(), "原告张三诉被告李四买卖合同纠纷", "从原文拆解并填入所有字段"
        )
        assertTrue(msg.contains("原告张三诉被告李四买卖合同纠纷"))
        assertTrue(msg.contains("字段清单"))
        assertTrue(msg.contains("values"))
    }

    @Test
    fun `long document is truncated to max chars`() {
        val long = "原".repeat(DocGenAiFillEngine.MAX_DOCUMENT_CHARS + 500)
        val msg = DocGenAiFillEngine.buildUserMessageFromDocument(sampleDoc(), long, "拆解")
        assertTrue(msg.contains("原文过长"))
        assertFalse(msg.contains("原".repeat(DocGenAiFillEngine.MAX_DOCUMENT_CHARS + 1)))
    }
}
