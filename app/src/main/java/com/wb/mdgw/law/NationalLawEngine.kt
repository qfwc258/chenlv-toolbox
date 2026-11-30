package com.wb.mdgw.law

/**
 * 全国法规检索引擎（纯 JVM，可单测）。
 *
 * 移植自 china-law-mcp（MIT）的 resolve_law / cn2num / verify_citation /
 * check_citations_in_text / search 核心逻辑，改为在内存索引上运行，
 * 不依赖 Python、SQLite 与网络。
 */
object NationalLawEngine {

    // ---------- 引用抽取：《法律》第 N 条 ----------
    private val CITE_RE = Regex("""《([^》]{2,30})》\s*第\s*([一二三四五六七八九十百千零〇两0-9]+)\s*条""")
    // 裸引用：刑法第264条 / 民法典第1254条
    private val BARE_CITE_RE = Regex("""([\u4e00-\u9fff]{2,20})\s*第\s*([一二三四五六七八九十百千零〇两0-9]+)\s*条""")

    /** 条目索引：lawName -> law；articleMap：lawName -> (条号 -> 条文) */
    data class Index(
        val corpus: NationalLawCorpus,
        val byName: Map<String, NationalLaw>,
        val alias: Map<String, String>,
        val articleMap: Map<String, Map<Int, NationalArticle>>
    )

    fun buildIndex(corpus: NationalLawCorpus): Index {
        val byName = corpus.laws.associateBy { it.lawName }
        val articleMap = corpus.laws.associate { law ->
            law.lawName to law.articles.associateBy { it.no }
        }
        return Index(corpus, byName, corpus.alias, articleMap)
    }

    /** 把全国法规转成轻量检索条目 */
    fun buildEntries(corpus: NationalLawCorpus): List<NationalEntry> {
        val idx = buildIndex(corpus)
        val out = ArrayList<NationalEntry>(corpus.articleCount)
        for (law in corpus.laws) {
            val short = law.lawName.removePrefix("中华人民共和国")
            for (a in law.articles) {
                out += NationalEntry(
                    key = "nat:${law.lawId}:${a.no}",
                    lawName = law.lawName,
                    shortName = short,
                    department = law.lawDepartment,
                    status = a.status,
                    articleNo = a.no,
                    articleLabel = a.label,
                    chapter = a.chapter,
                    text = a.text
                )
            }
        }
        return out
    }

    // ---------- 法名解析 ----------
    /**
     * 把「民法典」「消保法」「中华人民共和国刑法」解析为库内全名。
     * 规则与 MCP 一致：别名表优先 → 全名直取 → 去「中华人民共和国」前缀后包含匹配。
     */
    fun resolveLaw(index: Index, raw: String): String? {
        val name = raw.trim().trim('《', '》', ' ', '·', '，').trim()
        if (name.isEmpty()) return null
        index.alias[name]?.let { if (it in index.byName) return it }
        if (name in index.byName) return name
        // 「民法典婚姻家庭编解释（一）」等：全名直取
        for (full in index.byName.keys) {
            val short = full.removePrefix("中华人民共和国")
            if (short.isNotEmpty() && (name in short || short in name)) return full
        }
        return null
    }

    /** 公开重载：直接对语料解析 */
    fun resolveLaw(corpus: NationalLawCorpus, raw: String): String? = resolveLaw(buildIndex(corpus), raw)

    /** 部门法分类：从语料中实际出现的 lawDepartment 去重，按条数降序 */
    fun departments(corpus: NationalLawCorpus): List<String> =
        corpus.laws.mapNotNull { it.lawDepartment.takeIf(String::isNotBlank) }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    /** 法名联想：按简称/全名包含匹配，返回去重后的法律名（最多 limit 部） */
    fun suggestLaws(index: Index, query: String, limit: Int = 8): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        fun add(name: String) {
            val short = name.removePrefix("中华人民共和国")
            if ((name.contains(q, ignoreCase = true) || short.contains(q, ignoreCase = true)) && name !in out) out += name
        }
        // 别名命中的全名优先
        index.alias[q]?.let { if (it in index.byName) add(it) }
        index.byName.keys.forEach(::add)
        return out.take(limit)
    }

    /** 法律的章节目录：按条号顺序聚合章名，供目录浏览 */
    data class ChapterItem(val name: String, val firstArticleNo: Int, val articleCount: Int)

    fun chapters(corpus: NationalLawCorpus, law: String): List<ChapterItem> {
        val full = resolveLaw(corpus, law) ?: return emptyList()
        val target = corpus.laws.firstOrNull { it.lawName == full } ?: return emptyList()
        val out = ArrayList<ChapterItem>()
        for (a in target.articles.sortedBy { it.no }) {
            val chapter = a.chapter.ifBlank { "正文" }
            val last = out.lastOrNull()
            if (last?.name == chapter) {
                out[out.size - 1] = last.copy(articleCount = last.articleCount + 1)
            } else {
                out += ChapterItem(chapter, a.no, 1)
            }
        }
        return out
    }

    /** 整部法律（含全部有序条文），供全文阅读使用；law 可为简称或全名 */
    fun fullText(corpus: NationalLawCorpus, law: String): NationalLaw? {
        val full = resolveLaw(corpus, law) ?: return null
        return corpus.laws.firstOrNull { it.lawName == full }
    }

    // ---------- 条号解析 ----------
    private val CN_DIGITS = mapOf(
        '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
    )
    private val CN_UNITS = mapOf('十' to 10, '百' to 100, '千' to 1000, '万' to 10000)

    /** 中文/阿拉伯条号互转：「第一千二百五十四条」→ 1254；「1254」→ 1254 */
    fun parseArticleNo(raw: String): Int? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (s.all { it.isDigit() }) return s.toIntOrNull()
        s = s.removePrefix("第").removeSuffix("条").trim()
        if (s.isEmpty()) return null
        if (s.all { it.isDigit() }) return s.toIntOrNull()

        var total = 0
        var section = 0
        var number = 0
        for (ch in s) {
            when {
                ch in CN_DIGITS -> number = CN_DIGITS.getValue(ch)
                ch in CN_UNITS -> {
                    val unit = CN_UNITS.getValue(ch)
                    if (number == 0 && ch == '十' && section == 0 && total == 0) number = 1
                    section += number * unit
                    number = 0
                }
                else -> return null
            }
        }
        val result = total + section + number
        return if (result > 0) result else null
    }

    // ---------- 单条核验 ----------
    /** 核验单条引用是否存在（防幻觉核心） */
    fun verify(corpus: NationalLawCorpus, rawLaw: String, rawNo: String): CitationCheck {
        val idx = buildIndex(corpus)
        return verify(idx, rawLaw, rawNo)
    }

    private fun verify(idx: Index, rawLaw: String, rawNo: String): CitationCheck {
        val cite = "《${rawLaw.trim()}》第${rawNo.trim()}条"
        val full = resolveLaw(idx, rawLaw)
        if (full == null) {
            return CitationCheck(cite, rawLaw, rawNo, false, reason = "law_not_found",
                message = "离线法规库未收录《${rawLaw.trim()}》，请核对国家法律法规数据库 flk.npc.gov.cn")
        }
        val no = parseArticleNo(rawNo)
        if (no == null || no <= 0) {
            return CitationCheck(cite, rawLaw, rawNo, false, full, reason = "bad_article_no",
                message = "无法解析条号：${rawNo.trim()}")
        }
        val article = idx.articleMap[full]?.get(no)
        if (article == null) {
            return CitationCheck(cite, rawLaw, rawNo, false, full, reason = "article_not_found",
                message = "${full} 没有第 $no 条（库内现行条文）")
        }
        return CitationCheck(
            citation = cite, rawLaw = rawLaw, rawNo = rawNo, verified = true,
            resolvedLaw = full, reason = "ok",
            message = "核验通过：${full} ${article.label}（${article.status}）",
            articleText = article.text, articleStatus = article.status, chapter = article.chapter
        )
    }

    // ---------- 批量核验 ----------
    /** 抽取文本中全部《法》第N条引用并逐条核验，列出编造/不存在的引用 */
    fun checkText(corpus: NationalLawCorpus, text: String): CitationReport {
        val idx = buildIndex(corpus)
        val found = LinkedHashMap<Pair<String, String>, CitationCheck>()
        for (m in CITE_RE.findAll(text)) {
            val key = m.groupValues[1].trim() to m.groupValues[2].trim()
            found.putIfAbsent(key, verify(idx, key.first, key.second))
        }
        // 裸引用：仅当能解析到法律时纳入（避免「第3条」这类无主语误报）
        for (m in BARE_CITE_RE.findAll(text)) {
            val law = m.groupValues[1].trim()
            val no = m.groupValues[2].trim()
            val full = resolveLaw(idx, law) ?: continue
            val key = law to no
            found.putIfAbsent(key, verify(idx, full, no))
        }
        val details = found.values.toList()
        val invalid = details.filter { !it.verified }
        return CitationReport(
            total = details.size,
            valid = details.size - invalid.size,
            invalid = invalid.size,
            invalidCitations = invalid.map { it.citation },
            details = details
        )
    }

    // ---------- 检索 ----------
    data class SearchHit(val entry: NationalEntry, val score: Int)

    /** 按法名 + 条号精确直查（O(1)） */
    fun directFind(corpus: NationalLawCorpus, law: String, no: Int): NationalEntry? {
        val idx = buildIndex(corpus)
        val full = resolveLaw(idx, law) ?: return null
        val article = idx.articleMap[full]?.get(no) ?: return null
        val l = idx.byName[full] ?: return null
        return NationalEntry(
            key = "nat:${l.lawId}:${no}", lawName = full,
            shortName = full.removePrefix("中华人民共和国"), department = l.lawDepartment,
            status = article.status, articleNo = no, articleLabel = article.label,
            chapter = article.chapter, text = article.text
        )
    }

    /** 关键词检索：法名/条号/正文多字段加权，带结果上限 */
    fun search(
        entries: List<NationalEntry>,
        query: String,
        limit: Int = 30,
        department: String? = null
    ): List<SearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val exactNo = parseArticleNo(q)
        val scoped = if (department.isNullOrBlank()) entries else entries.filter { it.department == department }
        val hits = ArrayList<SearchHit>()
        for (e in scoped) {
            var score = 0
            if (exactNo != null && e.articleNo == exactNo) score += 100
            if (e.lawName.contains(q) || e.shortName.contains(q)) score += 60
            if (e.articleLabel == q) score += 50
            if (q.length >= 2 && e.text.contains(q)) score += 30
            if (q.length >= 2 && e.chapter.contains(q)) score += 10
            if (score == 0) continue
            hits += SearchHit(e, score)
        }
        return hits.sortedWith(compareByDescending<SearchHit> { it.score }
            .thenBy { it.entry.articleNo }).take(limit)
    }
}
