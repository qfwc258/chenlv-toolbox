package com.wb.mdgw.period

import com.wb.mdgw.notes.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class DeadlineScheduleBridgeTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val preset = LegalPresets.ALL.first()

    private fun computed(endYmd: String, extended: Boolean = false) =
        LegalCalendarEngine.ComputedDeadline(
            startYmd = "2026-01-01",
            countStartYmd = "2026-01-02",
            rawEndYmd = "2026-01-16",
            finalEndYmd = endYmd,
            warnYmd = "2026-01-13",
            extended = extended,
            reasons = if (extended) listOf("末日为休息日") else emptyList(),
            rolloverMode = LegalCalendarEngine.RolloverMode.CIVIL_STATUTORY,
            outsideHolidayCoverage = false,
            verificationStatus = LegalCalendarEngine.VerificationStatus.EXACT
        )

    @Test
    fun title_containsPresetShortLabel() {
        assertTrue(DeadlineScheduleBridge.titleOf(preset).contains(preset.shortLabel))
        assertTrue(DeadlineScheduleBridge.titleOf(preset).contains("届满"))
    }

    @Test
    fun note_keepsStartRawFinalAndRule() {
        val note = DeadlineScheduleBridge.noteOf(preset, computed("2026-01-19", extended = true))
        assertTrue(note.contains("2026-01-02"))
        assertTrue(note.contains("2026-01-16"))
        assertTrue(note.contains("2026-01-19"))
        assertTrue(note.contains("末日为休息日"))
        assertTrue(note.contains(preset.rule))
    }

    @Test
    fun dueAt_isNineAmOfFinalDay() {
        val ts = DeadlineScheduleBridge.dueAtOf("2026-01-19")
        val dt = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ts), zone)
        assertEquals(LocalDate.of(2026, 1, 19), dt.toLocalDate())
        assertEquals(9, dt.hour)
        assertEquals(0, dt.minute)
    }

    @Test
    fun dueAt_invalidDateReturnsZero() {
        assertEquals(0L, DeadlineScheduleBridge.dueAtOf(""))
        assertEquals(0L, DeadlineScheduleBridge.dueAtOf("not-a-date"))
    }

    @Test
    fun buildSchedule_setsTitleNoteAndDueAt() {
        val s = DeadlineScheduleBridge.buildSchedule(preset, computed("2026-01-19"))
        assertEquals(DeadlineScheduleBridge.titleOf(preset), s.title)
        assertEquals(DeadlineScheduleBridge.dueAtOf("2026-01-19"), s.dueAt)
        assertTrue(s.note.contains("起算日"))
    }

    @Test
    fun isDuplicate_sameTitleAndDayOnly() {
        val c = computed("2026-01-19")
        val title = DeadlineScheduleBridge.titleOf(preset)
        val sameDay = Schedule(
            id = "s1", title = title,
            dueAt = DeadlineScheduleBridge.dueAtOf("2026-01-19") + 3600_000L
        )
        val otherDay = Schedule(
            id = "s2", title = title,
            dueAt = DeadlineScheduleBridge.dueAtOf("2026-01-20")
        )
        val otherTitle = Schedule(
            id = "s3", title = "别的期限 届满",
            dueAt = DeadlineScheduleBridge.dueAtOf("2026-01-19")
        )
        assertTrue(DeadlineScheduleBridge.isDuplicate(listOf(sameDay), preset, c))
        assertFalse(DeadlineScheduleBridge.isDuplicate(listOf(otherDay), preset, c))
        assertFalse(DeadlineScheduleBridge.isDuplicate(listOf(otherTitle), preset, c))
        assertFalse(DeadlineScheduleBridge.isDuplicate(emptyList(), preset, c))
    }
}
