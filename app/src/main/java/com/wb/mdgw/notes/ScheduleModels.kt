package com.wb.mdgw.notes

import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 日程：带日期时间的备忘；独立于便签存储，不与便签互相污染。 */
@Serializable
data class Schedule(
    val id: String,
    val title: String = "",
    val note: String = "",
    /** 日程时间（毫秒）；0 表示未设时间 */
    val dueAt: Long = 0L,
    val done: Boolean = false,
    /** 写入系统日历后的事件 id；V1 仅记录，不做删除同步 */
    val calendarEventId: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class ScheduleStoreData(
    val schedules: List<Schedule> = emptyList()
)

enum class ScheduleGroup(val label: String) {
    OVERDUE("逾期"), TODAY("今天"), TOMORROW("明天"), LATER("之后"), DONE("已完成")
}

data class ScheduleSection(val group: ScheduleGroup, val items: List<Schedule>)

/** 按 id 去重，保留首次出现（列表按时间排序，首条最早到期） */
fun List<Schedule>.dedupeById(): List<Schedule> = distinctBy { it.id }

/** 按 id 更新；不存在则插到最前 */
fun List<Schedule>.upsert(item: Schedule): List<Schedule> =
    (listOf(item) + this.filter { it.id != item.id }).dedupeById()

private val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
private fun dayKey(ts: Long): String = dayFormat.format(Date(ts))

private fun daysBetween(from: Long, to: Long): Int {
    val a = dayFormat.parse(dayKey(from))?.time ?: from
    val b = dayFormat.parse(dayKey(to))?.time ?: to
    return ((b - a) / 86_400_000L).toInt()
}

/** 倒计时文案：未设时间 / 今天 / 明天 / 还有 N 天 / 已逾期 N 天 / 已完成 */
fun Schedule.countdown(now: Long = System.currentTimeMillis()): String {
    if (done) return "已完成"
    if (dueAt <= 0L) return "未设时间"
    val diff = daysBetween(now, dueAt)
    return when {
        diff < 0 -> "已逾期 ${-diff} 天"
        diff == 0 -> "今天"
        diff == 1 -> "明天"
        else -> "还有 $diff 天"
    }
}

/** 按「逾期 / 今天 / 明天 / 之后 / 已完成」分组；空分组不输出 */
fun List<Schedule>.groupByStatus(now: Long = System.currentTimeMillis()): List<ScheduleSection> {
    val today = dayKey(now)
    val tomorrowCal = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, 1)
    }
    val tomorrow = dayKey(tomorrowCal.timeInMillis)
    val pending = filter { !it.done }.sortedBy { it.dueAt }
    val groups = listOf(
        ScheduleGroup.OVERDUE to pending.filter { it.dueAt > 0 && dayKey(it.dueAt) < today },
        ScheduleGroup.TODAY to pending.filter { it.dueAt > 0 && dayKey(it.dueAt) == today },
        ScheduleGroup.TOMORROW to pending.filter { it.dueAt > 0 && dayKey(it.dueAt) == tomorrow },
        ScheduleGroup.LATER to pending.filter { it.dueAt <= 0 || dayKey(it.dueAt) > tomorrow },
        ScheduleGroup.DONE to filter { it.done }.sortedByDescending { it.dueAt }
    )
    return groups.map { (group, items) -> ScheduleSection(group, items) }.filter { it.items.isNotEmpty() }
}
