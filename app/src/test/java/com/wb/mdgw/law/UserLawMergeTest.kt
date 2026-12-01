package com.wb.mdgw.law

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserLawMergeTest {

    private fun builtin(): NationalLawCorpus = NationalLawCorpus(
        lawCount = 2,
        articleCount = 3,
        alias = mapOf("民法典" to "中华人民共和国民法典", "测试法" to "中华人民共和国测试法"),
        laws = listOf(
            NationalLaw(
                lawId = "n1", lawName = "中华人民共和国民法典", lawDepartment = "民法商法",
                articles = listOf(
                    NationalArticle(1, "第一条", "第一章 基本规定", text = "内置条文一"),
                    NationalArticle(2, "第二条", "第一章 基本规定", text = "内置条文二")
                )
            ),
            NationalLaw(
                lawId = "n2", lawName = "中华人民共和国测试法", lawDepartment = "刑法",
                articles = listOf(NationalArticle(1, "第一条", text = "将被隐藏"))
            )
        )
    )

    private fun userLaw(
        id: String = "u1",
        name: String = "中华人民共和国用户法",
        text: String = "用户条文"
    ) = NationalLaw(
        lawId = id, lawName = name, lawDepartment = "民法商法",
        articles = listOf(NationalArticle(1, "第一条", text = text))
    )

    @Test
    fun `用户新增法律并入语料并重算计数`() {
        val merged = UserLawMerge.mergedCorpus(builtin(), UserLawData(laws = listOf(userLaw())))!!
        assertEquals(3, merged.lawCount)
        assertEquals(4, merged.articleCount)
        assertTrue(merged.laws.any { it.lawName == "中华人民共和国用户法" })
    }

    @Test
    fun `隐藏内置法律后从检索语料中移除`() {
        val merged = UserLawMerge.mergedCorpus(
            builtin(), UserLawData(hiddenLawIds = setOf("n2"))
        )!!
        assertEquals(1, merged.lawCount)
        assertEquals(2, merged.articleCount)
        assertFalse(merged.laws.any { it.lawId == "n2" })
        assertFalse(merged.alias.containsKey("测试法"))
    }

    @Test
    fun `用户同名法律覆盖内置版本`() {
        val replacement = userLaw(id = "custom-n1", name = "中华人民共和国民法典", text = "用户修正条文")
        val merged = UserLawMerge.mergedCorpus(builtin(), UserLawData(laws = listOf(replacement)))!!
        assertEquals(2, merged.lawCount)
        val n = merged.laws.first { it.lawName == "中华人民共和国民法典" }
        assertEquals("用户修正条文", n.articles.first().text)
        assertEquals("custom-n1", n.lawId)
    }

    @Test
    fun `内置语料缺失时仍可使用用户法律`() {
        val merged = UserLawMerge.mergedCorpus(null, UserLawData(laws = listOf(userLaw())))
        assertNotNull(merged)
        assertEquals(1, merged!!.lawCount)
        assertEquals(1, merged.articleCount)
    }

    @Test
    fun `空用户数据保持内置语料不变`() {
        val merged = UserLawMerge.mergedCorpus(builtin(), UserLawData())!!
        assertEquals(2, merged.lawCount)
        assertEquals(3, merged.articleCount)
        assertTrue(merged.alias.containsKey("民法典"))
    }

    @Test
    fun `解析容错_非法JSON返回null`() {
        assertEquals(null, UserLawStore.parse("{坏数据"))
        val parsed = UserLawStore.parse("""{"laws":[{"law_id":"x","law_name":"测试法","articles":[]}],"hiddenLawIds":[]}""")
        assertNotNull(parsed)
        assertEquals("测试法", parsed!!.laws.first().lawName)
    }
}
