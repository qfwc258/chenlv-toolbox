package com.wb.mdgw

/**
 * Word 文档纯文本自动排版识别。
 *
 * 用户从别处复制纯文本进 Word 模块时，往往不会手写 Markdown 标记。
 * 本引擎在转换前识别三类结构并补上 MdToGongwen 可识别的显式标记：
 *  - 开头短标题行 → `# `  （一级标题：小标宋 20pt 居中）
 *  - 开头称呼/主送机关 → `ll ` （顶格，不缩进）
 *  - 末尾署名 + 日期 → `rr ` （右对齐，距右边界 signRightChars 字）
 *
 * 设计原则：
 *  1. 手动标记（`#`/`##`/`ll`/`rr`/`rrr`/`tab`/`>`/表格）优先级最高，绝不覆盖；
 *  2. 标题与抬头只在文档开头识别，落款只在文档末尾识别，避免误伤正文；
 *  3. 宁可漏识别，不可错识别——错把正文改成标题/落款比不识别更糟。
 */
object WordAutoFormat {

    data class Result(
        val lines: List<String>,
        val titleDetected: Boolean = false,
        val salutationCount: Int = 0,
        val signCount: Int = 0,
        val midHeadingCount: Int = 0
    )

    data class QuoteResult(
        val text: String,
        val openDouble: Boolean,
        val openSingle: Boolean
    )

    // 用户已写的显式标记：原样保留，自动识别跳过
    private val MANUAL_MARK_RE = Regex(
        """^(#{1,4}\s|ll\s|rr\s|rrr\s*$|tab(\.|-|@[\d.]+cm)?\s|>\s|\|)"""
    )
    private val CN_ENUM_RE = Regex("^[一二三四五六七八九十百]+[、.．]")
    private val NUM_ENUM_RE = Regex("^[（(]?\\d+[）)、.．]")
    // 中间小标题：中文/数字序号开头的独立短行（如「一、事实与理由」「（二）请求事项」）。
    // 保守识别：短、无句末标点、无显式标记，才补 `## `，避免升级正文条款。
    private val MID_HEADING_RE = Regex("^([一二三四五六七八九十百]+[、.．]|[（(]\\d+[）)]|\\d+[、.．])\\s*\\S")
    private val TITLE_SUFFIX_RE =
        Regex("(状|书|申请|意见|合同|协议|通知|决定|裁定|判决|答辩|代理词|清单|目录|报告|函|说明|承诺|声明|授权|委托书)$")
    private val END_PUNCT_RE = Regex("[。！？；，、,.!?;:：]$")
    private val DATE_RE =
        Regex("(\\d{4}|[〇零一二三四五六七八九十]{4})\\s*年\\s*(\\d{1,2}|[〇零一二三四五六七八九十]{1,3})\\s*月\\s*(\\d{1,2}|[〇零一二三四五六七八九十]{1,3})\\s*日")
    private val DOT_DATE_RE = Regex("\\b\\d{4}[./-]\\d{1,2}[./-]\\d{1,2}\\b")

    private val SALUTATION_KEYWORDS = listOf(
        "尊敬", "致：", "致:", "人民法院", "检察院", "仲裁", "公安", "司法", "法庭",
        "审判长", "审判员", "法官", "贵院", "贵司", "贵方", "先生", "女士"
    )
    private val BODY_HEADING_WORDS = listOf(
        "事实", "理由", "请求", "证据", "争议", "认定", "备注", "综上", "请求事项", "诉讼请求"
    )
    // 落款署名角色：覆盖民事 / 刑事 / 行政 / 仲裁文书的常见署名主体。
    // 只有文档末尾连续行才参与识别，故可适度放宽词表；正文中间的同名行不会被误判。
    private val SIGN_KEYWORDS = listOf(
        // 民事 / 综合当事人
        "具状人", "起诉人", "原告", "被告", "第三人", "上诉人", "被上诉人", "答辩人",
        "反诉人", "被反诉人", "申诉人", "再审申请人", "被申请人", "申请人", "申请执行人",
        "被执行人", "异议人", "利害关系人", "保证人", "抵押人", "出借人", "借款人",
        "出租人", "承租人", "买受人", "出卖人", "定作人", "承揽人",
        // 刑事 / 自诉
        "辩护人", "犯罪嫌疑人", "被告人", "被害人", "自诉人", "附带民事诉讼原告人",
        // 代理 / 代表
        "委托代理人", "法定代理人", "指定代理人", "诉讼代理人", "代理人", "委托人",
        "法定代表人", "负责人", "授权代表", "代表人",
        // 质证 / 举证 / 证明
        "质证人", "举证责任人", "出具人", "证明人", "证人", "鉴定人", "经办人",
        // 落款动作与单位
        "签章", "签名", "签字", "盖章", "律师事务所", "公证处", "事务所"
    )

    /**
     * 执行识别，返回补好标记的行列表。
     * [enabled] 为 false 时原样返回（供设置/测试关闭自动识别）。
     */
    fun detect(lines: List<String>, enabled: Boolean = true): Result {
        if (!enabled) return Result(lines)
        val out = lines.toMutableList()
        var titleDetected = false
        var salutationCount = 0
        var signCount = 0

        // ---------- ① 标题：文档第一个非空行 ----------
        val firstIdx = out.indexOfFirst { it.isNotBlank() }
        if (firstIdx >= 0) {
            val first = out[firstIdx].trim()
            if (!MANUAL_MARK_RE.containsMatchIn(first) && isTitleLine(first)) {
                out[firstIdx] = "# $first"
                titleDetected = true
            }
        }

        // ---------- ② 抬头：标题之后、正文之前的称呼行 ----------
        var k = if (titleDetected) firstIdx + 1 else 0
        while (k < out.size) {
            val line = out[k]
            if (line.isBlank()) { k++; continue }
            val t = line.trim()
            if (MANUAL_MARK_RE.containsMatchIn(t)) break
            if (isSalutationLike(t)) {
                out[k] = "ll $t"
                salutationCount++
                k++
                continue
            }
            break // 遇到正文即停止，抬头只可能在开头
        }

        // ---------- ②-b 中间小标题：序号开头的独立短行补 `## ` ----------
        // 保守策略：只在正文区（跳过首个标题行与开头抬头），且短、无句末标点、无显式标记时升级，
        // 避免把「一、事实认定：」这类正文条款或落款误判为标题。
        var midHeadingCount = 0
        val bodyStart = if (titleDetected) firstIdx + 1 else 0
        for (idx in out.indices) {
            if (idx < bodyStart) continue
            val t = out[idx].trim()
            if (t.isBlank() || MANUAL_MARK_RE.containsMatchIn(t)) continue
            if (!isMidHeading(t)) continue
            out[idx] = "## $t"
            midHeadingCount++
        }

        // ---------- ③ 落款：从文档末尾往前识别署名与日期 ----------
        var end = out.size - 1
        while (end >= 0 && out[end].isBlank()) end--
        if (end >= 0) {
            val signIdx = mutableListOf<Int>()
            var p = end
            while (p >= 0 && signIdx.size < 6) {
                if (out[p].isBlank()) { p--; continue }
                val t = out[p].trim()
                if (MANUAL_MARK_RE.containsMatchIn(t) || !isSignLine(t)) break
                signIdx += p
                p--
            }
            for (idx in signIdx) {
                out[idx] = "rr ${out[idx].trim()}"
            }
            signCount = signIdx.size
        }

        return Result(out, titleDetected, salutationCount, signCount, midHeadingCount)
    }

    /** 中间小标题判定：序号开头的独立短行，无冒号 / 句末标点、非称呼、非落款、非正文条款词。 */
    private fun isMidHeading(t: String): Boolean {
        if (t.length !in 3..24) return false
        if (!MID_HEADING_RE.containsMatchIn(t)) return false
        if (END_PUNCT_RE.containsMatchIn(t)) return false
        // 含冒号的多为正文条目（如「一、诉讼请求：判令被告还款」），不是纯标题；
        // 「事实/理由/证据」等词恰是法律文书常见二级标题（如「一、案件事实」），故不按业务词排除。
        if (t.contains("：") || t.contains(":")) return false
        if (isSalutationLike(t)) return false
        if (isSignLine(t)) return false
        return true
    }

    /** 标题判定：短、无句末标点、非序号条目；法律文书常见后缀直接认定。 */
    private fun isTitleLine(t: String): Boolean {
        if (t.length !in 2..30) return false
        if (t.endsWith("：") || t.endsWith(":")) return false
        if (END_PUNCT_RE.containsMatchIn(t)) return false
        if (CN_ENUM_RE.containsMatchIn(t) || NUM_ENUM_RE.containsMatchIn(t)) return false
        if (BODY_HEADING_WORDS.any { t.contains(it) }) return false
        if (t.contains(" ")) return false
        if (TITLE_SUFFIX_RE.containsMatchIn(t)) return true
        // 保守兜底：仅 16 字以内的无空格短行才认定标题
        return t.length <= 16
    }

    /** 抬头判定：开头冒号行，且像称呼语而非正文小标题。 */
    private fun isSalutationLike(t: String): Boolean {
        if (t.length !in 2..40) return false
        if (!t.endsWith("：") && !t.endsWith(":")) return false
        if (CN_ENUM_RE.containsMatchIn(t) || NUM_ENUM_RE.containsMatchIn(t)) return false
        if (BODY_HEADING_WORDS.any { t.contains(it) }) return false
        if (SALUTATION_KEYWORDS.any { t.contains(it) }) return true
        // 泛化兜底：短冒号行（如「张三：」「李四：」）也按抬头顶格
        return t.length <= 20
    }

    /** 落款判定：日期行或署名行。 */
    private fun isSignLine(t: String): Boolean {
        if (t.length !in 2..60) return false
        if (DATE_RE.containsMatchIn(t) || DOT_DATE_RE.containsMatchIn(t)) return true
        return SIGN_KEYWORDS.any { t.contains(it) }
    }

    /**
     * 英文直引号 → 中文弯引号，状态跨行保持。
     *  - `"` 成对转 “ ”
     *  - `'` 成对转 ‘ ’；英文缩写 / 所有格（don't、it's、'90s）保留原样
     *  - 已经是中文引号的字符原样保留
     */
    fun smartQuotes(line: String, openDouble: Boolean = true, openSingle: Boolean = true): QuoteResult {
        val sb = StringBuilder(line.length)
        var d = openDouble
        var s = openSingle
        var i = 0
        while (i < line.length) {
            when (val c = line[i]) {
                '"' -> {
                    sb.append(if (d) '\u201C' else '\u201D')
                    d = !d
                }
                '\'' -> {
                    // 只认 ASCII 字母数字为缩写边界；中文字符 isLetterOrDigit() 也返回 true，
                    // 若不过滤会把「他说'这是证词'」误判成英文缩写而保留直引号。
                    val prevLetter = i > 0 && isAsciiAlphaNum(line[i - 1])
                    val nextLetter = i + 1 < line.length && isAsciiAlphaNum(line[i + 1])
                    if (prevLetter && nextLetter) {
                        sb.append('\'') // don't / it's / rock'n'roll
                    } else {
                        sb.append(if (s) '\u2018' else '\u2019')
                        s = !s
                    }
                }
                else -> sb.append(c)
            }
            i++
        }
        return QuoteResult(sb.toString(), d, s)
    }

    private fun isAsciiAlphaNum(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
}
