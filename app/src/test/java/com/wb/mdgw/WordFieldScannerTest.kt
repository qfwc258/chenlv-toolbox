package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全文字段扫描与批量写回回归测试 */
class WordFieldScannerTest {

    private fun r(text: String, underline: Boolean = false, bold: Boolean = false) =
        TextRun(text = text, font = "宋体", sizePt = 12.0, bold = bold, underline = underline)

    private fun para(vararg runs: TextRun) = Block.Para(runs.toList(), ParaProps())
    private fun doc(vararg blocks: Block) = GovDoc(
        blocks = blocks.toList(),
        page = PageSetup(),
        title = "测试",
        mainTitleFont = "黑体",
        bodyFont = "宋体",
        bodySizePt = 12.0,
        lineSpacingPt = 28.0,
        indentPt = 0.0
    )

    @Test
    fun `下划线字段按阅读顺序识别并生成上下文标签`() {
        val d = doc(
            para(r("本案经"), r("一审", underline = true), r("判决，原告为"), r("张三", underline = true)),
            para(r("审判长："), r("李四", underline = true))
        )
        val fields = WordFieldScanner.scan(d)
        assertEquals(3, fields.size)
        assertEquals(WordFieldKind.UNDERLINE, fields[0].kind)
        assertEquals("一审", fields[0].value)
        assertTrue(fields[0].label.contains("本案经"))
        assertTrue(fields[0].label.contains("判决"))
        assertEquals("张三", fields[1].value)
        assertEquals("李四", fields[2].value)
        assertEquals(WordFieldScanner.fieldId(EditTarget(0), 3), fields[1].id)
    }

    @Test
    fun `识别多种文本占位符`() {
        val d = doc(
            para(r("姓名：____，性别：【 】，住址：（　　），编号：{{案号}}"))
        )
        val fields = WordFieldScanner.scan(d)
        assertEquals(1, fields.size)
        assertEquals(WordFieldKind.PLACEHOLDER, fields[0].kind)
        assertEquals("姓名：____，性别：【 】，住址：（　　），编号：{{案号}}", fields[0].value)
    }

    @Test
    fun `整行装饰性下划线默认排除可按需开启`() {
        val d = doc(
            para(r("________________")),
            para(r("标题")),
            para(r("签字："), r("________", underline = true))
        )
        val normal = WordFieldScanner.scan(d)
        assertEquals(1, normal.size)
        assertEquals("________", normal[0].value)
        val withDeco = WordFieldScanner.scan(d, FieldScanOptions(includeDecoration = true))
        assertEquals(2, withDeco.size)
        assertEquals("________________", withDeco[0].value)
        assertEquals("________", withDeco[1].value)
    }

    @Test
    fun `表格单元格字段按行列定位`() {
        val cell = listOf(r("原告："), r("王五", underline = true))
        val d = doc(Block.Table(listOf(listOf(cell, listOf(r("被告："), r("赵六", underline = true))))))
        val fields = WordFieldScanner.scan(d)
        assertEquals(2, fields.size)
        assertEquals(EditTarget(0, 0, 0), fields[0].target)
        assertEquals(EditTarget(0, 0, 1), fields[1].target)
        assertEquals("王五", fields[0].value)
        assertEquals("赵六", fields[1].value)
    }

    @Test
    fun `忽略字段不出现在结果中`() {
        val d = doc(para(r("甲："), r("一", underline = true), r("乙："), r("二", underline = true)))
        val fields = WordFieldScanner.scan(d)
        assertEquals(2, fields.size)
        val filtered = WordFieldScanner.scan(d, ignoredIds = setOf(fields[0].id))
        assertEquals(1, filtered.size)
        assertEquals("二", filtered[0].value)
    }

    @Test
    fun `批量写回保留下划线样式与未改字段并补齐edits`() {
        val d = doc(
            para(r("本案经"), r("一审", underline = true), r("判决，原告"), r("张三", underline = true)),
            para(r("审判长："), r("李四", underline = true))
        )
        val fields = WordFieldScanner.scan(d)
        val changed = mapOf(fields[1].id to "王五")
        val out = WordFieldEditor.applyFields(d, changed)

        val p0 = out.blocks[0] as Block.Para
        assertEquals("本案经", p0.runs[0].text)
        assertEquals("一审", p0.runs[1].text)
        assertTrue(p0.runs[1].underline)
        assertEquals("判决，原告", p0.runs[2].text)
        assertEquals("王五", p0.runs[3].text)
        assertTrue(p0.runs[3].underline)
        assertTrue(out.edits.isNotEmpty())

        // 写回后重新扫描，字段值与原文同步
        val after = WordFieldScanner.scan(out)
        assertEquals("一审", after[0].value)
        assertEquals("王五", after[1].value)
        assertEquals("李四", after[2].value)
    }

    @Test
    fun `同一段落多个字段一次批量写回互不覆盖`() {
        val d = doc(para(r("经"), r("一审", underline = true), r("审理，原告"), r("张三", underline = true)))
        val fields = WordFieldScanner.scan(d)
        val out = WordFieldEditor.applyFields(d, mapOf(fields[0].id to "二审", fields[1].id to "李四"))
        val p = out.blocks[0] as Block.Para
        assertEquals("经", p.runs[0].text)
        assertEquals("二审", p.runs[1].text)
        assertEquals("审理，原告", p.runs[2].text)
        assertEquals("李四", p.runs[3].text)
        assertTrue(p.runs[1].underline && p.runs[3].underline)
    }

    @Test
    fun `忽略字段不会被批量写回修改`() {
        val d = doc(para(r("甲："), r("一", underline = true), r("乙："), r("二", underline = true)))
        val fields = WordFieldScanner.scan(d)
        val ignored = setOf(fields[0].id)
        val out = WordFieldEditor.applyFields(
            d,
            mapOf(fields[0].id to "改一", fields[1].id to "改二"),
            ignoredIds = ignored
        )
        val p = out.blocks[0] as Block.Para
        assertEquals("一", p.runs[1].text)
        assertEquals("改二", p.runs[3].text)
    }

    @Test
    fun `开启装饰线识别后装饰线字段可写回`() {
        val d = doc(para(r("________________")))
        val opts = FieldScanOptions(includeDecoration = true)
        val fields = WordFieldScanner.scan(d, opts)
        assertEquals(1, fields.size)
        val out = WordFieldEditor.applyFields(d, mapOf(fields[0].id to "张三"), opts)
        val p = out.blocks[0] as Block.Para
        assertEquals("张三", p.runs[0].text)
        // 默认规则下装饰线不参与写回
        val ignored = WordFieldEditor.applyFields(d, mapOf(fields[0].id to "张三"))
        assertEquals("________________", (ignored.blocks[0] as Block.Para).runs[0].text)
    }

    @Test
    fun `空白与未改动值不产生edits`() {
        val d = doc(para(r("甲："), r("一", underline = true)))
        assertEquals(d, WordFieldEditor.applyFields(d, emptyMap()))
        val fields = WordFieldScanner.scan(d)
        val same = WordFieldEditor.applyFields(d, mapOf(fields[0].id to "一"))
        assertFalse(same.edits.isNotEmpty())
    }
}
