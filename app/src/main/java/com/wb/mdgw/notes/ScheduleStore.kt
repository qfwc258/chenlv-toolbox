package com.wb.mdgw.notes

import android.content.Context
import com.wb.mdgw.JsonFileStore
import java.util.Calendar
import java.util.UUID

/** 日程本地持久化：独立 JSON 文件，与便签数据完全隔离（应用私有目录，读写失败静默）。 */
object ScheduleStore : JsonFileStore<ScheduleStoreData>() {
    override val fileName = "schedules.json"
    override fun serializer() = ScheduleStoreData.serializer()

    fun load(context: Context): List<Schedule> =
        read(context)?.schedules?.dedupeById()?.sortedBy { it.dueAt } ?: emptyList()

    fun save(context: Context, items: List<Schedule>) {
        write(context, ScheduleStoreData(items.dedupeById()))
    }

    /** 新建日程：默认今天 09:00 */
    fun newSchedule(title: String = "", note: String = ""): Schedule {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return Schedule(
            id = UUID.randomUUID().toString(),
            title = title,
            note = note,
            dueAt = cal.timeInMillis,
            updatedAt = System.currentTimeMillis()
        )
    }
}
