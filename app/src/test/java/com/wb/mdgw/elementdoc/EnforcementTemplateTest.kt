package com.wb.mdgw.elementdoc

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 强制执行申请书：按最高法附件原表对齐后的回归测试。
 */
class EnforcementTemplateTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun template(): SpcTemplate {
        val candidates = listOf(
            File("src/main/assets/elementdoc/spc-2025-templates.json"),
            File("app/src/main/assets/elementdoc/spc-2025-templates.json"),
            File(System.getProperty("user.dir"), "src/main/assets/elementdoc/spc-2025-templates.json")
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: throw IllegalStateException("找不到要素式模板 JSON，工作目录=${System.getProperty("user.dir")}")
        val corpus = json.decodeFromString<SpcCorpus>(f.readText(Charsets.UTF_8))
        return corpus.templates.first { it.id == "spc2025_075" }
    }

    private fun SpcTemplate.row(id: String): SpcRow = rows.first { it.id == id }

    private fun String.noIndent(): String = trimStart('\u3000')

    private fun docxXml(bytes: ByteArray, entryName: String): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == entryName) return zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        error("docx 中缺少 $entryName")
    }

    @Test
    fun `模板行结构与附件一致 20 行且两处代理人行就位`() {
        val t = template()
        assertEquals(20, t.rows.size)
        assertEquals(
            listOf("r00", "r01", "r02", "r04", "r03", "r04b", "r05", "r06",
                "r07", "r08", "r09", "r10", "r11", "r12", "r13",
                "r14", "r15", "r16", "r17", "r18"),
            t.rows.map { it.id }
        )
        assertEquals(2, t.rows.count { it.roleTag == "agent" })
        assertEquals("r04", t.rows[3].id)
        assertEquals("r04b", t.rows[5].id)
        assertEquals("agent", t.row("r04b").roleTag)
        assertTrue(t.row("r04b").repeatable)
        assertEquals("申请人（签字、盖章）：", t.signerLine)
    }

    @Test
    fun `说明段去掉编号空格并统一全角分号`() {
        val text = template().row("r00").templateText
        assertTrue(text.contains("1.发生法律效力"))
        assertFalse(text.contains("1. 发生法律效力"))
        assertTrue(text.contains("可以填“无”或不填；对于本表中勾选项"))
        assertFalse(text.contains("填写时 ,"))
    }

    @Test
    fun `自然人申请人银行字段分行且开户名开户行同行`() {
        val text = template().row("r02").templateText
        assertTrue(text.contains("证件号码：\n银行账号：\n开户名：        开户行："))
        assertFalse(text.contains("证件号码： 银行账号："))
        assertTrue(text.contains("性别：男□  女□"))
        assertTrue(text.contains("出生日期：  年  月  日"))
    }

    @Test
    fun `组织类型与所有制性质按附件原文`() {
        for (id in listOf("r03", "r06")) {
            val text = template().row(id).templateText
            assertTrue(text.contains("注册地/登记地："))
            assertTrue(text.contains("法定代表人/负责人："))
            assertFalse(text.contains("注册地 / 登记地"))
            assertTrue(text.contains("控股□  参股□）"))
        }
        assertTrue(template().row("r03").templateText.contains("开户名：        开户行："))
        assertFalse(template().row("r06").templateText.contains("开户行："))
    }

    @Test
    fun `文书类型标签恢复单行且内容按附件分行`() {
        val row = template().row("r08")
        assertFalse(row.label.contains("\n"))
        assertTrue(row.label.contains("1.行政处罚决定、行政处理决定"))
        val text = row.templateText
        assertTrue(text.contains("刑事附带民事调解书□\n行政类："))
        assertTrue(text.contains("行政处罚决定□  行政处理决定□\n仲裁、公证类："))
    }

    @Test
    fun `申请执行事项每项一行且使用全角冒号`() {
        val lines = template().row("r16").templateText.lines()
        assertEquals(8, lines.size)
        assertEquals("金钱给付□：", lines[0])
        assertTrue(lines[1].noIndent().startsWith("本金□："))
        assertTrue(lines[4].noIndent().startsWith("其他费用□："))
        assertTrue(lines[5].startsWith("行为执行□"))
        assertTrue(lines[6].startsWith("交付特定物□"))
        assertTrue(lines[7].startsWith("其他□"))
        assertFalse(template().row("r16").templateText.contains(":"))
    }

    @Test
    fun `日期保全提示与空白行按附件保留`() {
        val t = template()
        assertEquals("  年  月  日", t.row("r12").templateText)
        assertEquals("\n", t.row("r13").templateText)
        assertEquals("\n", t.row("r18").templateText)
        assertTrue(t.row("r15").templateText.endsWith("\n\n\n"))
        assertEquals("是否有诉前/诉讼保全", t.row("r17").label)
        assertTrue(t.row("r17").templateText.contains("保全措施最早到期时间：  年  月  日"))
    }

    @Test
    fun `快速填入开户名不会吞掉同行开户行`() {
        val filled = PartyFillEngine.applyToCellText(
            "开户名：        开户行：",
            "plaintiff_org",
            PartyFillEngine.Data(bankHolder = "张三", bankName = "中国银行某某支行")
        )
        assertEquals("开户名：张三        开户行：中国银行某某支行", filled)
    }

    @Test
    fun `新模板仍能生成结构完整的 docx`() {
        val doc = ElementEngine.buildResolved(template(), ElementDraft())
        val bytes = SpcDocxBuilder.build(doc)
        assertTrue(bytes.size > 1000)
        val xml = docxXml(bytes, "word/document.xml")
        assertTrue(xml.contains("申请人（签字、盖章）："))
        // docx XML 会把 □ 拆成独立 run，连续文本用引擎纯文本输出校验
        assertTrue(ElementEngine.toPlainText(doc).contains("金钱给付□："))
    }

    @Test
    fun `官方缩进按行写入全角空格`() {
        val t = template()
        assertTrue(t.row("r00").templateText.contains("\n　　"))
        val agent = t.row("r04").templateText.lines()
        assertEquals("有□", agent[0])
        assertEquals("　　姓名：", agent[1])
        assertEquals("无□", agent[4])
        val org = t.row("r03").templateText.lines()
        assertTrue(org[7].startsWith("类型："))
        assertTrue(org[8].startsWith("　　"))
        assertTrue(org[11].startsWith("　　"))
        assertTrue(org[12].startsWith("所有制性质："))
        val docType = t.row("r08").templateText.lines()
        assertEquals("民事类：", docType[0])
        assertTrue(docType[1].startsWith("　　"))
        assertTrue(t.row("r15").templateText.startsWith("　"))
        val items = t.row("r16").templateText.lines()
        assertTrue(items[1].startsWith("　　　　"))
        assertTrue(items[4].startsWith("　　　　"))
        assertTrue(items[5].startsWith("行为执行□"))
        val preserve = t.row("r17").templateText.lines()
        assertTrue(preserve[1].startsWith("　　"))
        assertEquals("无□", preserve[3])
    }

    @Test
    fun `列宽左对齐与落款版式仅对强制执行申请书生效`() {
        val t = template()
        val doc = ElementEngine.buildResolved(t, ElementDraft())
        assertEquals(listOf(2300, 7112), SpcGridLayout.forDocument(doc).cols)

        val html = ElementDocHtmlBuilder.build(doc)
        assertTrue(html.contains("class='label left'"))
        assertTrue(html.contains("class='signer exec'"))
        assertTrue(html.contains("padding-right:10em;font-size:19px;font-weight:700"))

        val xml = docxXml(SpcDocxBuilder.build(doc), "word/document.xml")
        assertTrue(xml.contains("<w:gridCol w:w=\"2300\"/>"))
        assertTrue(xml.contains("<w:jc w:val=\"left\"/>"))
        assertTrue(xml.contains("<w:ind w:right=\"2800\"/>"))
        assertTrue(xml.contains("<w:sz w:val=\"28\"/>"))
    }

    @Test
    fun `官方横线按下划线格式渲染且保留原空格长度`() {
        val t = template()
        assertEquals(
            listOf("r04", "r03", "r04b", "r06", "r08", "r16"),
            t.rows.filter { it.underlineTail }.map { it.id }
        )
        val tail = t.row("r16").templateText.lines().last().takeLastWhile { it == ' ' }.length
        assertEquals(59, tail)

        val doc = ElementEngine.buildResolved(t, ElementDraft())
        assertTrue(doc.rows.first { it.id == "r16" }.underlineTail)
        val xml = docxXml(SpcDocxBuilder.build(doc), "word/document.xml")
        assertTrue(xml.contains("<w:u w:val=\"single\"/>"))
        val pattern = Regex("<w:u w:val=\"single\"/></w:rPr><w:t xml:space=\"preserve\">( *)</w:t>")
        val lens = pattern.findAll(xml).map { it.groupValues[1].length }.toList()
        assertTrue("应保留原表横线长度", lens.contains(tail))

        val html = ElementDocHtmlBuilder.build(doc)
        assertTrue(html.contains(".ul{text-decoration:underline;}"))
        assertTrue(html.contains("<span class='ul'>"))
        assertTrue(html.contains("white-space:pre-wrap"))
    }
}
