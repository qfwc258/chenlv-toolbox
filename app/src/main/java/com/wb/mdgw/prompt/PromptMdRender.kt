package com.wb.mdgw.prompt

import com.wb.mdgw.pptx.BlockType
import com.wb.mdgw.pptx.InlineFragment
import com.wb.mdgw.pptx.MdAstParser
import com.wb.mdgw.pptx.MdBlock

/**
 * 提示词预览用的 Markdown → 富文本「行」渲染器（纯 JVM，零 Android/Compose 依赖，可单测）。
 *
 * 复用 [MdAstParser] 的 AST（与 PPT/公众号同源，零歧义），把块级结构摊平成
 * 一串带样式的 [RenderLine]，供 Compose 侧直接转 AnnotatedString 显示。
 * 复制仍走原始 Markdown 源文本，本渲染器只影响「看」，不改变存储与复制内容。
 *
 * 支持的样式：标题（H1~H6 分级）、正文、引用、有序/无序列表（含嵌套缩进）、
 * 代码块、分割线、行内加粗/斜体/删除线/行内代码/链接、GFM 表格（按行摊平）。
 */
object PromptMdRender {

    /** 一行富文本：文本片段 + 行级样式（缩进/类型） */
    data class RenderLine(
        val spans: List<Span>,
        val kind: Kind = Kind.BODY,
        val indent: Int = 0
    ) {
        val text: String get() = spans.joinToString("") { it.text }
    }

    /** 行内样式片段（与 InlineFragment 一一对应） */
    data class Span(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val code: Boolean = false,
        val link: String? = null
    )

    enum class Kind { H1, H2, H3, H4, H5, H6, BODY, QUOTE, CODE, LIST, DIVIDER, TABLE }

    /** 把 Markdown 源文本渲染为行列表；空内容返回空列表。解析异常时降级为逐行纯文本。 */
    fun render(markdown: String): List<RenderLine> {
        if (markdown.isEmpty()) return emptyList()
        return runCatching { flatten(MdAstParser.parse(markdown).blocks) }
            .getOrElse { markdown.lines().map { RenderLine(listOf(Span(it))) } }
    }

    private fun flatten(blocks: List<MdBlock>): List<RenderLine> {
        val out = mutableListOf<RenderLine>()
        blocks.forEach { block ->
            when (block) {
                is MdBlock.TextBlock -> out += textBlock(block)
                is MdBlock.ListBlock -> out += listBlock(block)
                is MdBlock.TableBlock -> out += tableBlock(block)
                is MdBlock.ForcedBreak -> out += RenderLine(listOf(Span("────────")), Kind.DIVIDER)
            }
        }
        return out
    }

    private fun textBlock(b: MdBlock.TextBlock): RenderLine {
        val kind = when (b.type) {
            BlockType.H1 -> Kind.H1
            BlockType.H2 -> Kind.H2
            BlockType.H3 -> Kind.H3
            BlockType.H4 -> Kind.H4
            BlockType.H5 -> Kind.H5
            BlockType.H6 -> Kind.H6
            BlockType.QUOTE -> Kind.QUOTE
            BlockType.CODE -> Kind.CODE
            BlockType.DIVIDER -> Kind.DIVIDER
            else -> Kind.BODY
        }
        // 代码块 raw 按行拆，每行独立成行以保留换行
        if (b.type == BlockType.CODE) {
            return RenderLine(listOf(Span(b.raw)), Kind.CODE)
        }
        return RenderLine(toSpans(b.fragments), kind)
    }

    private fun listBlock(b: MdBlock.ListBlock): List<RenderLine> {
        if (b.items.isEmpty()) return emptyList()
        var number = b.listStart + 1
        return b.items.map { item ->
            val prefix = if (b.type == BlockType.ORDERED_LIST) {
                "${number++}. "
            } else {
                "• "
            }
            val spans = buildList {
                add(Span(prefix))
                addAll(toSpans(item.fragments))
            }
            RenderLine(spans, Kind.LIST, item.indent)
        }
    }

    private fun tableBlock(b: MdBlock.TableBlock): List<RenderLine> {
        val out = mutableListOf<RenderLine>()
        fun row(cells: List<List<InlineFragment>>) {
            val spans = buildList {
                cells.forEachIndexed { i, cell ->
                    if (i > 0) add(Span("  │  "))
                    addAll(toSpans(cell))
                }
            }
            out += RenderLine(spans, Kind.TABLE)
        }
        if (b.header.isNotEmpty()) row(b.header)
        b.rows.forEach { row(it) }
        return out
    }

    private fun toSpans(frags: List<InlineFragment>): List<Span> =
        frags.filter { it.text.isNotEmpty() }.map { f ->
            Span(
                text = f.text,
                bold = f.bold,
                italic = f.italic,
                strike = f.strike,
                code = f.code,
                link = f.link
            )
        }
}
