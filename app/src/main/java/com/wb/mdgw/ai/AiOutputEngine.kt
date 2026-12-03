package com.wb.mdgw.ai

import com.wb.mdgw.MdToGongwen

/**
 * AI 回复输出引擎（纯 JVM，可单测）。
 *
 * 三态输出：
 *  - PLAIN：原文纯文本
 *  - MARKDOWN：Markdown 源码（可复制）
 *  - RICH：渲染后的富文本 HTML（含标题/列表/表格/代码/加粗/引用）
 * 导出：Markdown 源码 / HTML / Word（复用 MdToGongwen → DocxWriter 生成规范公文）。
 */
object AiOutputEngine {

    enum class Format(val id: String, val label: String) {
        PLAIN("plain", "纯文本"),
        MARKDOWN("markdown", "Markdown"),
        RICH("rich", "富文本");

        companion object {
            fun fromId(id: String?): Format = entries.firstOrNull { it.id == id } ?: PLAIN
        }
    }

    /** 按格式返回要显示给用户的文本（RICH 时返回 HTML，由 WebView 渲染） */
    fun render(content: String, format: Format): String = when (format) {
        Format.PLAIN -> plainText(content)
        Format.MARKDOWN -> content
        Format.RICH -> markdownToHtml(content)
    }

    /** 去掉 Markdown 标记，得到可读纯文本（对话默认仍显示原文，这里供复制用） */
    fun plainText(markdown: String): String {
        val sb = StringBuilder()
        var inFence = false
        for (line in markdown.replace("\r\n", "\n").split("\n")) {
            if (line.trimStart().startsWith("```")) { inFence = !inFence; continue }
            var t = line
            if (!inFence) {
                t = t.replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^\\s*[-*+]\\s+"), "· ")
                    .replace(Regex("^\\s*\\d+\\.\\s+"), "")
                    .replace(Regex("^\\s*>\\s*"), "")
                    .replace("**", "").replace("__", "")
            }
            sb.append(t).append('\n')
        }
        return sb.toString().trimEnd()
    }

    /** Markdown → 富文本 HTML（WebView 用，内联样式，无外部依赖） */
    fun markdownToHtml(markdown: String): String {
        val body = StringBuilder()
        var inFence = false
        var inList = false
        var fenceLang = ""
        for (raw in markdown.replace("\r\n", "\n").split("\n")) {
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) {
                if (inFence) {
                    body.append("</code></pre>")
                    inFence = false
                } else {
                    if (inList) { body.append("</ul>"); inList = false }
                    fenceLang = line.trim().removePrefix("```")
                    body.append("<pre><code class=\"lang-${esc(fenceLang)}\">")
                    inFence = true
                }
                continue
            }
            if (inFence) {
                body.append(esc(line)).append('\n')
                continue
            }
            when {
                isHorizontalRule(line) -> {
                    if (inList) { body.append("</ul>"); inList = false }
                    body.append("<hr/>")
                }
                line.isBlank() -> {
                    if (inList) { body.append("</ul>"); inList = false }
                }
                else -> {
                    val heading = Regex("^(#{1,6})\\s+(.*)$").find(line)
                    val bullet = Regex("^\\s*[-*+]\\s+(.*)$").find(line)
                    val numbered = Regex("^\\s*\\d+\\.\\s+(.*)$").find(line)
                    val quote = Regex("^\\s*>\\s+(.*)$").find(line)
                    when {
                        heading != null -> {
                            if (inList) { body.append("</ul>"); inList = false }
                            val level = heading.groupValues[1].length.coerceAtMost(4)
                            body.append("<h$level>").append(inline(heading.groupValues[2])).append("</h$level>")
                        }
                        bullet != null || numbered != null -> {
                            if (!inList) { body.append("<ul>"); inList = true }
                            val text = (bullet ?: numbered!!).groupValues[1]
                            body.append("<li>").append(inline(text)).append("</li>")
                        }
                        quote != null -> {
                            if (inList) { body.append("</ul>"); inList = false }
                            body.append("<blockquote>").append(inline(quote.groupValues[1])).append("</blockquote>")
                        }
                        isTableLine(line) -> {
                            if (inList) { body.append("</ul>"); inList = false }
                            body.append("<div class=\"table-row\">").append(inline(line)).append("</div>")
                        }
                        else -> {
                            if (inList) { body.append("</ul>"); inList = false }
                            body.append("<p>").append(inline(line)).append("</p>")
                        }
                    }
                }
            }
        }
        if (inFence) body.append("</code></pre>")
        if (inList) body.append("</ul>")
        return HTML_HEAD + body.toString() + HTML_TAIL
    }

    private fun isTableLine(line: String): Boolean =
        line.contains("|") && line.trim().let { it.startsWith("|") || it.endsWith("|") }

    /** Markdown 水平分割线：--- / *** / ___ （3 个及以上同类字符，允许中间空格） */
    private fun isHorizontalRule(line: String): Boolean {
        val t = line.trim()
        if (t.length < 3) return false
        return t.all { it == '-' } || t.all { it == '*' } || t.all { it == '_' }
    }

    /** 行内格式：**加粗** / *斜体* / `代码` / [文字](url)
     *  另将核验提示 [请点开工具箱'法律查询'核对条文原文] 渲染为弱化标签，避免方括号原文突兀。 */
    private fun inline(text: String): String {
        var s = esc(text)
        // 核验提示优先处理，转成小字标签（转义后的单引号为 &#39;）
        s = Regex("\\[请点开工具箱[^\\]]*核对条文原文\\]").replace(s) {
            "<span class=\"verify-tip\">⚖️ 请核对条文原文</span>"
        }
        s = Regex("`([^`]+)`").replace(s) { "<code>${it.groupValues[1]}</code>" }
        s = Regex("\\*\\*([^*]+)\\*\\*").replace(s) { "<strong>${it.groupValues[1]}</strong>" }
        s = Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)").replace(s) { "<em>${it.groupValues[1]}</em>" }
        s = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)").replace(s) { "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>" }
        return s
    }

    private fun esc(s: String): String = buildString(s.length + 16) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    /** Markdown → Word .docx 字节：复用公文引擎，保证版式与 Word 模块一致（默认排版） */
    fun markdownToDocx(markdown: String): ByteArray = markdownToDocx(markdown, MdToGongwen.Options())

    /**
     * Markdown → Word .docx 字节，使用指定的排版配置。
     * 供用户自定义排版方案使用：Word 页选好的方案，AI 助手导出时复用同一套。
     */
    fun markdownToDocx(markdown: String, options: MdToGongwen.Options): ByteArray {
        val gov = MdToGongwen.convert(markdown, options)
        return gov.toDocx()
    }

    /** Markdown → HTML 源码（供导出 .html 文件） */
    fun markdownToHtmlFile(markdown: String, title: String = "AI 回复"): String =
        "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>${esc(title)}</title></head><body>${markdownToHtml(markdown)}</body></html>"

    private const val HTML_HEAD = """
<style>
body{margin:0;padding:12px 2px;font-family:-apple-system,BlinkMacSystemFont,"Noto Sans CJK SC",sans-serif;color:#2A2622;font-size:15px;line-height:1.62;word-break:break-word}
h1,h2,h3,h4{color:#2A2622;margin:0 0 6px;padding-top:12px;line-height:1.35}
h1{font-size:20px}h2{font-size:17px}h3{font-size:16px}h4{font-size:15px}
p{margin:6px 0}
ul{margin:6px 0;padding-left:22px}
li{margin:3px 0}
hr{border:0;border-top:1px solid #E6E0D6;margin:12px 0}
.verify-tip{display:inline-block;font-size:11px;color:#9A6B3F;background:#FBF3E6;border:1px solid #EADCC4;border-radius:8px;padding:1px 6px;margin:0 2px;line-height:1.4;white-space:nowrap}
blockquote{margin:8px 0;padding:8px 12px;border-left:3px solid #B03A2E;background:#FDF6E8;color:#6B5B45}
pre{background:#F4F4F5;border-radius:8px;padding:12px;overflow-x:auto;font-size:13px;line-height:1.5}
code{font-family:monospace;background:#F4F4F5;padding:1px 4px;border-radius:4px}
pre code{background:transparent;padding:0}
strong{font-weight:700}
a{color:#B03A2E}
.table-row{font-family:monospace;font-size:13px;padding:2px 0;border-bottom:1px solid #EEE}
</style>
"""
    private const val HTML_TAIL = ""
}
