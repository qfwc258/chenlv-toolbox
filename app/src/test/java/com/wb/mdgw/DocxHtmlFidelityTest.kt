package com.wb.mdgw

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 打开 Word 文档后的预览保真度：样式继承、行距/缩进、原纸张边距、
 * 表格版式、适应屏宽 / 原版打印两种模式，以及编辑后的 DOM 局部更新脚本。
 */
class DocxHtmlFidelityTest {

    private val ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    private fun zip(entries: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            entries.forEach { (name, xml) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun docx(body: String, styles: String? = null, sectPr: String = ""): ByteArray =
        zip(buildMap {
            put("word/document.xml",
                """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="$ns"><w:body>$body$sectPr</w:body></w:document>""")
            if (styles != null) put("word/styles.xml",
                """<?xml version="1.0" encoding="UTF-8"?><w:styles xmlns:w="$ns">$styles</w:styles>""")
        })

    private fun assertContains(haystack: String, needle: String, msg: String = "") {
        assertTrue("${msg.ifBlank { "HTML" }} 应包含「$needle」", haystack.contains(needle))
    }

    @Test
    fun fitWidthUsesRealFontSizeAndFluidPadding() {
        // 真实 Word：字号 16pt、2 字符首行缩进、1.5 倍行距（auto 而非固定磅值）
        val bytes = docx(
            """<w:p><w:pPr><w:ind w:firstLineChars="200"/><w:spacing w:line="360" w:lineRule="auto"/></w:pPr>""" +
                """<w:r><w:rPr><w:sz w:val="32"/></w:rPr><w:t>正文内容</w:t></w:r></w:p>"""
        )
        val doc = DocxReader.read(bytes)
        val para = doc.blocks.filterIsInstance<Block.Para>().first()
        assertEquals("首行缩进应按字号换算为 2 字符 = 32pt", 32.0, para.props.firstLineIndentPt, 0.01)
        assertEquals("auto 行距 360/240=1.5 倍，16pt×1.25×1.5=30pt", 30.0, para.props.lineSpacingPt, 0.01)

        val html = DocxHtml.govDocToHtml(doc, bytes, PreviewFitMode.FIT_WIDTH)
        assertContains(html, "font-size:16.00pt")
        assertContains(html, "text-indent:32.00pt")
        assertContains(html, "line-height:30.00pt")
        assertContains(html, "width:100%;max-width:")
        assertContains(html, "vw,")
        assertFalse("适应屏宽模式不应进行 A4 分页", html.contains("content-source"))
        assertContains(html, "editBridge.startEdit(0,-1,-1)")
    }

    @Test
    fun printModeKeepsPhysicalPageAndPagination() {
        val bytes = docx("""<w:p><w:r><w:t>打印预览</w:t></w:r></w:p>""")
        val doc = DocxReader.read(bytes).copy(pageNumber = true)
        val html = DocxHtml.govDocToHtml(doc, bytes, PreviewFitMode.PRINT)
        assertContains(html, "content-source")
        assertContains(html, "min-height:1122px") // A4 29.7cm × 96/2.54
        assertContains(html, "style.zoom=z")
        assertContains(html, "page-number")
    }

    @Test
    fun originalSectPrControlsPreviewMargins() {
        // 2cm 四边距：1134 twips ÷ 566.929 ≈ 2.0cm → 75px
        val sect = """<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/></w:sectPr>"""
        val bytes = docx("""<w:p><w:r><w:t>边距测试</w:t></w:r></w:p>""", sectPr = sect)
        val doc = DocxReader.read(bytes)
        // 公文模型 page 仍遵循所选规范（既有导出与测试契约不变）
        assertEquals(PageSetup().topCm, doc.page.topCm, 1e-9)
        val html = DocxHtml.govDocToHtml(doc, bytes, PreviewFitMode.PRINT)
        assertContains(html, "padding:75px 75px 75px 75px")
    }

    @Test
    fun stylesInheritanceTabsAndTableLayoutRender() {
        val styles =
            """<w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val="32"/></w:rPr></w:rPrDefault></w:docDefaults>""" +
            """<w:style w:type="paragraph" w:styleId="Normal"><w:name w:val="Normal"/></w:style>""" +
            """<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/>""" +
            """<w:rPr><w:b/><w:color w:val="FF0000"/><w:sz w:val="44"/></w:rPr></w:style>"""
        val body =
            """<w:p><w:pPr><w:pStyle w:val="Heading1"/><w:jc w:val="center"/></w:pPr><w:r><w:t>红头标题</w:t></w:r></w:p>""" +
            """<w:p><w:pPr><w:tabs><w:tab w:val="right" w:leader="underline" w:pos="9000"/></w:tabs></w:pPr>""" +
            """<w:r><w:t>甲方：</w:t><w:tab/><w:t>签章</w:t></w:r></w:p>""" +
            """<w:tbl><w:tblPr><w:tblBorders><w:top w:val="single" w:sz="12"/><w:bottom w:val="single" w:sz="12"/>""" +
            """<w:left w:val="single" w:sz="8"/><w:right w:val="single" w:sz="8"/>""" +
            """<w:insideH w:val="single" w:sz="4"/><w:insideV w:val="single" w:sz="4"/></w:tblBorders></w:tblPr>""" +
            """<w:tblGrid><w:gridCol w:w="4000"/><w:gridCol w:w="4000"/></w:tblGrid>""" +
            """<w:tr><w:tc><w:tcPr><w:tcW w:w="4000" w:type="dxa"/><w:shd w:fill="EEEEEE"/></w:tcPr>""" +
            """<w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc>""" +
            """<w:tc><w:tcPr><w:tcW w:w="4000" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"""
        val bytes = docx(body, styles)
        val doc = DocxReader.read(bytes)
        val html = DocxHtml.govDocToHtml(doc, bytes, PreviewFitMode.FIT_WIDTH)
        // styles.xml 继承链中的标题样式
        assertContains(html, "font-weight:bold")
        assertContains(html, "color:#FF0000")
        assertContains(html, "font-size:22.00pt")
        // 带前导符制表位（填空下划线）
        assertContains(html, "doc-leader")
        assertContains(html, "border-bottom:1pt solid #000")
        // 表格原版列宽与框线
        assertContains(html, "<colgroup>")
        assertContains(html, "background-color:#EEEEEE")
        assertContains(html, "border-top:1.50pt solid #000000")
        assertContains(html, "editBridge.startEdit(2,0,1)")
    }

    @Test
    fun applyEditsScriptTargetsRunsAndEscapesText() {
        val w = DocxWriter(page = PageSetup(), defaultFont = "仿宋", defaultSizePt = 16.0)
        w.addParagraph(listOf(TextRun("原文", "仿宋", 16.0)), ParaProps())
        val doc = DocxReader.read(w.build("测试")).let { d ->
            d.copy(blocks = listOf(Block.Para(listOf(TextRun("张三说：'好的'\n再见", "仿宋", 16.0)), ParaProps())))
        }
        val js = DocxHtml.applyEditsScript(doc)
        assertContains(js, "P[0]=[")
        assertContains(js, "张三说：\\'好的\\'\\n再见")
        assertContains(js, "querySelectorAll('span[data-run]')")
        assertContains(js, "td[data-block]")
    }
}
