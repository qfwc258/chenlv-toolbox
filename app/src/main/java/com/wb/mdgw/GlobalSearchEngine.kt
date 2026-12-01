package com.wb.mdgw

/**
 * 全局搜索的统一结果项（纯 JVM，便于单测）。
 *
 * kind 决定点击行为，由 MainActivity 统一分发：
 *  - route        → 打开功能页（target = Route.name）
 *  - template     → 打开要素式文书填表页（target = templateId）
 *  - note         → 打开便签详情（target = noteId）
 *  - schedule     → 打开日程编辑（target = scheduleId）
 *  - recent       → 打开最近文件（target = uri 字符串）
 *  - law_query    → 跳法律查询并带入关键词（target = 关键词）
 */
data class GlobalSearchItem(
    val kind: String,
    val title: String,
    val subtitle: String = "",
    val target: String = "",
    val section: String
)

/** 按分组顺序展示；每组内按命中位置排序（标题命中优先于副标题命中） */
fun List<GlobalSearchItem>.sortedForDisplay(query: String): List<GlobalSearchItem> {
    val q = query.trim()
    val order = SECTION_ORDER.mapIndexed { i, s -> s to i }.toMap()
    return sortedWith(
        compareBy<GlobalSearchItem> { order[it.section] ?: 99 }
            .thenBy { if (it.title.contains(q, true)) 0 else 1 }
            .thenBy { it.title }
    )
}

/** 关键词是否命中标题或副标题（大小写不敏感） */
fun GlobalSearchItem.matches(query: String): Boolean {
    val q = query.trim()
    return q.isBlank() || title.contains(q, true) || subtitle.contains(q, true)
}

val SECTION_ORDER = listOf("功能", "要素式文书", "便签 / 日程", "最近文件", "法律查询")
