package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 公文转换回归测试（golden 结构）。
 *
 * 输入与仓库 `示例/示例公文.md` 内容一致，覆盖典型公文要素：
 * 标题、顶格称呼语、多级标题、正文缩进、粗体行内样式、表格、列表、落款。
 * 任何排版规则改动若破坏这些稳定结构，都会在此暴露。
 */
class MdToGongwenRegressionTest {

    // 与仓库「示例/示例公文.md」保持一致的样例（内联以便 CI 无需依赖文件路径）
    private val SAMPLE = """
        # 关于加强办公自动化建设的通知

        ll 各处室、各直属单位：

        为进一步提升机关办公效率，规范公文处理流程，现就加强办公自动化建设有关事项通知如下。

        ## 一、总体要求

        坚持"统筹规划、分步实施"的原则，围绕**提质增效**这一核心目标，推动办公流程数字化转型。

        ### （一）明确责任分工

        各单位主要负责同志要亲自抓，明确专人负责，确保各项任务落到实处。

        #### 1. 建立工作台账

        对照任务清单，逐项建立工作台账，实行销号管理。

        ### （二）强化技术保障

        加强信息系统运维保障，确保系统安全稳定运行。

        ## 二、重点任务

        各单位应按照下表要求，明确时间节点，倒排工期。

        | 序号 | 任务内容 | 责任单位 | 完成时限 |
        | --- | --- | --- | --- |
        | 1 | 公文格式标准化改造 | 办公室 | 3月底前 |
        | 2 | 系统权限梳理 | 信息中心 | 4月底前 |
        | 3 | 人员业务培训 | 人事处 | 5月底前 |

        ## 三、工作要求

        - 提高思想认识，切实增强工作的主动性
        - 加强协调配合，形成齐抓共管的工作合力
        - 严格督查考核，确保各项任务按期完成

        各单位在执行中遇到的问题，请及时反馈。

        ---

        某某单位办公室

        2026年8月8日
    """.trimIndent()

    private val options = MdToGongwen.Options(spec = GovDocSpec.GB_STANDARD)

    @Test
    fun `标题置中并采用主标题字体字号`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        assertEquals("关于加强办公自动化建设的通知", doc.title)

        val title = doc.blocks[0] as Block.Para
        assertEquals(doc.title, title.runs.joinToString("") { it.text })
        assertEquals(Align.CENTER, title.props.align)
        assertEquals(0.0, title.props.firstLineIndentPt, 0.001)
        assertEquals(GovDocSpec.GB_STANDARD.mainTitleFont, title.runs[0].font)
        assertEquals(GovDocSpec.GB_STANDARD.mainTitleSizePt, title.runs[0].sizePt, 0.001)
    }

    @Test
    fun `顶格称呼语无首行缩进`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val salutation = doc.blocks
            .filterIsInstance<Block.Para>()
            .first { p -> p.runs.joinToString("") { it.text } == "各处室、各直属单位：" }
        assertEquals(0.0, salutation.props.firstLineIndentPt, 0.001)
        assertEquals(Align.LEFT, salutation.props.align)
    }

    @Test
    fun `正文两端对齐且二字符缩进`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val body = doc.blocks
            .filterIsInstance<Block.Para>()
            .first { p -> p.runs.joinToString("") { it.text }.startsWith("为进一步提升机关办公效率") }
        assertEquals(Align.BOTH, body.props.align)
        assertEquals(options.indentPt, body.props.firstLineIndentPt, 0.001)
    }

    @Test
    fun `粗体行内样式被拆分为独立 run`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val bold = doc.blocks
            .flatMap { b -> if (b is Block.Para) b.runs else emptyList() }
            .first { it.bold }
        assertEquals("提质增效", bold.text)
    }

    @Test
    fun `表格结构完整且内容保真`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val table = doc.blocks.filterIsInstance<Block.Table>().single()
        assertEquals(4, table.rows.size)
        table.rows.forEach { assertEquals(4, it.size) }

        val header = table.rows[0].map { it.joinToString("") { r -> r.text } }
        assertEquals(listOf("序号", "任务内容", "责任单位", "完成时限"), header)
        assertEquals("公文格式标准化改造", table.rows[1][1].joinToString("") { it.text })
    }

    @Test
    fun `反向 Markdown 保留标题与表格`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val md = doc.toMarkdown()
        assertTrue(md.contains("关于加强办公自动化建设的通知"))
        assertTrue(md.contains("提质增效"))
        assertTrue(md.contains("序号"))
        assertTrue(md.contains("公文格式标准化改造"))
    }

    @Test
    fun `生成的 docx 非空`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val bytes = doc.toDocx()
        assertTrue(bytes.isNotEmpty())
        // OOXML 是 zip 包，魔数为 PK
        assertEquals('P'.code.toByte(), bytes[0])
        assertEquals('K'.code.toByte(), bytes[1])
    }

    @Test
    fun `反向 Markdown 完整还原标题层级与顶格标记`() {
        val doc = MdToGongwen.convert(SAMPLE, options)
        val md = doc.toMarkdown()
        assertTrue("一级标题", md.lines().any { it == "# 关于加强办公自动化建设的通知" })
        assertTrue("二级标题", md.lines().any { it == "## 一、总体要求" })
        assertTrue("三级标题", md.lines().any { it == "### （一）明确责任分工" })
        assertTrue("四级标题", md.lines().any { it == "#### 1. 建立工作台账" })
        assertTrue("顶格行", md.lines().any { it == "ll 各处室、各直属单位：" })
    }

    @Test
    fun `回写后再转换幂等_标题层级不丢失`() {
        val doc1 = MdToGongwen.convert(SAMPLE, options)
        val md2 = doc1.toMarkdown()
        val doc2 = MdToGongwen.convert(md2, options)
        // 标题仍是主标题字体字号与居中，未降级为正文
        val title = doc2.blocks[0] as Block.Para
        assertEquals(Align.CENTER, title.props.align)
        assertEquals(options.mainTitleFont, title.runs[0].font)
        assertEquals(options.mainTitleSizePt, title.runs[0].sizePt, 0.001)
        // 二级标题仍用黑体
        val h2 = doc2.blocks.filterIsInstance<Block.Para>()
            .first { it.runs.joinToString("") { r -> r.text } == "一、总体要求" }
        assertEquals(GovDocSpec.GB_STANDARD.level2TitleFont, h2.runs[0].font)
    }

    @Test
    fun `就地编辑回写保留标题标记`() {
        // 模拟：转换 → 就地改标题文字 → 反导 → 再转换，标记仍在
        val doc = MdToGongwen.convert(SAMPLE, options)
        val titleBlock = doc.blocks[0] as Block.Para
        val edited = doc.copy(blocks = doc.blocks.mapIndexed { idx, b ->
            if (idx == 0) titleBlock.copy(runs = listOf(titleBlock.runs[0].copy(text = "修改后的标题"))) else b
        })
        val md = edited.toMarkdown()
        assertTrue(md.lines().any { it == "# 修改后的标题" })
        val re = MdToGongwen.convert(md, options)
        assertEquals(Align.CENTER, (re.blocks[0] as Block.Para).props.align)
    }

    @Test
    fun `删除线解析为strike_run_图片转占位文字`() {
        val md = """
            # 测试
            这是 ~~删除内容~~ 和 `行内代码` 与 [链接文字](http://x.com)。
            ![示意图](http://x.com/a.png)
        """.trimIndent()
        val doc = MdToGongwen.convert(md, options)
        val allRuns = doc.blocks.flatMap { b -> if (b is Block.Para) b.runs else emptyList() }
        val joined = allRuns.joinToString("") { it.text }
        assertTrue("删除线run", allRuns.any { it.text == "删除内容" && it.strike })
        assertTrue("链接保留文字", joined.contains("链接文字") && !joined.contains("http"))
        assertTrue("行内代码保留文字", joined.contains("行内代码"))
        assertTrue("图片转占位", joined.contains("[图片]"))
    }

    @Test
    fun `无序列表转为项目符号且不吞内容`() {
        val md = """
            - 第一项
            - 第二项
            * 第三项
        """.trimIndent()
        val doc = MdToGongwen.convert(md, options)
        val paras = doc.blocks.filterIsInstance<Block.Para>()
            .map { it.runs.joinToString("") { r -> r.text } }
        assertTrue(paras.any { it.contains("• 第一项") })
        assertTrue(paras.any { it.contains("• 第二项") })
        assertTrue(paras.any { it.contains("• 第三项") })
    }

    @Test
    fun `五六六级标题不丢失内容`() {
        val md = """
            ##### 五级标题
            ###### 六级标题
        """.trimIndent()
        val doc = MdToGongwen.convert(md, MdToGongwen.Options(spec = GovDocSpec.GB_STANDARD, autoDetectFormat = false))
        val texts = doc.blocks.filterIsInstance<Block.Para>()
            .map { it.runs.joinToString("") { r -> r.text } }
        assertTrue(texts.contains("五级标题"))
        assertTrue(texts.contains("六级标题"))
    }
}