package com.wb.mdgw

import android.util.Log
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 预览适配模式：
 * - [FIT_WIDTH]：适应手机（默认）。字号按原文真实 pt 显示、纸页按屏宽流式重排，
 *   页边距按原文「边距/页宽」比例缩放，双指仍可放大看细节；解决 A4 整页 zoom≈0.46
 *   后手机上字小到看不清的问题。
 * - [PRINT]：原版打印。按文档真实纸张物理尺寸渲染，整体等比缩放到视口宽并模拟分页，
 *   所见即 WPS / Word 的打印版面。
 */
enum class PreviewFitMode { FIT_WIDTH, PRINT }

/**
 * 公文模型 → HTML 高保真预览转换器。
 *
 * 渲染以 [GovDoc] 为唯一真源：打开 Word 时 [DocxReader] 已按 OOXML 优先级
 * （docDefaults < 段落样式 basedOn 链 < 字符样式 < 直接格式）合并了 styles.xml 的
 * 字体 / 字号 / 粗斜体 / 下划线 / 颜色，并解析了段落边框、制表位、缩进与行距，
 * 因此这里的 CSS 能完整还原真实 Word / WPS 文档的样式层，而不会被样式继承坑到。
 *
 * 当提供 [originalDocx] 时，再叠加原文件 `document.xml` 中的**版式细节**
 * （原纸张与页边距 sectPr、表格 tblGrid/tcW/tblBorders/tcBorders/底纹/合并边框），
 * 使表格列宽与框线尽量贴近原版，同时保持 `data-block / data-row / data-col /
 * data-run` 索引与 [GovDoc] 严格一致——点击就地编辑、导出原位写回全部不受影响。
 *
 * 生成的 HTML 结构：
 *   - 每个正文 <w:p> → <p data-block="N" onclick="editBridge.startEdit(N,-1,-1)">
 *   - 每个表格 <w:tbl> → <table data-block="N">，单元格 <td data-row data-col onclick="...">
 *   - 每个 run → <span data-run="N">，点击编辑后可用 [applyEditsScript] 局部刷新文本，
 *     不重载页面、不丢滚动位置、不破坏 CSS 格式。
 */
object DocxHtml {

    private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val TAG = "DocxHtml"
    private const val TWIPS_PER_CM = 566.929133858

    /**
     * 将原始 .docx 字节转为可在 WebView 中渲染的完整 HTML 页面。
     * 保留兼容入口；内部复用 [govDocToHtml] 的同一套高保真管线。
     */
    @JvmOverloads
    fun toHtml(
        docxBytes: ByteArray,
        page: PageSetup,
        fitMode: PreviewFitMode = PreviewFitMode.FIT_WIDTH
    ): String = runCatching {
        val doc = DocxReader.read(docxBytes).copy(page = page)
        govDocToHtml(doc, docxBytes, fitMode)
    }.getOrElse { e ->
        Log.w(TAG, "toHtml: 解析失败，返回空白页", e)
        blankHtml()
    }

    /**
     * 将 [GovDoc] 模型转为 HTML 页面。
     *
     * @param doc           公文模型（样式层已由 DocxReader 合并）
     * @param originalDocx  可选的原始 Word 字节，用于补充原纸张 / 表格版式细节
     * @param fitMode       预览适配方式，默认适应手机屏宽
     */
    @JvmOverloads
    fun govDocToHtml(
        doc: GovDoc,
        originalDocx: ByteArray? = null,
        fitMode: PreviewFitMode = PreviewFitMode.FIT_WIDTH
    ): String {
        val page = previewPage(originalDocx, doc.page)
        val tableLayouts = if (originalDocx != null) readTableLayouts(originalDocx) else emptyMap()
        val contentWidthPt = (page.widthCm - page.leftCm - page.rightCm) / 2.54 * 72.0
        val bodyHtml = buildGovDocBody(doc, page, contentWidthPt, tableLayouts)

        return buildString {
            append(htmlHead(page, showPageNumber = doc.pageNumber, fitMode = fitMode))
            if (fitMode == PreviewFitMode.PRINT) {
                // 原版打印：隐藏内容源用于测量高度后按纸页高度分页
                append("<div class='content-source'>")
                append(bodyHtml)
                append("</div>")
            } else {
                append("<div class='page'>")
                append(bodyHtml)
                append("</div>")
            }
            append("</body></html>")
        }
    }

    /**
     * 编辑写回 [GovDoc] 后，生成只更新文字内容的 JS 补丁。
     * 通过 `data-block / data-run` 定位 DOM，保留全部内联 CSS 与页面滚动位置，
     * 避免整页重载导致的闪烁、缩放重置与光标丢失。
     */
    fun applyEditsScript(doc: GovDoc): String = buildString {
        append("(function(){var P={};var T={};")
        doc.blocks.forEachIndexed { idx, b ->
            when (b) {
                is Block.Para ->
                    append("P[").append(idx).append("]=[").append(jsArray(b.runs.map { it.text })).append("];")
                is Block.Table -> {
                    append("T[").append(idx).append("]={")
                    b.rows.forEachIndexed { r, row ->
                        row.forEachIndexed { c, cell ->
                            append("\"").append(r).append(",").append(c).append("\":[")
                                .append(jsArray(cell.map { it.text })).append("],")
                        }
                    }
                    append("};")
                }
            }
        }
        // 同一 run 可能因 \t 拆分出多个 span[data-run]，按 data-run 分组回填
        append("function put(el,arr){if(!arr)return;var s=el.querySelectorAll('span[data-run]');")
        append("var g={};for(var i=0;i<s.length;i++){var k=s[i].getAttribute('data-run');")
        append("(g[k]=g[k]||[]).push(s[i]);}for(var k in g){var parts=(arr[+k]||'').split('\\t');")
        append("var a=g[k];for(var j=0;j<a.length;j++){var v=parts[j]!==undefined?parts[j]:'';")
        // 与首次渲染一致：下划线 span 中的半角空格转不可断行空格，防止编辑后填空线消失
        append("if((a[j].style.textDecoration||'').indexOf('underline')>=0)v=v.replace(/ /g,'\\u00A0');")
        append("a[j].textContent=v;}}}")
        append("var ps=document.querySelectorAll('p[data-block]');")
        append("for(var i=0;i<ps.length;i++){var e=ps[i];if(e.closest('td'))continue;put(e,P[e.getAttribute('data-block')]);}")
        append("var tds=document.querySelectorAll('td[data-block]');")
        append("for(var j=0;j<tds.length;j++){var c=tds[j];var t=T[c.getAttribute('data-block')];")
        append("if(t)put(c,t[c.getAttribute('data-row')+','+c.getAttribute('data-col')]);}")
        append("})();")
    }

    private fun jsArray(items: List<String>): String =
        items.joinToString(",") { "'${escapeJs(it)}'" }

    private fun escapeJs(s: String): String = s
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("<", "\\u003c")
        .replace(">", "\\u003e")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

    // ========== 页面参数：优先取原 Word sectPr，保证预览边距与 WPS 一致 ==========

    private data class DocPage(
        val widthCm: Double, val heightCm: Double,
        val leftCm: Double, val rightCm: Double,
        val topCm: Double, val bottomCm: Double
    ) {
        fun toPageSetup() = PageSetup(widthCm, heightCm, topCm, bottomCm, leftCm, rightCm)
    }

    /** 从原始 docx 的 sectPr 读取真实纸张与页边距；缺失或异常时沿用公文模型页设置 */
    private fun previewPage(originalDocx: ByteArray?, fallback: PageSetup): DocPage {
        if (originalDocx == null) return DocPage(
            fallback.widthCm, fallback.heightCm,
            fallback.leftCm, fallback.rightCm, fallback.topCm, fallback.bottomCm
        )
        val docXml = readZipEntry(originalDocx, "word/document.xml") ?: return fallback.toDocPage()
        val sectPr = runCatching {
            val dom = parseDom(docXml)
            val body = dom.documentElement.childElements().firstOrNull { it.local() == "body" }
            body?.childElements()?.firstOrNull { it.local() == "sectPr" }
        }.getOrNull() ?: return fallback.toDocPage()
        val pgSz = sectPr.child("w:pgSz")
        val pgMar = sectPr.child("w:pgMar")
        val w = pgSz?.attr("w:w")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        val h = pgSz?.attr("w:h")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        val l = pgMar?.attr("w:left")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        val r = pgMar?.attr("w:right")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        val t = pgMar?.attr("w:top")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        val b = pgMar?.attr("w:bottom")?.toDoubleOrNull()?.div(TWIPS_PER_CM)
        return DocPage(
            widthCm = if (w != null && w in 5.0..60.0) w else fallback.widthCm,
            heightCm = if (h != null && h in 5.0..60.0) h else fallback.heightCm,
            leftCm = if (l != null && l in 0.0..15.0) l else fallback.leftCm,
            rightCm = if (r != null && r in 0.0..15.0) r else fallback.rightCm,
            topCm = if (t != null && t in 0.0..15.0) t else fallback.topCm,
            bottomCm = if (b != null && b in 0.0..15.0) b else fallback.bottomCm
        )
    }

    private fun PageSetup.toDocPage() = DocPage(widthCm, heightCm, leftCm, rightCm, topCm, bottomCm)

    private fun readZipEntry(bytes: ByteArray, suffix: String): ByteArray? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name.lowercase().endsWith(suffix)) return zis.readBytes()
                e = zis.nextEntry
            }
        }
        return null
    }

    // ========== CSS 头与页面脚本 ==========

    private fun htmlHead(page: DocPage, showPageNumber: Boolean, fitMode: PreviewFitMode): String = buildString {
        val pageW = (page.widthCm / 2.54 * 96.0).toInt()
        val pageH = (page.heightCm / 2.54 * 96.0).toInt()
        val lPad = (page.leftCm / 2.54 * 96.0).toInt()
        val rPad = (page.rightCm / 2.54 * 96.0).toInt()
        val tPad = (page.topCm / 2.54 * 96.0).toInt()
        val bPad = (page.bottomCm / 2.54 * 96.0).toInt()
        // 适应手机：把物理页边距换算成「占页宽百分比」的 vw，并设上限为原始 px。
        // 这样边距与纸张同比例缩放，且不受用户双指缩放影响（vw 基于 layout viewport）。
        fun vw(px: Int) = "%.2f".format(px.toDouble() / pageW * 100.0)
        val fitPadding = "min(${vw(tPad)}vw,${tPad}px) min(${vw(rPad)}vw,${rPad}px) " +
            "min(${vw(bPad)}vw,${bPad}px) min(${vw(lPad)}vw,${lPad}px)"

        append("<!DOCTYPE html><html><head><meta charset='utf-8'>")
        append("<meta name='viewport' content='width=device-width,initial-scale=1.0,maximum-scale=4.0,user-scalable=yes'>")
        append("<style>")
        append("*{box-sizing:border-box;margin:0;padding:0;}")
        append("body{background:#E8E8E8;font-family:'Noto Serif CJK SC','Source Han Serif SC','Songti SC','宋体',SimSun,serif;")
        // 禁止 WebKit 跳过空白/字形上的下划线，并贴近 Word/WPS 的下划线位置
        append("-webkit-text-size-adjust:100%;text-decoration-skip:none;-webkit-text-decoration-skip:none;")
        append("text-underline-offset:0.12em;}")
        if (fitMode == PreviewFitMode.FIT_WIDTH) {
            append(".page{background:white;width:100%;max-width:${pageW}px;min-height:100vh;margin:0 auto;")
            // 先给老 WebView 一个可识别的物理边距兜底，再以 min(vw,px) 覆盖为等比缩放边距
            append("padding:${tPad}px ${rPad}px ${bPad}px ${lPad}px;")
            append("padding:${fitPadding};font-family:'Noto Serif CJK SC','Source Han Serif SC','Songti SC','宋体',SimSun,serif;")
            append("line-height:1.6;font-size:12pt;color:#000;text-align:justify;text-justify:inter-ideograph;")
            append("overflow-wrap:break-word;word-break:break-word;}")
        } else {
            append(".page{background:white;width:${pageW}px;min-height:${pageH}px;margin:0 auto 16px auto;")
            append("padding:${tPad}px ${rPad}px ${bPad}px ${lPad}px;")
            append("box-shadow:0 4px 20px rgba(0,0,0,0.18);font-family:'Noto Serif CJK SC','Source Han Serif SC','Songti SC','宋体',SimSun,serif;")
            append("line-height:1.6;font-size:12pt;color:#000;text-align:justify;text-justify:inter-ideograph;}")
            append(".page-number{position:absolute;bottom:${bPad / 2}px;left:0;right:0;text-align:center;font-size:10pt;color:#666;}")
            append(".content-source{position:absolute;left:-9999px;top:-9999px;width:${pageW}px;visibility:hidden;}")
        }
        // pre-wrap 保留连续半角空格：Word/WPS 的填空下划线通常由「w:u + 多个空格」构成，
        // 旧版 pre-line 会把连续空格折叠成 1 个，导致下划线几乎不可见。
        append(".doc-para{margin:0;padding:0;white-space:pre-wrap;overflow-wrap:break-word;}")
        append(".doc-para-flex{display:flex;flex-wrap:nowrap;align-items:flex-end;width:100%;white-space:normal;}")
        append(".doc-para-flex>span{flex:0 0 auto;white-space:pre-wrap;}")
        append(".doc-leader{display:inline-block;height:1.1em;border-bottom:1pt solid #000;margin:0 2px;}")
        append(".doc-table{width:100%;border-collapse:collapse;margin:6pt 0;table-layout:fixed;}")
        append(".doc-table td{padding:4pt 6pt;vertical-align:middle;text-align:center;white-space:pre-wrap;overflow-wrap:break-word;}")
        append("</style></head><body>")

        if (fitMode == PreviewFitMode.PRINT) {
            // 原版打印：按物理页宽整体等比缩放到视口宽 + 按纸页高度模拟分页
            append("<script>")
            append("(function(){var pw=${pageW};function fit(){var w=window.visualViewport?window.visualViewport.width:window.innerWidth;")
            append("var z=w/pw;if(z>1)z=1;var pages=document.querySelectorAll('.page');")
            append("for(var i=0;i<pages.length;i++)pages[i].style.zoom=z;}")
            append("window.addEventListener?addEventListener('load',fit):0;")
            append("window.addEventListener('resize',fit);")
            append("window.addEventListener('orientationchange',fit);")
            append("window.addEventListener('load',function(){")
            append("var source=document.querySelector('.content-source');")
            append("if(!source)return;")
            append("var pageH=${pageH};var tPad=${tPad};var bPad=${bPad};")
            append("var contentH=pageH-tPad-bPad-30;")
            append("var children=[];")
            append("for(var i=0;i<source.children.length;i++)children.push(source.children[i]);")
            append("if(children.length===0)return;")
            append("var pages=[];var currentPage=[];var currentH=0;")
            append("for(var i=0;i<children.length;i++){")
            append(" var el=children[i];")
            append(" var h=el.offsetHeight||el.getBoundingClientRect().height||20;")
            append(" if(currentH+h>contentH && currentPage.length>0){")
            append("   pages.push(currentPage);currentPage=[];currentH=0;")
            append(" }")
            append(" currentPage.push(el);currentH+=h;")
            append("}")
            append("if(currentPage.length>0)pages.push(currentPage);")
            append("source.remove();")
            append("var body=document.body;")
            append("for(var p=0;p<pages.length;p++){")
            append(" var pageDiv=document.createElement('div');")
            append(" pageDiv.className='page';")
            append(" for(var j=0;j<pages[p].length;j++)pageDiv.appendChild(pages[p][j]);")
            if (showPageNumber) {
                append(" var numDiv=document.createElement('div');")
                append(" numDiv.className='page-number';")
                append(" numDiv.textContent=(p+1);")
                append(" pageDiv.appendChild(numDiv);")
            }
            append(" body.appendChild(pageDiv);")
            append("}")
            append("fit();")
            append("});")
            append("})();</script>")
        }
    }

    private fun blankHtml(msg: String = ""): String = buildString {
        append("<!DOCTYPE html><html><head><meta charset='utf-8'>")
        append("<meta name='viewport' content='width=device-width,initial-scale=1.0'>")
        append("<style>body{background:#E8E8E8;font-family:serif;padding:24px;}")
        append(".page{background:white;max-width:100%;margin:0 auto;padding:32px;box-shadow:0 2px 12px rgba(0,0,0,0.12);min-height:80vh;}")
        append(".empty{color:#999;font-size:14px;text-align:center;padding:60px 0;}</style>")
        append("</head><body><div class='page'><div class='empty'>")
        append(msg.ifBlank { "（空文档）" })
        append("</div></div></body></html>")
    }

    // ========== GovDoc → HTML ==========

    private fun buildGovDocBody(
        doc: GovDoc,
        page: DocPage,
        contentWidthPt: Double,
        tableLayouts: Map<Int, TableLayout>
    ): String = buildString {
        doc.blocks.forEachIndexed { idx, b ->
            when (b) {
                is Block.Para -> append(paraToHtml(b, idx, page, contentWidthPt))
                is Block.Table -> append(tableToHtml(b, idx, tableLayouts[idx], contentWidthPt))
            }
        }
    }

    private fun paraToHtml(
        b: Block.Para,
        idx: Int,
        page: DocPage,
        contentWidthPt: Double
    ): String {
        val styles = mutableListOf<String>()
        val align = when (b.props.align) {
            Align.CENTER -> "center"
            Align.RIGHT -> "right"
            Align.BOTH -> "justify"
            else -> "left"
        }
        styles += "text-align:$align"
        val szForInd = b.runs.firstOrNull { it.sizePt > 0 }?.sizePt ?: 16.0
        if (b.props.firstLineIndentPt > 0)
            styles += "text-indent:${"%.2f".format(b.props.firstLineIndentPt)}pt"
        // 左右缩进沿用字符单位 → pt 换算，保证与 GovDoc 编辑 / 导出同一理解
        if (b.props.leftIndentChars > 0)
            styles += "padding-left:${"%.2f".format(b.props.leftIndentChars / 100.0 * szForInd)}pt"
        if (b.props.rightIndentChars > 0)
            styles += "padding-right:${"%.2f".format(b.props.rightIndentChars / 100.0 * szForInd)}pt"
        if (b.props.lineSpacingPt > 0)
            styles += "line-height:${"%.2f".format(b.props.lineSpacingPt)}pt"
        if (b.props.spaceBeforePt > 0)
            styles += "margin-top:${"%.2f".format(b.props.spaceBeforePt)}pt"
        if (b.props.spaceAfterPt > 0)
            styles += "margin-bottom:${"%.2f".format(b.props.spaceAfterPt)}pt"
        bordersToCss(b.props.borders)?.let { styles += it }
        // 有可见前导符制表位：用定位式前导线还原填空下划线 / 目录点线
        val visibleLeaderTabs = b.props.tabs
            .filter { it.leader.isNotBlank() && it.leader != "none" }
            .sortedBy { it.posPt }
        val useFlex = visibleLeaderTabs.isNotEmpty()
        val cls = if (useFlex) "doc-para doc-para-flex" else "doc-para"
        val styleStr = styles.joinToString(";")
        val onclick = " onclick=\"editBridge.startEdit($idx,-1,-1)\""

        if (b.runs.isEmpty()) {
            return "<p data-block='$idx' class='$cls' style='$styleStr'$onclick><br></p>"
        }
        val inner = if (useFlex) {
            val avail = contentWidthPt -
                (b.props.leftIndentChars / 100.0 * szForInd) -
                (b.props.rightIndentChars / 100.0 * szForInd)
            paraInnerWithTabs(b.runs, visibleLeaderTabs, avail, szForInd)
        } else {
            b.runs.joinToString("") { runToHtml(it) }
        }
        return "<p data-block='$idx' class='$cls' style='$styleStr'$onclick>$inner</p>"
    }

    /** 计算单个 run 的内联 style 属性（含前导空格），供整段渲染与制表位分段渲染复用 */
    private fun runStyleAttr(r: TextRun): String {
        val styles = mutableListOf<String>()
        // 外层 style 用单引号，字体名必须用双引号，否则 '宋体' 会提前截断 style 属性，
        // 导致同一 span 的 font-size / text-decoration:underline 等后续样式全部失效。
        if (r.font.isNotBlank()) styles += "font-family:\"${r.font.escapeHtml()}\",\"Noto Serif CJK SC\",\"SimSun\",serif"
        if (r.sizePt > 0) styles += "font-size:${"%.2f".format(r.sizePt)}pt"
        if (r.bold) styles += "font-weight:bold"
        if (r.italic) styles += "font-style:italic"
        val deco = mutableListOf<String>()
        if (r.underline) {
            val ds = underlineStyleKeyword(r.underlineStyle)
            deco += if (ds != null) "underline $ds" else "underline"
            // Word/WPS 下划线不会因空白折叠或字形墨迹而断开
            styles += "text-decoration-skip:none;-webkit-text-decoration-skip:none"
        }
        if (r.strike) deco += "line-through"
        if (deco.isNotEmpty()) styles += "text-decoration:${deco.joinToString(" ")}"
        r.color?.let { styles += "color:${it.escapeHtml()}" }
        r.highlight?.let { highlightColor(it)?.let { c -> styles += "background-color:$c" } }
        when (r.vertAlign) {
            "superscript" -> styles += "vertical-align:super;font-size:75%"
            "subscript" -> styles += "vertical-align:sub;font-size:75%"
        }
        r.border?.let { b ->
            if (b.value != "none" && b.value != "nil") {
                styles += "border:${"%.2f".format(b.szPt)}pt ${borderStyleKeyword(b.value)} ${b.color}"
                styles += "padding:0 2px"
            }
        }
        return if (styles.isNotEmpty()) " style='${styles.joinToString(";")}'" else ""
    }

    /**
     * 把 run 文本转为 HTML 片段。
     * 下划线 run 中的半角空格换成 `&nbsp;`：Word/WPS 的填空线常是「带下划线的连续空格」，
     * 普通空格在行尾或空白折叠规则下可能不绘制下划线，不可断行空格可稳定还原整条横线。
     */
    private fun runTextToHtml(r: TextRun, text: String = r.text): String {
        val escaped = text.escapeHtml()
        return if (r.underline) escaped.replace(" ", "&nbsp;") else escaped
    }

    private fun runToHtml(r: TextRun, runIndex: Int = -1): String =
        "<span${if (runIndex >= 0) " data-run='$runIndex'" else ""}${runStyleAttr(r)}>${runTextToHtml(r)}</span>"

    private fun underlineStyleKeyword(v: String?): String? = when (v) {
        "double", "wavyDouble" -> "double"
        "dash", "dashed", "dashLong", "dashDotHeavy", "dashDotDotHeavy" -> "dashed"
        "dotted", "dottedHeavy", "dotDash", "dotDotDash" -> "dotted"
        "wave" -> "wavy"
        else -> null
    }

    /** 段落边框 → CSS border-* */
    private fun bordersToCss(b: ParaBorders?): String? {
        if (b == null) return null
        val sb = StringBuilder()
        fun side(border: ParaBorder?, cssSide: String) {
            if (border == null || border.value == "none" || border.value == "nil") return
            if (sb.isNotEmpty()) sb.append(';')
            sb.append("border-$cssSide:${"%.2f".format(border.szPt)}pt ")
                .append(borderStyleKeyword(border.value)).append(' ').append(border.color)
        }
        side(b.top, "top"); side(b.bottom, "bottom"); side(b.left, "left"); side(b.right, "right")
        return sb.takeIf { it.isNotEmpty() }?.toString()
    }

    /**
     * 按真实制表位位置渲染前导线：每个 `\t` 对应一个宽度 = 目标 posPt - 已占宽度 的下划线 span，
     * 比「flex:1 撑满整行」更贴近 Word 的制表位定位。
     */
    private fun paraInnerWithTabs(
        runs: List<TextRun>,
        leaderTabs: List<TabStop>,
        contentWidthPt: Double,
        baseFontPt: Double
    ): String = buildString {
        var tabSeen = 0
        var usedPt = 0.0
        runs.forEachIndexed { ri, r ->
            val styleAttr = runStyleAttr(r)
            val parts = r.text.split("\t")
            parts.forEachIndexed { pi, seg ->
                if (pi > 0) {
                    val tab = leaderTabs.getOrNull(tabSeen) ?: leaderTabs.lastOrNull()
                    tabSeen++
                    val target = tab?.posPt ?: (usedPt + 60.0)
                    val width = (target - usedPt).coerceIn(18.0, maxOf(24.0, contentWidthPt - usedPt))
                    val ls = when (tab?.leader) {
                        "underline" -> "solid"
                        "dot", "middleDot" -> "dotted"
                        "dash" -> "dashed"
                        else -> "solid"
                    }
                    append("<span class='doc-leader' style='width:${"%.2f".format(width)}pt;border-bottom:1pt $ls #000;'></span>")
                    usedPt = target
                }
                if (seg.isNotEmpty()) {
                    append("<span data-run='$ri'$styleAttr>${runTextToHtml(r, seg)}</span>")
                    usedPt += estimateTextWidthPt(seg, if (r.sizePt > 0) r.sizePt else baseFontPt)
                }
            }
        }
    }

    /** 估算字符宽度（pt）：中文按全角、西文按 0.55 倍字号，用于定位制表位前导线 */
    private fun estimateTextWidthPt(text: String, sizePt: Double): Double {
        var em = 0.0
        for (ch in text) em += if (ch.code > 0x2E80) 1.0 else 0.55
        return em * sizePt
    }

    // ========== 表格：模型 + 原始 OOXML 版式叠加 ==========

    private data class CellBorder(val style: String, val widthPt: Double, val color: String) {
        fun css(side: String): String =
            "border-$side:${"%.2f".format(widthPt)}pt $style $color"
    }

    private data class CellLayout(
        val widthPt: Double,
        val gridSpan: Int = 1,
        val vMerge: String = "",
        val borders: Map<String, CellBorder> = emptyMap(),
        val shading: String? = null,
        val vAlign: String? = null,
        val padPt: Double? = null
    )

    private data class TableLayout(
        val colWidthsPt: List<Double>,
        val defaultBorders: Map<String, CellBorder>,
        val cells: Map<Pair<Int, Int>, CellLayout>
    )

    /** 从原始 document.xml 提取每个表格的版式，按 body 顶层块序号与 GovDoc.blocks 对齐 */
    private fun readTableLayouts(docx: ByteArray): Map<Int, TableLayout> {
        val docXml = readZipEntry(docx, "word/document.xml") ?: return emptyMap()
        val body = runCatching {
            parseDom(docXml).documentElement.childElements().firstOrNull { it.local() == "body" }
        }.getOrNull() ?: return emptyMap()
        val result = mutableMapOf<Int, TableLayout>()
        var blockIdx = 0
        for (child in body.childElements()) {
            when (child.local()) {
                "p" -> blockIdx++
                "tbl" -> {
                    readTableLayout(child)?.let { result[blockIdx] = it }
                    blockIdx++
                }
            }
        }
        return result
    }

    private fun readTableLayout(tbl: Element): TableLayout? {
        val tblPr = tbl.child("w:tblPr")
        val grid = tbl.child("w:tblGrid")?.childElements()
            ?.filter { it.local() == "gridCol" }
            ?.mapNotNull { it.attr("w:w")?.toDoubleOrNull()?.div(20.0) }
            .orEmpty()
        val trs = tbl.childElements().filter { it.local() == "tr" }
        val rows = trs.map { tr -> tr.childElements().filter { it.local() == "tc" } }
        val colCount = maxOf(grid.size, rows.maxOfOrNull { it.size } ?: 0)
        if (colCount == 0) return null

        val tblBorders = tblPr?.child("w:tblBorders")
        fun borderOf(el: Element?, fallbackWidth: Double = 1.0): CellBorder? {
            if (el == null) return null
            val v = el.attr("w:val").orEmpty()
            if (v.isBlank() || v == "none" || v == "nil") return CellBorder("none", 0.0, "transparent")
            val sz = el.attr("w:sz")?.toDoubleOrNull()?.div(8.0) ?: fallbackWidth
            val color = el.attr("w:color")?.let { if (it.isNotBlank() && it != "auto") "#$it" else "#000000" }
                ?: "#000000"
            return CellBorder(borderStyleKeyword(v), sz, color)
        }
        val outer = mapOf(
            "top" to borderOf(tblBorders?.child("w:top"), 1.5),
            "bottom" to borderOf(tblBorders?.child("w:bottom"), 1.5),
            "left" to borderOf(tblBorders?.child("w:left"), 1.5),
            "right" to borderOf(tblBorders?.child("w:right"), 1.5),
            "insideH" to borderOf(tblBorders?.child("w:insideH"), 1.0),
            "insideV" to borderOf(tblBorders?.child("w:insideV"), 1.0)
        )
        val fallbackBorder = CellBorder("solid", 1.0, "#000000")
        val defaultBorders = mapOf(
            "top" to (outer["top"] ?: fallbackBorder),
            "bottom" to (outer["bottom"] ?: fallbackBorder),
            "left" to (outer["left"] ?: fallbackBorder),
            "right" to (outer["right"] ?: fallbackBorder)
        )

        // 列宽：优先 tblGrid，缺失时从各行 tcW 估计
        val colWidths = MutableList(colCount) { 0.0 }
        for (i in 0 until colCount) colWidths[i] = grid.getOrNull(i) ?: 0.0
        if (colWidths.all { it <= 0.0 }) {
            rows.firstOrNull()?.forEachIndexed { ci, tc ->
                tc.child("w:tcPr")?.child("w:tcW")?.attr("w:w")?.toDoubleOrNull()?.div(20.0)
                    ?.let { if (ci < colCount) colWidths[ci] = it }
            }
        }
        if (colWidths.all { it <= 0.0 }) return null

        val cells = mutableMapOf<Pair<Int, Int>, CellLayout>()
        rows.forEachIndexed { ri, row ->
            row.forEachIndexed { ci, tc ->
                val tcPr = tc.child("w:tcPr")
                val tcBorders = tcPr?.child("w:tcBorders")
                val cellBorders = mutableMapOf<String, CellBorder>()
                for (side in listOf("top", "bottom", "left", "right")) {
                    val b = borderOf(tcBorders?.child("w:$side"))
                    if (b != null) cellBorders[side] = b
                }
                val span = tcPr?.child("w:gridSpan")?.attr("w:val")?.toIntOrNull()?.coerceIn(1, colCount) ?: 1
                val vMerge = tcPr?.child("w:vMerge")?.let { vm ->
                    val v = vm.attr("w:val").orEmpty()
                    if (v == "restart" || v.isEmpty()) "restart" else "continue"
                }.orEmpty()
                val width = (ci until (ci + span)).sumOf { colWidths.getOrNull(it) ?: 0.0 }
                val shd = tcPr?.child("w:shd")?.attr("w:fill")
                    ?.takeIf { it.isNotBlank() && it != "auto" }?.let { "#$it" }
                val vAlign = tcPr?.child("w:vAlign")?.attr("w:val")
                val pad = tcPr?.child("w:tcMar")?.let { mar ->
                    val top = mar.child("w:top")?.attr("w:w")?.toDoubleOrNull()?.div(20.0)
                    val left = mar.child("w:left")?.attr("w:w")?.toDoubleOrNull()?.div(20.0)
                    if (top != null || left != null) maxOf(top ?: 0.0, left ?: 0.0) else null
                }
                val base = mapOf(
                    "top" to if (ri == 0) (outer["top"] ?: fallbackBorder) else (outer["insideH"] ?: fallbackBorder),
                    "bottom" to if (ri == rows.lastIndex) (outer["bottom"] ?: fallbackBorder) else (outer["insideH"] ?: fallbackBorder),
                    "left" to if (ci == 0) (outer["left"] ?: fallbackBorder) else (outer["insideV"] ?: fallbackBorder),
                    "right" to if (ci + span >= colCount) (outer["right"] ?: fallbackBorder) else (outer["insideV"] ?: fallbackBorder)
                ) + cellBorders
                // 合并单元格的视觉线抑制：不改变 HTML 单元格数与 data-row/data-col，
                // 编辑写回仍按原始 tc 顺序定位，避免 colspan/rowspan 造成编辑索引错位。
                val effectiveBorders = base.toMutableMap()
                if (span > 1) {
                    if (ci > 0) effectiveBorders["left"] = CellBorder("none", 0.0, "transparent")
                    if (ci + span < colCount) effectiveBorders["right"] = CellBorder("none", 0.0, "transparent")
                }
                if (vMerge == "continue") effectiveBorders["top"] = CellBorder("none", 0.0, "transparent")
                cells[ri to ci] = CellLayout(width, span, vMerge, effectiveBorders, shd, vAlign, pad)
            }
        }
        return TableLayout(colWidths, defaultBorders, cells)
    }

    private fun tableToHtml(
        b: Block.Table,
        idx: Int,
        layout: TableLayout?,
        contentWidthPt: Double
    ): String = buildString {
        append("<table data-block='$idx' class='doc-table'>")
        if (layout != null) {
            val total = layout.colWidthsPt.sum()
            append("<colgroup>")
            layout.colWidthsPt.forEach { w ->
                append("<col style='width:${"%.3f".format(w / total * 100)}%'>")
            }
            append("</colgroup>")
        }
        b.rows.forEachIndexed { ri, row ->
            append("<tr>")
            row.forEachIndexed { ci, cell ->
                val cl = layout?.cells?.get(ri to ci)
                val styles = mutableListOf<String>()
                if (layout != null) {
                    val total = layout.colWidthsPt.sum()
                    val span = cl?.gridSpan ?: 1
                    val w = (ci until (ci + span)).sumOf { layout.colWidthsPt.getOrNull(it) ?: 0.0 }
                    styles += "width:${"%.3f".format(w / total * 100)}%"
                    val borders = cl?.borders ?: layout.defaultBorders
                    for (side in listOf("top", "bottom", "left", "right")) {
                        borders[side]?.let { styles += it.css(side) }
                    }
                } else {
                    // 无原始版式（Markdown 来源）：继续用统一细黑实线
                    styles += "border:1px solid #000"
                }
                cl?.shading?.let { styles += "background-color:$it" }
                when (cl?.vAlign) {
                    "center" -> styles += "vertical-align:middle"
                    "bottom" -> styles += "vertical-align:bottom"
                    "top" -> styles += "vertical-align:top"
                }
                cl?.padPt?.let { if (it > 0) styles += "padding:${"%.2f".format(it)}pt" }
                append("<td data-block='$idx' data-row='$ri' data-col='$ci'")
                append(" style='${styles.joinToString(";")}'")
                append(" onclick=\"editBridge.startEdit($idx,$ri,$ci)\">")
                cell.forEach { r -> append(runToHtml(r)) }
                append("</td>")
            }
            append("</tr>")
        }
        append("</table>")
    }

    // ========== 辅助 ==========

    private fun borderStyleKeyword(value: String): String = when (value) {
        "single", "thick", "thinThickSmallGap", "thickThinSmallGap", "thinThickThinSmallGap" -> "solid"
        "double", "doubleWave" -> "double"
        "dash", "dashed", "dotDash", "dotDotDash" -> "dashed"
        "dot", "dotted", "sysDot" -> "dotted"
        "wave" -> "wavy"
        else -> "solid"
    }

    private fun highlightColor(valStr: String): String? = when (valStr.lowercase()) {
        "yellow" -> "#FFFF00"
        "green" -> "#00FF00"
        "cyan" -> "#00FFFF"
        "magenta" -> "#FF00FF"
        "blue" -> "#0000FF"
        "red" -> "#FF0000"
        "darkblue" -> "#00008B"
        "darkcyan" -> "#008B8B"
        "darkgreen" -> "#006400"
        "darkmagenta" -> "#8B008B"
        "darkred" -> "#8B0000"
        "darkyellow" -> "#808000"
        "darkgray" -> "#A9A9A9"
        "lightgray" -> "#D3D3D3"
        "black" -> "#000000"
        else -> null
    }

    private fun parseDom(bytes: ByteArray) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = false }
        .newDocumentBuilder()
        .parse(ByteArrayInputStream(bytes))

    private fun Element.local(): String {
        val tag = tagName
        val idx = tag.indexOf(':')
        return if (idx >= 0) tag.substring(idx + 1) else tag
    }

    private fun Element.attr(name: String): String? {
        getAttributeNode(name)?.value?.let { return it }
        getAttributeNode(name.local())?.value?.let { return it }
        return null
    }

    private fun Element.child(tag: String): Element? =
        childElements().firstOrNull { it.local() == tag.local() }

    private fun Element.childElements(): List<Element> {
        val list = mutableListOf<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element) list += n
        }
        return list
    }

    private fun String.local(): String {
        val idx = indexOf(':')
        return if (idx >= 0) substring(idx + 1) else this
    }

    private fun String.escapeHtml(): String = this
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}
