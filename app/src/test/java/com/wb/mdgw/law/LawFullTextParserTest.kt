package com.wb.mdgw.law

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LawFullTextParserTest {

    @Test
    fun `解析中文条号与章结构`() {
        val text = """
            中华人民共和国测试法
            第一章 总则
            第一条 为了保护合法权益，制定本法。
            第二条 本法适用于中华人民共和国领域内的活动。
            第二章 分则
            第三条　民事主体的人身权利受法律保护。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals("中华人民共和国测试法", r.lawName)
        assertEquals(3, r.articles.size)
        assertEquals(1, r.articles[0].no)
        assertEquals("第一条", r.articles[0].label)
        assertEquals("第一章 总则", r.articles[0].chapter)
        assertEquals("第二章 分则", r.articles[2].chapter)
        assertTrue(r.articles[2].text.contains("民事主体"))
        assertTrue(r.warning.isBlank())
    }

    @Test
    fun `解析阿拉伯条号与千位条号`() {
        val text = """
            第1条 一般规定。
            第1254条 高空抛物责任。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals(2, r.articles.size)
        assertEquals(1, r.articles[0].no)
        assertEquals(1254, r.articles[1].no)
        assertEquals("第一千二百五十四条", r.articles[1].label)
    }

    @Test
    fun `条文跨行续行合并`() {
        val text = """
            第一条 为了保护民事主体的合法权益，
            调整民事关系，维护社会和经济秩序，
            适应中国特色社会主义发展要求，制定本法。
            第二条 民法调整平等主体的自然人之间的人身关系和财产关系。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals(2, r.articles.size)
        assertTrue(r.articles[0].text.contains("调整民事关系"))
        assertTrue(r.articles[0].text.contains("制定本法"))
        assertTrue(r.articles[1].text.contains("财产关系"))
    }

    @Test
    fun `条标题与编结构保留`() {
        val text = """
            第一编 总则
            第一章 通则
            第一条【立法目的】为了保护民事主体合法权益，制定本法。
            第二节 自然人
            第二条 自然人从出生时起到死亡时止具有民事权利能力。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals(2, r.articles.size)
        assertTrue(r.articles[0].text.contains("【立法目的】"))
        assertEquals("第一编 总则 第一章 通则", r.articles[0].chapter)
        assertEquals("第二节 自然人", r.articles[1].section)
    }

    @Test
    fun `目录重复段自动丢弃`() {
        val text = """
            目录
            第一章 总则
            第一条 立法目的
            第二条 适用范围
            第一章 总则
            第一条 为了保护合法权益，制定本法。
            第二条 本法自公布之日起施行。
            第三条 其他规定。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals(3, r.articles.size)
        assertTrue(r.articles[0].text.contains("为了保护"))
        assertTrue(r.warning.contains("跳过"))
    }

    @Test
    fun `中文数字标签生成正确`() {
        assertEquals("第一条", LawFullTextParser.cnArticleLabel(1))
        assertEquals("第十条", LawFullTextParser.cnArticleLabel(10))
        assertEquals("第十一条", LawFullTextParser.cnArticleLabel(11))
        assertEquals("第一百条", LawFullTextParser.cnArticleLabel(100))
        assertEquals("第五百八十五条", LawFullTextParser.cnArticleLabel(585))
        assertEquals("第一千二百五十四条", LawFullTextParser.cnArticleLabel(1254))
        assertEquals("第一千二百六十条", LawFullTextParser.cnArticleLabel(1260))
    }

    @Test
    fun `空文本给出提示`() {
        val r = LawFullTextParser.parse("   ")
        assertTrue(r.articles.isEmpty())
        assertTrue(r.warning.isNotBlank())
    }

    @Test
    fun `纯页码行被忽略`() {
        val text = """
            第一条 正文内容。
            12
            第二条 另一条内容。
        """.trimIndent()
        val r = LawFullTextParser.parse(text)
        assertEquals(2, r.articles.size)
        assertTrue(r.articles[0].text == "正文内容。")
    }
}
