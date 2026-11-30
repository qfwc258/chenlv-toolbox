package com.wb.mdgw.catalog

import com.wb.mdgw.aifill.AiFillCore
import com.wb.mdgw.aifill.AiFormAdapter

/**
 * 证据目录的 AI 填表字段映射（纯 JVM 可单测）。
 *
 * 证据目录是「动态条目列表」：每条证据 4 个字段（名称/页数/证明目的/来源），
 * 另加提交人、日期两个公共字段。字段 key 用 `ev_<序号>_<字段>` 稳定标识，
 * AI 按 key 返回后由 [applyToForm] 按序号归位（超出当前条目数自动扩容）。
 */
object CatalogAiFillMapping {

    const val TITLE = "submitter"
    const val DATE = "date"
    const val NAME = "name"
    const val PAGES = "pages"
    const val PURPOSE = "purpose"
    const val SOURCE = "source"

    private val LABELS = mapOf(
        NAME to "证据名称", PAGES to "页数", PURPOSE to "证明目的", SOURCE to "证据来源"
    )

    fun evidenceKey(index: Int, field: String) = "ev_${index}_$field"

    fun fields(form: EvidenceForm): List<AiFillCore.FillField> = buildList {
        add(AiFillCore.FillField(TITLE, "提交人", form.submitter))
        add(AiFillCore.FillField(DATE, "落款日期", form.date))
        form.items.forEachIndexed { i, item ->
            add(AiFillCore.FillField(evidenceKey(i, NAME), "证据${i + 1} · 名称", item.name))
            add(AiFillCore.FillField(evidenceKey(i, PAGES), "证据${i + 1} · 页数", item.pages))
            add(AiFillCore.FillField(evidenceKey(i, PURPOSE), "证据${i + 1} · 证明目的", item.purpose))
            add(AiFillCore.FillField(evidenceKey(i, SOURCE), "证据${i + 1} · 证据来源", item.source))
        }
    }

    /** 获取字段当前值（用于恢复被清空的 AI 值判断） */
    fun currentValue(form: EvidenceForm, key: String): String {
        if (key == TITLE) return form.submitter
        if (key == DATE) return form.date
        val parts = key.split("_")
        if (parts.size != 3 || parts[0] != "ev") return ""
        val i = parts[1].toIntOrNull() ?: return ""
        val item = form.items.getOrNull(i) ?: return ""
        return when (parts[2]) {
            NAME -> item.name
            PAGES -> item.pages
            PURPOSE -> item.purpose
            SOURCE -> item.source
            else -> ""
        }
    }

    /** 构造带 AI 值写回的表单副本（返回新表单 + 实际写入的字段 key） */
    fun withApplied(form: EvidenceForm, values: Map<String, String>): Pair<EvidenceForm, Set<String>> {
        var submitter = form.submitter
        var date = form.date
        val items = form.items.toMutableList()
        val applied = mutableSetOf<String>()
        values[TITLE]?.let { submitter = it; applied += TITLE }
        values[DATE]?.let { date = it; applied += DATE }
        values.forEach { (key, value) ->
            val parts = key.split("_")
            if (parts.size != 3 || parts[0] != "ev") return@forEach
            val i = parts[1].toIntOrNull() ?: return@forEach
            while (items.size <= i) items += EvidenceItem()
            items[i] = when (parts[2]) {
                NAME -> items[i].copy(name = value)
                PAGES -> items[i].copy(pages = value)
                PURPOSE -> items[i].copy(purpose = value)
                SOURCE -> items[i].copy(source = value)
                else -> return@forEach
            }
            applied += key
        }
        return form.copy(submitter = submitter, date = date, items = items.toList()) to applied
    }
}
