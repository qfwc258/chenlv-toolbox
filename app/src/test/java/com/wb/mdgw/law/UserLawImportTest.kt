package com.wb.mdgw.law

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserLawImportTest {

    @Test
    fun `导入单部法律对象`() {
        val raw = """{"law_id":"u1","law_name":"测试法","articles":[{"no":1,"label":"第一条","text":"内容"}]}"""
        val laws = UserLawImport.parse(raw)
        assertEquals(1, laws.size)
        assertEquals("测试法", laws.first().lawName)
        assertEquals("内容", laws.first().articles.first().text)
    }

    @Test
    fun `导入法律数组`() {
        val raw = """[{"law_id":"u1","law_name":"甲法","articles":[]},{"law_id":"u2","law_name":"乙法","articles":[]}]"""
        val laws = UserLawImport.parse(raw)
        assertEquals(2, laws.size)
        assertTrue(laws.any { it.lawName == "乙法" })
    }

    @Test
    fun `导入用户库对象`() {
        val raw = """{"laws":[{"law_id":"u1","law_name":"甲法","articles":[]}],"hiddenLawIds":["n2"]}"""
        assertEquals("甲法", UserLawImport.parse(raw).first().lawName)
    }

    @Test
    fun `导入完整语料对象`() {
        val raw = """{"generatedAt":"x","lawCount":1,"articleCount":0,"laws":[{"law_id":"u1","law_name":"甲法","articles":[]}]}"""
        assertEquals("甲法", UserLawImport.parse(raw).first().lawName)
    }

    @Test
    fun `非法格式返回空列表`() {
        assertTrue(UserLawImport.parse("").isEmpty())
        assertTrue(UserLawImport.parse("不是JSON").isEmpty())
        assertTrue(UserLawImport.parse("""{"foo":"bar"}""").isEmpty())
    }
}
