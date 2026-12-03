package com.wb.mdgw.prompt

import org.junit.Assert.*
import org.junit.Test

class PromptStoreTest {

    private fun p(id: String, title: String) = SavedPrompt(id = id, title = title, content = "内容-$title")

    @Test
    fun `upsert adds and puts updated item on top`() {
        val all = listOf(p("1", "甲"), p("2", "乙"))
        val next = PromptOps.upsert(all, p("3", "丙"))
        assertEquals(listOf("3", "1", "2"), next.map { it.id })

        val updated = PromptOps.upsert(next, p("1", "甲改"))
        assertEquals(listOf("1", "3", "2"), updated.map { it.id })
        assertEquals("甲改", updated.first().title)
        assertEquals(3, updated.size) // 同 id 更新不重复
    }

    @Test
    fun `remove deletes by id and keeps others`() {
        val all = listOf(p("1", "甲"), p("2", "乙"), p("3", "丙"))
        val next = PromptOps.remove(all, "2")
        assertEquals(listOf("1", "3"), next.map { it.id })
        assertEquals(all, PromptOps.remove(all, "不存在"))
    }

    @Test
    fun `newId returns unique ids`() {
        val a = PromptOps.newId()
        val b = PromptOps.newId()
        assertNotEquals(a, b)
        assertTrue(a.isNotBlank())
    }

    @Test
    fun `findAll is case insensitive and non overlapping`() {
        assertEquals(3, PromptOps.findAll("abABabc", "ab").size)
        assertEquals(listOf(0 until 2, 2 until 4, 4 until 6), PromptOps.findAll("abABabc", "ab"))
        assertTrue(PromptOps.findAll("abc", "").isEmpty())
    }

    @Test
    fun `replaceRange and replaceAll`() {
        val (one, cursor) = PromptOps.replaceRange("abcdef", 1 until 3, "XX")
        assertEquals("aXXdef", one)
        assertEquals(3, cursor)

        val (all, count) = PromptOps.replaceAll("abABab", "ab", "Z")
        assertEquals("ZZZ", all)
        assertEquals(3, count)
    }
}
