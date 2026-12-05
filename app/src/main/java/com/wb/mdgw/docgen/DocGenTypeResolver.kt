package com.wb.mdgw.docgen

/**
 * 生成文书：根据 AI 返回的 JSON 字段内容，自动识别应填入的「文书类型（表格类型）」。
 *
 * 纯 JVM 逻辑（无 Android 依赖），可单测。识别优先级：
 *  1. 模型在 JSON 顶层显式给出的 docType（code 或显示名）——最可靠；
 *  2. 字段 key 与各类型默认字段的命中率 + 类型独有字段加权；
 *  3. leib / jied / htbh / bianh 等字段值特征（刑事 vs 民事、委托 vs 法援）；
 *  4. 都不足以区分时保持当前类型，绝不误切。
 */
object DocGenTypeResolver {

    /** 一个可识别的文书类型（由调用方从 DocTypeStore + DefaultFields 构造） */
    data class Candidate(
        val code: String,
        val label: String,
        val caseTypeId: String,
        val keys: Set<String>
    )

    data class Resolution(
        /** 建议的目标类型 code；无法识别时为 currentCode */
        val code: String,
        /** 0~1 置信度 */
        val confidence: Float,
        /** 人类可读的识别依据，供 Toast / 日志 */
        val reason: String,
        /** 是否建议从 currentCode 切走 */
        val shouldSwitch: Boolean
    )

    private const val MIN_CONFIDENCE = 0.45f
    private const val MIN_MARGIN = 0.08f
    private const val EXCLUSIVE_BONUS = 0.12f
    private const val VALUE_BONUS = 0.20f

    fun resolve(
        docType: String,
        jsonValues: Map<String, String>,
        candidates: List<Candidate>,
        currentCode: String
    ): Resolution {
        if (candidates.isEmpty()) return Resolution(currentCode, 0f, "无可识别的文书类型", false)

        val hint = docType.trim()
        if (hint.isNotBlank()) {
            candidates.firstOrNull { it.code.equals(hint, true) || it.label == hint }?.let {
                return Resolution(it.code, 1f, "模型指定「${it.label}」", it.code != currentCode)
            }
            // 模型只写了类型名的一部分（如「法援刑」/「刑事」），唯一命中才采纳
            if (hint.length >= 2) {
                val fuzzy = candidates.filter { hint in it.label || it.label in hint }
                if (fuzzy.size == 1) {
                    val it = fuzzy.first()
                    return Resolution(it.code, 0.95f, "模型指向「${it.label}」", it.code != currentCode)
                }
            }
        }

        val rawKeys = jsonValues.keys.map { FieldLabels.baseKey(it.trim()) }.filter { it.isNotBlank() }.toSet()
        if (rawKeys.isEmpty()) return Resolution(currentCode, 0f, "JSON 未含字段", false)

        val normalized = candidates.associateWith { c -> c.keys.map { FieldLabels.baseKey(it) }.toSet() }
        val scored = candidates.map { c ->
            val cKeys = normalized.getValue(c)
            val matched = rawKeys intersect cKeys
            val coverage = matched.size.toFloat() / rawKeys.size
            val others = candidates.filter { it.code != c.code }.flatMap { normalized.getValue(it) }.toSet()
            val exclusive = matched - others
            // 不在此处截断到 1：覆盖率满分时仍需靠 valueBonus 拉开刑/民、委托/法援的差距
            val score = coverage + exclusive.size * EXCLUSIVE_BONUS + valueBonus(c.caseTypeId, jsonValues)
            Scored(c, score, matched, exclusive)
        }.sortedByDescending { it.score }

        val best = scored.first()
        val second = scored.getOrNull(1)
        if (best.score < MIN_CONFIDENCE)
            return Resolution(currentCode, best.score.coerceIn(0f, 1f), "字段特征不足（${(best.score * 100).toInt()}%）", false)
        if (second != null && best.score - second.score < MIN_MARGIN)
            return Resolution(currentCode, best.score.coerceIn(0f, 1f), "类型特征接近，保持当前表格", false)

        val detail = buildString {
            append("字段命中「${best.candidate.label}」")
            if (best.exclusive.isNotEmpty()) append("（特征字段 ${best.exclusive.take(3).joinToString("、")}）")
        }
        return Resolution(best.candidate.code, best.score.coerceIn(0f, 1f), detail, best.candidate.code != currentCode)
    }

    private data class Scored(
        val candidate: Candidate,
        val score: Float,
        val matched: Set<String>,
        val exclusive: Set<String>
    )

    /**
     * 字段值特征：leib=刑事/民事、jied=审查起诉/一审、htbh/wtrq/fxgz 有值=委托、bianh 含「援」=法援。
     * 与刑/民、委托/法援两组互斥判定，方向矛盾时扣回。
     */
    private fun valueBonus(caseTypeId: String, values: Map<String, String>): Float {
        val leib = values["leib"].orEmpty()
        val jied = values["jied"].orEmpty()
        val criminal = "刑事" in leib || listOf("审查起诉", "侦查", "起诉", "逮捕", "看守所").any { it in jied }
        val civil = "民事" in leib || listOf("一审", "二审", "执行", "调解").any { it in jied }
        val entrust = listOf("htbh", "wtrq", "fxgz").any { !values[it].isNullOrBlank() }
        val aid = values["bianh"]?.let { "援" in it } == true

        var bonus = 0f
        if (criminal && "criminal" in caseTypeId) bonus += VALUE_BONUS
        if (civil && "civil" in caseTypeId) bonus += VALUE_BONUS
        if (entrust && "entrust" in caseTypeId) bonus += VALUE_BONUS
        if (aid && "aid" in caseTypeId) bonus += VALUE_BONUS * 0.75f
        if (criminal && "civil" in caseTypeId) bonus -= VALUE_BONUS
        if (civil && "criminal" in caseTypeId) bonus -= VALUE_BONUS
        if (entrust && "aid" in caseTypeId) bonus -= VALUE_BONUS
        if (aid && "entrust" in caseTypeId) bonus -= VALUE_BONUS * 0.75f
        return bonus
    }
}
