package com.wb.mdgw.docgen

/**
 * 生成文书模块的字段联动规则（纯 JVM、无 Android 依赖，可单测）。
 *
 * 目前只有一条：民事法援下「案由 → 委托项目」联动。
 * 法援授权委托书的委托项目是固定选项：一般民事为（三），劳动争议为（六）。
 * 用户在表单里改动案由时自动带出对应委托项目；用户仍可手动改委托项目
 * （联动只在案由值发生变化的那一刻触发，之后不再覆盖手改结果）。
 */
object DocGenFieldRules {

    const val KEY_CAUSE = "anyou"
    const val KEY_ENTRUST_ITEM = "wtxm"

    /** 一般民事法援的委托项目 */
    const val ENTRUST_COMMON = "（三）"
    /** 劳动争议民事法援的委托项目 */
    const val ENTRUST_LABOR = "（六）"

    /**
     * 案由是否属于劳动争议：包含「劳动」二字即认定
     * （劳动争议纠纷 / 劳动合同纠纷 / 追索劳动报酬纠纷 等）。
     */
    fun isLaborCause(cause: String): Boolean = cause.contains("劳动")

    /** 某案由下民事法援应使用的委托项目值 */
    fun entrustItemForCause(cause: String): String =
        if (isLaborCause(cause)) ENTRUST_LABOR else ENTRUST_COMMON

    /**
     * 案由变化时联动民事法援的委托项目，返回新列表（不修改入参）。
     *
     * - 仅民事法援（[CaseTypeStore.ID_CIVIL_AID]）生效，其它类型原样返回；
     * - 案由值前后相同 → 不联动，避免覆盖用户手改的委托项目；
     * - 案由变化且表单里存在 wtxm 字段 → 按案由设为（六）/（三）；
     * - wtxm 字段不存在（被用户删除）→ 不凭空新增字段。
     */
    fun applyEntrustLink(
        oldLines: List<RuleLine>,
        newLines: List<RuleLine>,
        caseTypeId: String
    ): List<RuleLine> {
        if (caseTypeId != CaseTypeStore.ID_CIVIL_AID) return newLines
        val oldCause = oldLines.firstOrNull { it.isField && it.key == KEY_CAUSE }?.value.orEmpty()
        val newCause = newLines.firstOrNull { it.isField && it.key == KEY_CAUSE }?.value.orEmpty()
        if (oldCause == newCause) return newLines
        val target = entrustItemForCause(newCause)
        var changed = false
        val out = newLines.map { line ->
            if (line.isField && line.key == KEY_ENTRUST_ITEM && line.value != target) {
                changed = true
                line.copy(value = target)
            } else line
        }
        return if (changed) out else newLines
    }
}
