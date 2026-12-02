package com.wb.mdgw.law

/**
 * 法律全文粘贴解析器。
 *
 * 把从网页/PDF 复制的整部法律文本拆成 [NationalArticle] 列表，供用户自建法规时
 * 一次性导入条文，避免逐条手工录入。支持：
 * - 中文条号「第一条」「第一千二百五十四条」与阿拉伯条号「第1254条」
 * - 编 / 章 / 节标题（写入 article.chapter / section）
 * - 条标题「第一条【立法目的】为了……」（标题并入正文，不丢失信息）
 * - 条文跨行续行、全角空格缩进
 * - 开头「目录」段落里重复的条号：检测到条号回退时自动丢弃前一段
 */
object LawFullTextParser {

    data class Result(
        val lawName: String = "",
        val articles: List<NationalArticle> = emptyList(),
        val chapterCount: Int = 0,
        val warning: String = ""
    )

    private val CN_NO = "[零〇一二两三四五六七八九十百千万0-9]"
    private val ARTICLE_RE = Regex("""^\s*第\s*($CN_NO+)\s*条\s*(?:[【\[（(]([^】\]）)]{1,24})[】\]）)])?\s*(.*)$""")
    private val CHAPTER_RE = Regex("""^\s*第\s*($CN_NO+)\s*章\s*(.*)$""")
    private val SECTION_RE = Regex("""^\s*第\s*($CN_NO+)\s*节\s*(.*)$""")
    private val PART_RE = Regex("""^\s*第\s*($CN_NO+)\s*编\s*(.*)$""")
    private val PAGE_RE = Regex("""^[-—–\s]*\d{1,4}[-—–\s]*$""")

    /** 数字转中文条号标签，支持到万位：1260 → 第一千二百六十条 */
    fun cnArticleLabel(no: Int): String {
        val d = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
        fun cn(n: Int): String = when {
            n < 10 -> d[n]
            n < 20 -> "十" + if (n % 10 != 0) d[n % 10] else ""
            n < 100 -> d[n / 10] + "十" + if (n % 10 != 0) d[n % 10] else ""
            n < 1000 -> {
                val h = n / 100; val r = n % 100
                d[h] + "百" + when {
                    r == 0 -> ""
                    r < 10 -> "零" + d[r]
                    else -> cn(r)
                }
            }
            else -> {
                val t = n / 1000; val r = n % 1000
                d[t] + "千" + when {
                    r == 0 -> ""
                    r < 100 -> "零" + cn(r)
                    else -> cn(r)
                }
            }
        }
        return "第${cn(no)}条"
    }

    fun parse(raw: String): Result {
        if (raw.isBlank()) return Result(warning = "文本为空")
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lineSequence()
        var lawName = ""
        var part = ""
        var chapter = ""
        var section = ""
        val articles = mutableListOf<NationalArticle>()
        var lastNo = 0
        var chapterCount = 0
        var sawDirectory = false

        for (rawLine in lines) {
            val line = rawLine.trim().trim('\uFEFF')
            if (line.isBlank()) continue
            if (PAGE_RE.matches(line)) continue // 纯页码行

            val art = ARTICLE_RE.find(line)
            if (art != null) {
                val no = NationalLawEngine.parseArticleNo(art.groupValues[1]) ?: continue
                if (no <= 0 || no > 100000) continue
                if (lastNo > 0 && no <= lastNo) {
                    // 条号回退：前面是目录/重复段，丢弃重来（保留最后一次完整序列）
                    articles.clear()
                    chapterCount = 0
                    lastNo = 0 // 重置：当前条作为新序列的第一条
                    sawDirectory = true
                }
                val title = art.groupValues[2]
                val body = art.groupValues[3].trim()
                val text = buildString {
                    if (title.isNotBlank()) append("【${title}】")
                    if (body.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(body)
                    }
                }
                val fullChapter = listOf(part, chapter).filter { it.isNotBlank() }.joinToString(" ")
                articles.add(
                    NationalArticle(
                        no = no,
                        label = cnArticleLabel(no),
                        chapter = fullChapter,
                        section = section,
                        text = text
                    )
                )
                lastNo = no
                continue
            }

            val chap = CHAPTER_RE.find(line)
            if (chap != null) {
                chapter = line
                chapterCount++
                continue
            }
            val sec = SECTION_RE.find(line)
            if (sec != null) {
                section = line
                continue
            }
            val pt = PART_RE.find(line)
            if (pt != null) {
                part = line
                continue
            }

            if (articles.isEmpty()) {
                // 尚未进入条文：把首个像法律标题的短行当作法名
                val candidate = line.removePrefix("《").removeSuffix("》").trim()
                if (lawName.isBlank() && candidate.length in 2..40 &&
                    !candidate.startsWith("目录") && !candidate.startsWith("第")
                ) {
                    lawName = candidate
                }
            } else {
                // 续行：追加到上一条正文
                val last = articles.last()
                articles[articles.size - 1] = last.copy(text = last.text + "\n" + line)
            }
        }

        val warning = when {
            articles.isEmpty() -> "未识别到条文，请检查是否包含「第一条」这类条号开头"
            sawDirectory -> "已跳过开头的目录/重复段落，解析到 ${articles.size} 条，请核对条号是否连续"
            else -> ""
        }
        return Result(lawName, articles.toList(), chapterCount, warning)
    }
}
