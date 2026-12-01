package com.wb.mdgw.cases

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

/**
 * 案件档案落盘：单个 `case_profiles.json`，与便签 / 日程 / 批量快照各文件独立。
 * 读写失败静默，不影响任何编辑流程。
 */
object CaseProfileStore : JsonFileStore<List<CaseProfile>>() {
    override val fileName: String = "case_profiles.json"
    override fun serializer(): KSerializer<List<CaseProfile>> = ListSerializer(CaseProfile.serializer())

    fun load(context: Context): List<CaseProfile> =
        read(context).orEmpty().sortedByDescending { it.updatedAt }

    fun save(context: Context, items: List<CaseProfile>) = write(context, items)

    /** 新增或覆盖一份档案，返回置顶后的完整列表 */
    fun upsert(context: Context, profile: CaseProfile): List<CaseProfile> {
        val now = System.currentTimeMillis()
        val updated = profile.copy(updatedAt = now)
        val all = load(context).filterNot { it.id == updated.id }.toMutableList()
        all.add(0, updated)
        save(context, all)
        return all
    }

    fun remove(context: Context, id: String): List<CaseProfile> {
        val all = load(context).filterNot { it.id == id }
        save(context, all)
        return all
    }
}
