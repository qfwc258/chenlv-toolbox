package com.wb.mdgw.cases

import com.wb.mdgw.docgen.FieldDoc
import com.wb.mdgw.elementdoc.PartyFillEngine
import kotlinx.serialization.Serializable

/**
 * 案件档案 · 一个当事人条目。
 *
 * roleTag 直接沿用要素式文书官方主体标签（plaintiff_person / plaintiff_org /
 * defendant_person / defendant_org / agent 等），数据复用 [PartyFillEngine.Data]，
 * 这样档案填一次，要素式文书与生成文书都能按同一套结构带入。
 */
@Serializable
data class PartyEntry(
    val roleTag: String = "",
    val data: PartyFillEngine.Data = PartyFillEngine.Data()
) {
    /** 卡片显示名：姓名优先，其次单位，最后回退为角色名 */
    val displayName: String
        get() = data.name.ifBlank {
            data.workUnit.ifBlank {
                ROLE_OPTIONS.firstOrNull { it.first == roleTag }?.second ?: "未命名当事人"
            }
        }

    /** 是否法人 / 非法人组织 */
    val isOrg: Boolean get() = roleTag.contains("org")
}

/**
 * 案件档案：案名 / 案号 / 案由 + 若干当事人。
 */
@Serializable
data class CaseProfile(
    val id: String = "",
    val name: String = "",
    val caseNo: String = "",
    val cause: String = "",
    val parties: List<PartyEntry> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    val displayName: String get() = name.ifBlank { "未命名案件" }

    val partySummary: String
        get() {
            if (parties.isEmpty()) return "暂无当事人"
            val head = parties.take(3).joinToString("、") { it.displayName }
            return if (parties.size > 3) "$head 等 ${parties.size} 人" else head
        }

    /** 按角色族筛选当事人（原告/申请人同族，被告/被执行人同族） */
    fun partiesFor(roleTag: String): List<PartyEntry> =
        parties.filter { roleFamily(it.roleTag) == roleFamily(roleTag) }

    companion object {
        fun create(name: String, caseNo: String = "", cause: String = ""): CaseProfile {
            val now = System.currentTimeMillis()
            return CaseProfile(
                id = "case_${now}_${(0..9999).random()}",
                name = name.trim(),
                caseNo = caseNo.trim(),
                cause = cause.trim(),
                createdAt = now,
                updatedAt = now
            )
        }
    }
}

/** 档案里可选的官方主体标签（显示名与 roleTag 配对） */
val ROLE_OPTIONS: List<Pair<String, String>> = listOf(
    "plaintiff_person" to "原告 / 申请执行人（自然人）",
    "plaintiff_org" to "原告 / 申请执行人（法人）",
    "defendant_person" to "被告 / 被执行人（自然人）",
    "defendant_org" to "被告 / 被执行人（法人）",
    "third_person" to "第三人（自然人）",
    "third_org" to "第三人（法人）",
    "agent" to "委托诉讼代理人"
)

/**
 * 角色归一化：把「原告/申请执行人」「被告/被执行人」这类同义角色归到同一族，
 * 便于档案里存的一方供多份文书复用（如同一自然人在起诉状是原告、在执行申请书是申请执行人）。
 */
fun roleFamily(roleTag: String): String {
    val r = roleTag.lowercase()
    val isOrg = r.contains("org")
    return when {
        r.contains("agent") -> "agent"
        r.contains("plaintiff") || r.contains("applicant") || r.contains("petitioner") || r.contains("creditor") ->
            if (isOrg) "claimant_org" else "claimant_person"
        r.contains("defendant") || r.contains("respondent") || r.contains("debtor") ->
            if (isOrg) "respondent_org" else "respondent_person"
        r.contains("third") -> if (isOrg) "third_org" else "third_person"
        else -> r
    }
}

/**
 * 把档案带入生成文书字段表。
 *
 * 只映射 6 个高频字段（拼音 key，见 FieldLabels），其余字段保留原值由用户手填：
 * 委托人 / 委托人身份证 / 委托人住址 / 委托人电话 / 案由 / 案号。
 * 空值不覆盖，避免清掉用户已填内容。
 *
 * @return 改写后的 [FieldDoc] 与实际改写的字段数
 */
fun applyProfileToFieldDoc(
    doc: FieldDoc,
    profile: CaseProfile,
    party: PartyEntry?
): Pair<FieldDoc, Int> {
    val wanted = LinkedHashMap<String, String>()
    if (party != null) {
        val d = party.data
        if (d.name.isNotBlank()) wanted["weitr"] = d.name.trim()
        if (d.idNumber.isNotBlank()) wanted["wtrsfz"] = d.idNumber.trim()
        if (d.domicile.isNotBlank()) wanted["wtrzz"] = d.domicile.trim()
        if (d.phone.isNotBlank()) wanted["wtrdh"] = d.phone.trim()
    }
    if (profile.cause.isNotBlank()) wanted["anyou"] = profile.cause.trim()
    if (profile.caseNo.isNotBlank()) wanted["anhao"] = profile.caseNo.trim()

    var changed = 0
    val lines = doc.lines.map { line ->
        val newValue = if (line.isField) wanted[line.key] else null
        if (!newValue.isNullOrBlank()) {
            changed++
            if (line.value == newValue) line else line.copy(value = newValue)
        } else line
    }
    return doc.copy(lines = lines) to changed
}
