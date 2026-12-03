package com.wb.mdgw

import org.junit.Assert.*
import org.junit.Test

class WordFormatStoreTest {

    private fun profile(id: String, name: String) = WordFormatProfile(
        id = id,
        name = name,
        spec = GovDocSpec.COURT_DOC
    )

    @Test
    fun `upsert adds and updates by id`() {
        val all = listOf(profile("1", "甲"), profile("2", "乙"))
        val added = WordFormatOps.upsert(all, profile("3", "丙"))
        assertEquals(listOf("3", "1", "2"), added.map { it.id })

        val updated = WordFormatOps.upsert(added, profile("1", "甲改"))
        assertEquals(listOf("1", "3", "2"), updated.map { it.id })
        assertEquals("甲改", updated.first().name)
        assertEquals(3, updated.size)
    }

    @Test
    fun `remove deletes by id and keeps others`() {
        val all = listOf(profile("1", "甲"), profile("2", "乙"), profile("3", "丙"))
        assertEquals(listOf("1", "3"), WordFormatOps.remove(all, "2").map { it.id })
        assertEquals(all, WordFormatOps.remove(all, "不存在"))
    }

    @Test
    fun `find returns profile by id`() {
        val all = listOf(profile("1", "甲"), profile("2", "乙"))
        assertEquals("乙", WordFormatOps.find(all, "2")?.name)
        assertNull(WordFormatOps.find(all, "不存在"))
    }

    @Test
    fun `newId returns unique ids`() {
        val a = WordFormatOps.newId()
        val b = WordFormatOps.newId()
        assertNotEquals(a, b)
        assertTrue(a.isNotBlank())
    }

    @Test
    fun `fromCurrent trims name and clamps signRightChars`() {
        val p = WordFormatOps.fromCurrent("  我的方案  ", GovDocSpec.GB_STANDARD, "方正小标宋", true, true, 99)
        assertEquals("我的方案", p.name)
        assertEquals(8, p.signRightChars)
        assertTrue(p.smartQuotes)
        assertTrue(p.pageNumber)
    }

    @Test
    fun `toOptions reflects profile fields`() {
        val p = WordFormatProfile(
            id = "1", name = "测试",
            spec = GovDocSpec.GOV_OFFICIAL,
            titleFont = "自定义标题体",
            smartQuotes = true,
            pageNumber = true,
            signRightChars = 2
        )
        val o = p.toOptions()
        assertEquals("自定义标题体", o.mainTitleFont)
        assertEquals(GovDocSpec.GOV_OFFICIAL, o.spec)
        assertTrue(o.smartQuotes)
        assertTrue(o.pageNumber)
        assertEquals(2, o.signRightChars)
    }

    @Test
    fun `title font falls back to spec when blank`() {
        val p = WordFormatProfile(id = "1", name = "测试", spec = GovDocSpec.COURT_DOC, titleFont = "")
        assertEquals(GovDocSpec.COURT_DOC.mainTitleFont, p.toOptions().mainTitleFont)
    }

    @Test
    fun `summary contains spec name font and line spacing`() {
        val s = profile("1", "甲").summary()
        assertTrue(s.contains("诉讼文书"))
        assertTrue(s.contains("仿宋"))
        assertTrue(s.contains("行距"))
    }
}
