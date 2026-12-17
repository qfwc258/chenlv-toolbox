package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯文本自动识别标题 / 抬头 / 落款与英文引号转换的回归测试。 */
class WordAutoFormatTest {

    @Test
    fun `纯文本自动识别标题抬头与落款`() {
        val lines = listOf(
            "民事起诉状",
            "尊敬的审判长、审判员：",
            "原告张三与被告李四民间借贷纠纷一案，现依法提起诉讼。",
            "此致",
            "某某人民法院",
            "具状人：张三",
            "2026年8月8日"
        )
        val r = WordAutoFormat.detect(lines)
        assertTrue(r.titleDetected)
        assertEquals("# 民事起诉状", r.lines[0])
        assertEquals("ll 尊敬的审判长、审判员：", r.lines[1])
        assertEquals("rr 具状人：张三", r.lines[5])
        assertEquals("rr 2026年8月8日", r.lines[6])
        assertEquals(1, r.salutationCount)
        assertEquals(2, r.signCount)
    }

    @Test
    fun `手动标记优先不被自动识别覆盖`() {
        val lines = listOf(
            "# 民事起诉状",
            "ll 某某人民法院：",
            "正文内容。",
            "rr 申请人：李四",
            "rr 2026年1月1日"
        )
        val r = WordAutoFormat.detect(lines)
        assertFalse(r.titleDetected)
        assertEquals(0, r.salutationCount)
        assertEquals(0, r.signCount)
        assertEquals(lines, r.lines)
    }

    @Test
    fun `正文小标题与条目不误判为抬头或标题`() {
        val lines = listOf(
            "事实与理由：",
            "一、诉讼请求：判令被告还款",
            "（一）证据清单",
            "综上，请求依法支持。",
            "代理人：王五",
            "二〇二六年一月一日"
        )
        val r = WordAutoFormat.detect(lines)
        assertFalse(r.titleDetected)
        assertEquals(0, r.salutationCount)
        assertEquals("rr 代理人：王五", r.lines[4])
        assertEquals("rr 二〇二六年一月一日", r.lines[5])
    }

    @Test
    fun `落款识别覆盖各类诉讼角色`() {
        val roles = listOf(
            "答辩人：李四", "辩护人：王五律师", "质证人：赵六", "举证责任人：赵六",
            "自诉人：孙七", "被申请人：某某公司", "申请执行人：周八", "被执行人：周八",
            "被害人：钱九", "附带民事诉讼原告人：钱九", "反诉人：吴十",
            "委托代理人：郑十一", "鉴定人：冯十二", "签字：陈十三", "某某律师事务所"
        )
        for (role in roles) {
            val r = WordAutoFormat.detect(listOf("正文内容。", role, "2026年8月8日"))
            assertEquals("角色[$role] 未被识别为落款", "rr $role", r.lines[1])
            assertEquals("rr 2026年8月8日", r.lines[2])
            assertEquals(2, r.signCount)
        }
    }

    @Test
    fun `关闭自动识别时原样返回`() {
        val lines = listOf("民事起诉状", "尊敬的审判员：", "正文。", "2026年8月8日")
        val r = WordAutoFormat.detect(lines, enabled = false)
        assertEquals(lines, r.lines)
        assertFalse(r.titleDetected)
    }

    @Test
    fun `英文双引号跨行成对转中文弯引号`() {
        val first = WordAutoFormat.smartQuotes("他说\"这是证据一，")
        assertEquals("他说“这是证据一，", first.text)
        assertFalse(first.openDouble)
        val second = WordAutoFormat.smartQuotes("证据二\"。", first.openDouble)
        assertEquals("证据二”。", second.text)
        assertTrue(second.openDouble)
    }

    @Test
    fun `英文单引号转中文单引号但保留缩写`() {
        val r = WordAutoFormat.smartQuotes("他说'这是证词'，don't stop")
        assertEquals("他说‘这是证词’，don't stop", r.text)
    }

    @Test
    fun `convert 集成自动识别并套用格式`() {
        val md = """
            民事起诉状

            尊敬的审判员：

            原告张三诉被告李四纠纷一案。

            此致
            某某人民法院

            具状人：张三
            2026年8月8日
        """.trimIndent()
        val doc = MdToGongwen.convert(md)
        assertEquals("民事起诉状", doc.title)

        val title = doc.blocks[0] as Block.Para
        assertEquals(Align.CENTER, title.props.align)
        assertEquals(GovDocSpec.DEFAULT.mainTitleSizePt, title.runs[0].sizePt, 0.001)

        val salutation = doc.blocks.filterIsInstance<Block.Para>()
            .first { it.runs.joinToString("") { r -> r.text } == "尊敬的审判员：" }
        assertEquals(0.0, salutation.props.firstLineIndentPt, 0.001)

        val sign = doc.blocks.filterIsInstance<Block.Para>()
            .first { it.runs.joinToString("") { r -> r.text } == "具状人：张三" }
        assertTrue(sign.props.sign)
    }

    @Test
    fun `convert 关闭自动识别后纯文本标题不套 H1`() {
        val md = """
            民事起诉状

            正文内容。
        """.trimIndent()
        val doc = MdToGongwen.convert(md, MdToGongwen.Options(autoDetectFormat = false))
        assertEquals("公文", doc.title)
        val first = doc.blocks[0] as Block.Para
        assertEquals(Align.BOTH, first.props.align)
    }

    @Test
    fun `中间独立序号短标题被识别为二级标题`() {
        val lines = listOf(
            "民事起诉状",
            "原告：张三",
            "一、案件事实",
            "被告长期拖欠款项不还，现已构成违约。",
            "二、法律依据",
            "依据民法典相关规定提起诉讼。",
            "代理人：李四",
            "二〇二六年一月一日"
        )
        val r = WordAutoFormat.detect(lines)
        assertEquals("## 一、案件事实", r.lines[2])
        assertEquals("## 二、法律依据", r.lines[4])
        assertEquals(2, r.midHeadingCount)
        // 落款不被误伤
        assertTrue(r.lines[6].startsWith("rr "))
    }

    @Test
    fun `中间标题识别不误伤正文条款与带冒号条目`() {
        val lines = listOf(
            "起诉状",
            "一、诉讼请求：判令被告还款",
            "（一）证据清单",
            "综上，请求依法支持。"
        )
        val r = WordAutoFormat.detect(lines)
        assertEquals(0, r.midHeadingCount)
        assertEquals("一、诉讼请求：判令被告还款", r.lines[1])
    }

    @Test
    fun `格式工具栏含顶格落款删除线手动纠正片段`() {
        val ids = MarkdownSnippets.SNIPPETS.map { it.id }
        assertTrue("顶格片段", ids.contains("flush"))
        assertTrue("落款片段", ids.contains("sign"))
        assertTrue("删除线片段", ids.contains("strike"))
    }
}
