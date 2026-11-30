package com.wb.mdgw.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiOutputEngineTest {

    @Test
    fun `纯文本去除 Markdown 标记`() {
        val md = "# 标题\n\n**加粗**与*斜体*，`代码`\n\n- 项目一\n- 项目二"
        val plain = AiOutputEngine.plainText(md)
        assertTrue(plain.contains("标题"))
        assertFalse(plain.contains("#"))
        assertFalse(plain.contains("**"))
        assertTrue(plain.contains("· 项目一"))
    }

    @Test
    fun `富文本 HTML 渲染标题列表引用与加粗`() {
        val md = "## 二级标题\n\n**重点**条款\n\n- 第一项\n- 第二项\n\n> 注意\n\n```kotlin\nval a = 1\n```"
        val html = AiOutputEngine.markdownToHtml(md)
        assertTrue(html.contains("<h2>二级标题</h2>"))
        assertTrue(html.contains("<strong>重点</strong>"))
        assertTrue(html.contains("<li>第一项</li>"))
        assertTrue(html.contains("<blockquote>注意</blockquote>"))
        assertTrue(html.contains("<pre><code"))
        assertTrue(html.contains("val a = 1"))
    }

    @Test
    fun `水平分割线渲染为 hr 标签`() {
        val md = "第一段\n\n---\n\n第二段"
        val html = AiOutputEngine.markdownToHtml(md)
        assertTrue(html.contains("<hr/>"))
        // 星号/下划线三种写法都识别
        assertTrue(AiOutputEngine.markdownToHtml("上\n\n***\n\n下").contains("<hr/>"))
        assertTrue(AiOutputEngine.markdownToHtml("上\n\n___\n\n下").contains("<hr/>"))
    }

    @Test
    fun `核验提示渲染为弱化标签而非方括号原文`() {
        val md = "依据《工伤保险条例》第14条。[请点开工具箱'法律查询'核对条文原文]"
        val html = AiOutputEngine.markdownToHtml(md)
        assertTrue(html.contains("verify-tip"))
        assertFalse(html.contains("[请点开工具箱"))
        assertTrue(html.contains("请核对条文原文"))
    }

    @Test
    fun `HTML 转义用户输入防止注入`() {
        val html = AiOutputEngine.markdownToHtml("<script>alert(1)</script> & 甲")
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("&amp;"))
    }

    @Test
    fun `Markdown 导出 Word 生成有效 docx`() {
        val bytes = AiOutputEngine.markdownToDocx("# 测试标题\n\n正文内容。")
        assertTrue(bytes.size > 1000)
        // ZIP 头 PK\x03\x04
        assertEquals(0x50, bytes[0].toInt() and 0xFF)
        assertEquals(0x4B, bytes[1].toInt() and 0xFF)
    }

    @Test
    fun `格式枚举解析`() {
        assertEquals(AiOutputEngine.Format.MARKDOWN, AiOutputEngine.Format.fromId("markdown"))
        assertEquals(AiOutputEngine.Format.RICH, AiOutputEngine.Format.fromId("rich"))
        assertEquals(AiOutputEngine.Format.PLAIN, AiOutputEngine.Format.fromId("unknown"))
    }
}
