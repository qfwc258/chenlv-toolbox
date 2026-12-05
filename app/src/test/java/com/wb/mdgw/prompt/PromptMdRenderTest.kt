package com.wb.mdgw.prompt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 提示词富文本预览渲染器测试（纯 JVM，验证块级/行内样式摊平正确） */
class PromptMdRenderTest {

    @Test
    fun `empty markdown renders no lines`() {
        assertTrue(PromptMdRender.render("").isEmpty())
    }

    @Test
    fun `plain text renders single body line`() {
        val lines = PromptMdRender.render("这是一段普通提示词。")
        assertEquals(1, lines.size)
        assertEquals("这是一段普通提示词。", lines[0].text)
        assertEquals(PromptMdRender.Kind.BODY, lines[0].kind)
    }

    @Test
    fun `headings map to heading kinds`() {
        val lines = PromptMdRender.render("# 一级\n## 二级\n### 三级")
        assertEquals(3, lines.size)
        assertEquals(PromptMdRender.Kind.H1, lines[0].kind)
        assertEquals(PromptMdRender.Kind.H2, lines[1].kind)
        assertEquals(PromptMdRender.Kind.H3, lines[2].kind)
        assertEquals("一级", lines[0].text)
    }

    @Test
    fun `inline styles preserved on spans`() {
        val lines = PromptMdRender.render("这是 **粗体** 和 *斜体* 还有 ~~删掉~~ 与 `代码`。")
        val spans = lines[0].spans
        assertTrue(spans.any { it.text == "粗体" && it.bold })
        assertTrue(spans.any { it.text == "斜体" && it.italic })
        assertTrue(spans.any { it.text == "删掉" && it.strike })
        assertTrue(spans.any { it.text == "代码" && it.code })
    }

    @Test
    fun `bullet and ordered lists render with prefixes and indent`() {
        val lines = PromptMdRender.render("- 苹果\n- 香蕉\n   - 嵌套")
        assertEquals(3, lines.size)
        assertTrue(lines.all { it.kind == PromptMdRender.Kind.LIST })
        assertTrue(lines[0].text.startsWith("•"))
        assertEquals(1, lines[2].indent) // 嵌套层级

        val ordered = PromptMdRender.render("1. 第一\n2. 第二")
        assertEquals(2, ordered.size)
        assertTrue(ordered[0].text.startsWith("1. "))
        assertTrue(ordered[1].text.startsWith("2. "))
    }

    @Test
    fun `quote and code blocks map to their kinds`() {
        val lines = PromptMdRender.render("> 引用内容\n\n```\n代码行\n```")
        assertTrue(lines.any { it.kind == PromptMdRender.Kind.QUOTE && it.text.contains("引用内容") })
        assertTrue(lines.any { it.kind == PromptMdRender.Kind.CODE && it.text.contains("代码行") })
    }

    @Test
    fun `divider and table render`() {
        val lines = PromptMdRender.render("---\n\n| 列1 | 列2 |\n| --- | --- |\n| 甲 | 乙 |")
        assertTrue(lines.any { it.kind == PromptMdRender.Kind.DIVIDER })
        val tableLines = lines.filter { it.kind == PromptMdRender.Kind.TABLE }
        assertTrue(tableLines.size >= 2)
        assertTrue(tableLines.any { it.text.contains("甲") && it.text.contains("乙") })
    }

    @Test
    fun `render is deterministic`() {
        val md = "# 标题\n正文 **粗**"
        assertEquals(PromptMdRender.render(md), PromptMdRender.render(md))
    }
}
