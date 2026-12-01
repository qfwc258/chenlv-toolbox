package com.wb.mdgw.period

import com.wb.mdgw.notes.Schedule
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 期间计算结果 → 日程 的桥接（纯 JVM，便于单测）。
 *
 * 期限届满日 09:00 作为日程时间；备注保留起算日、理论届满日、顺延依据与法条，
 * 便于日后在便签 · 日程里回看当时为什么算到这一天。
 */
object DeadlineScheduleBridge {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** 标题：模板短标签 + 届满，如「判决上诉 15日 届满」 */
    fun titleOf(preset: LegalPreset): String = "${preset.shortLabel} 届满".trim()

    /** 备注：起算日 / 理论届满日 / 顺延依据 / 法条原文 */
    fun noteOf(preset: LegalPreset, c: LegalCalendarEngine.ComputedDeadline): String = buildString {
        appendLine("起算日：${c.countStartYmd}")
        appendLine("理论届满日：${c.rawEndYmd}")
        appendLine("最终届满日：${c.finalEndYmd}")
        if (c.extended && c.reasons.isNotEmpty()) {
            appendLine("顺延依据：${c.reasons.joinToString("、")}")
        }
        append("依据：${preset.rule}")
    }

    /** 届满日 09:00 的时间戳；日期非法时返回 0 */
    fun dueAtOf(finalEndYmd: String): Long = runCatching {
        val date = LocalDate.parse(finalEndYmd)
        LocalDateTime.of(date, java.time.LocalTime.of(9, 0))
            .atZone(zone).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    /** 生成一条待写入的日程（id 由调用方落盘时赋予） */
    fun buildSchedule(
        preset: LegalPreset,
        c: LegalCalendarEngine.ComputedDeadline,
        now: Long = System.currentTimeMillis()
    ): Schedule = Schedule(
        id = "",
        title = titleOf(preset),
        note = noteOf(preset, c),
        dueAt = dueAtOf(c.finalEndYmd),
        updatedAt = now
    )

    /** 同标题 + 同届满日视为同一条，避免重复加入 */
    fun isDuplicate(
        existing: List<Schedule>,
        preset: LegalPreset,
        c: LegalCalendarEngine.ComputedDeadline
    ): Boolean {
        val title = titleOf(preset)
        val day = runCatching { LocalDate.parse(c.finalEndYmd) }.getOrNull() ?: return false
        return existing.any { s ->
            if (s.title != title || s.dueAt <= 0L) return@any false
            runCatching { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(s.dueAt), zone).toLocalDate() }
                .getOrNull() == day
        }
    }
}
