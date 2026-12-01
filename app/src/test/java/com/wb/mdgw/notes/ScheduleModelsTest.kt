package com.wb.mdgw.notes

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** 日程模型：分组、倒计时、去重与旧数据兼容。 */
class ScheduleModelsTest {

    private fun at(dayOffset: Int, hour: Int = 9): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, dayOffset)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun `countdown covers overdue today tomorrow later and done`() {
        val now = System.currentTimeMillis()
        assertEquals("今天", Schedule("a", dueAt = at(0)).countdown(now))
        assertEquals("明天", Schedule("b", dueAt = at(1)).countdown(now))
        assertEquals("还有 3 天", Schedule("c", dueAt = at(3)).countdown(now))
        assertEquals("已逾期 2 天", Schedule("d", dueAt = at(-2)).countdown(now))
        assertEquals("已完成", Schedule("e", dueAt = at(-2), done = true).countdown(now))
        assertEquals("未设时间", Schedule("f").countdown(now))
    }

    @Test
    fun `groupByStatus splits by day and keeps done last`() {
        val now = System.currentTimeMillis()
        val list = listOf(
            Schedule("later", dueAt = at(5)),
            Schedule("overdue", dueAt = at(-2)),
            Schedule("done", dueAt = at(0), done = true),
            Schedule("today", dueAt = at(0, 18)),
            Schedule("tomorrow", dueAt = at(1)),
            Schedule("none", dueAt = 0)
        )
        val groups = list.groupByStatus(now)
        assertEquals(
            listOf("逾期", "今天", "明天", "之后", "已完成"),
            groups.map { it.group.label }
        )
        assertEquals(listOf("overdue"), groups[0].items.map { it.id })
        assertEquals(listOf("today"), groups[1].items.map { it.id })
        assertEquals(listOf("tomorrow"), groups[2].items.map { it.id })
        assertEquals(setOf("later", "none"), groups[3].items.map { it.id }.toSet())
        assertEquals(listOf("done"), groups[4].items.map { it.id })
    }

    @Test
    fun `groupByStatus omits empty groups`() {
        val groups = listOf(Schedule("a", dueAt = at(1))).groupByStatus()
        assertEquals(listOf("明天"), groups.map { it.group.label })
    }

    @Test
    fun `dedupeById and upsert keep single entry per id`() {
        val a = Schedule("a", title = "A", dueAt = 1)
        val list = listOf(a, a.copy(title = "旧副本"))
        assertEquals(1, list.dedupeById().size)
        val updated = list.upsert(a.copy(title = "A2"))
        assertEquals(1, updated.size)
        assertEquals("A2", updated[0].title)
        val inserted = updated.upsert(Schedule("b", title = "B"))
        assertEquals(2, inserted.size)
        assertEquals("b", inserted[0].id)
    }

    @Test
    fun `old schedule json without new fields stays readable`() {
        val json = Json { ignoreUnknownKeys = true }
        val s = json.decodeFromString<Schedule>("""{"id":"x","title":"旧日程"}""")
        assertEquals("旧日程", s.title)
        assertEquals(0L, s.dueAt)
        assertEquals(false, s.done)
        assertEquals(0L, s.calendarEventId)
        assertTrue(s.countdown().contains("未设时间"))
    }
}
