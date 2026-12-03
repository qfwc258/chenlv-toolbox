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
        // 按 minRows 预留空槽位：外部模型须在字段清单里看到足够的 ev_N_* key，
        // 才敢把原文里的多条证据逐条输出；空槽位 current 为空，写回时由 withApplied 自动扩容。
        val slots = maxOf(form.items.size, form.minRows.coerceIn(0, 200))
        repeat(slots) { i ->
            val item = form.items.getOrNull(i)
            add(AiFillCore.FillField(evidenceKey(i, NAME), "证据${i + 1} · 名称", item?.name.orEmpty()))
            add(AiFillCore.FillField(evidenceKey(i, PAGES), "证据${i + 1} · 页数", item?.pages.orEmpty()))
            add(AiFillCore.FillField(evidenceKey(i, PURPOSE), "证据${i + 1} · 证明目的", item?.purpose.orEmpty()))
            add(AiFillCore.FillField(evidenceKey(i, SOURCE), "证据${i + 1} · 证据来源", item?.source.orEmpty()))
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

    /**
     * 证据目录专用合并：放行所有 `ev_<序号>_<字段>` 动态 key，不受当前字段清单限制。
     * 通用 mergeValues 用「当前 fields 的 key 集合」做白名单，会把 AI 新识别出的
     * 第 N 条证据（超出当前条目数）整条丢弃；这里只校验 key 格式 + selected + overwrite + 空值，
     * 让 withApplied 的自动扩容真正生效。
     */
    fun mergeDynamic(
        form: EvidenceForm,
        result: AiFillCore.AiFillResult,
        selectedKeys: Set<String>? = null,
        overwrite: Boolean = false
    ): AiFillCore.MergeOutcome {
        val applied = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val values = LinkedHashMap<String, String>()
        for ((key, raw) in result.values) {
            val v = raw.trim()
            if (v.isBlank() || !isEvidenceKey(key)) { skipped += key; continue }
            if (selectedKeys != null && key !in selectedKeys) { skipped += key; continue }
            if (!overwrite && currentValue(form, key).isNotBlank()) { skipped += key; continue }
            values[key] = v
            applied += key
        }
        return AiFillCore.MergeOutcome(values, applied, skipped)
    }

    /** key 是否为证据目录认可的字段：submitter / date / ev_<序号>_<四字段之一> */
    private fun isEvidenceKey(key: String): Boolean {
        if (key == TITLE || key == DATE) return true
        val parts = key.split("_")
        if (parts.size != 3 || parts[0] != "ev") return false
        if (parts[1].toIntOrNull() == null) return false
        return parts[2] in setOf(NAME, PAGES, PURPOSE, SOURCE)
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
