package com.wb.mdgw.law

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * 全国法规引擎测试：使用导出的 gzip 语料（与 App assets 同源）。
 */
class NationalLawEngineTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadCorpus() {
            val f = File("src/main/assets/law/national-laws.json.gzip")
            if (!f.exists()) throw IllegalStateException("缺少 national-laws.json.gzip，路径：$f")
            val raw = f.inputStream().use { inp ->
                java.util.zip.GZIPInputStream(inp).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            corpus = NationalLawStore.parse(raw) ?: throw IllegalStateException("语料解析失败 rawLen=${raw.length}")
        }

        lateinit var corpus: NationalLawCorpus
    }

    @Test
    fun `部门法分类与法名联想`() {
        val deps = NationalLawEngine.departments(corpus)
        assertTrue("应有 8 类部门法", deps.size >= 8)
        assertTrue(deps.contains("刑法"))
        val idx = NationalLawEngine.buildIndex(corpus)
        val suggest = NationalLawEngine.suggestLaws(idx, "刑法", limit = 10)
        assertTrue("应联想到刑法", suggest.any { it.contains("刑法") })
        assertTrue(NationalLawEngine.suggestLaws(idx, "民法典", limit = 10).any { it.contains("民法典") })
    }

    @Test
    fun `按法律列章节目录`() {
        val chapters = NationalLawEngine.chapters(corpus, "民法典")
        assertTrue("民法典应有多个章节", chapters.size > 5)
        assertTrue(chapters.all { it.articleCount > 0 })
        assertTrue(NationalLawEngine.chapters(corpus, "不存在的法律").isEmpty())
    }

    @Test
    fun `部门法筛选检索`() {
        val entries = NationalLawEngine.buildEntries(corpus)
        val all = NationalLawEngine.search(entries, "犯罪", limit = 80)
        val criminal = NationalLawEngine.search(entries, "犯罪", limit = 80, department = "刑法")
        assertTrue(criminal.isNotEmpty())
        assertTrue("刑法筛选结果应全部属于刑法", criminal.all { it.entry.department == "刑法" })
        assertTrue(criminal.size <= all.size)
    }

    @Test
    fun `语料规模符合预期`() {
        assertTrue(corpus.lawCount >= 350)
        assertTrue(corpus.articleCount >= 23000)
        assertEquals(corpus.lawCount, corpus.laws.size)
        assertEquals(corpus.articleCount, corpus.laws.sumOf { it.articles.size })
    }

    @Test
    fun `条号中文与阿拉伯数字互转`() {
        assertEquals(1254, NationalLawEngine.parseArticleNo("第一千二百五十四条"))
        assertEquals(1254, NationalLawEngine.parseArticleNo("1254"))
        assertEquals(264, NationalLawEngine.parseArticleNo("第二百六十四条"))
        assertEquals(10, NationalLawEngine.parseArticleNo("第十条"))
        assertEquals(11, NationalLawEngine.parseArticleNo("第十一条"))
        assertEquals(10000, NationalLawEngine.parseArticleNo("第一万条"))
        assertEquals(null, NationalLawEngine.parseArticleNo("abc"))
    }

    @Test
    fun `法名简称解析`() {
        assertEquals("中华人民共和国民法典", NationalLawEngine.resolveLaw(corpus, "民法典"))
        assertEquals("中华人民共和国刑法", NationalLawEngine.resolveLaw(corpus, "《刑法》"))
        assertEquals("中华人民共和国劳动合同法", NationalLawEngine.resolveLaw(corpus, "劳动合同法"))
        assertEquals("中华人民共和国民法典", NationalLawEngine.resolveLaw(corpus, "中华人民共和国民法典"))
        assertEquals(null, NationalLawEngine.resolveLaw(corpus, "不存在法"))
    }

    @Test
    fun `核验真实引用返回原文`() {
        val r = NationalLawEngine.verify(corpus, "民法典", "第1254条")
        assertTrue(r.verified)
        assertEquals("中华人民共和国民法典", r.resolvedLaw)
        assertTrue(r.articleText.contains("高空抛物") || r.articleText.contains("抛掷物品"))
        assertEquals("现行有效", r.articleStatus)
    }

    @Test
    fun `核验已被修改条文仍可用并标注状态`() {
        val r = NationalLawEngine.verify(corpus, "刑法", "第264条")
        assertTrue(r.verified)
        assertEquals("已被修改", r.articleStatus)
        assertTrue(r.articleText.contains("盗窃"))
    }

    @Test
    fun `编造法名与不存在条号被拒绝`() {
        val noLaw = NationalLawEngine.verify(corpus, "宇宙基本法", "第1条")
        assertFalse(noLaw.verified)
        assertEquals("law_not_found", noLaw.reason)

        val noArt = NationalLawEngine.verify(corpus, "民法典", "第99999条")
        assertFalse(noArt.verified)
        assertEquals("article_not_found", noArt.reason)
    }

    @Test
    fun `批量抽取并核验文本中的引用`() {
        val text = """
            根据《民法典》第1254条与《刑法》第264条之规定，
            另参照《中华人民共和国劳动合同法》第82条。
            但《宇宙基本法》第1条系编造，且《民法典》第99999条不存在。
        """.trimIndent()
        val report = NationalLawEngine.checkText(corpus, text)
        assertEquals(5, report.total)
        assertEquals(3, report.valid)
        assertEquals(2, report.invalid)
        assertTrue(report.invalidCitations.any { it.contains("宇宙基本法") })
        assertTrue(report.invalidCitations.any { it.contains("99999") })
    }

    @Test
    fun `批量核验支持裸引用`() {
        val report = NationalLawEngine.checkText(corpus, "依据民法典第1254条，应承担责任。")
        assertEquals(1, report.total)
        assertEquals(1, report.valid)
    }

    @Test
    fun `精确直查与关键词检索`() {
        val hit = NationalLawEngine.directFind(corpus, "民法典", 1254)
        assertNotNull(hit)
        assertTrue(hit!!.text.contains("抛掷物品"))

        val entries = NationalLawEngine.buildEntries(corpus)
        assertTrue(entries.size >= 23000)
        val searched = NationalLawEngine.search(entries, "抛掷物品", limit = 5)
        assertTrue(searched.isNotEmpty())
        assertTrue(searched.first().score > 0)
    }
}
