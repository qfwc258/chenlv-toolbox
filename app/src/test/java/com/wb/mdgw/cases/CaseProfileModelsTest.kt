package com.wb.mdgw.cases

import com.wb.mdgw.docgen.FieldDoc
import com.wb.mdgw.docgen.RuleLine
import com.wb.mdgw.elementdoc.PartyFillEngine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaseProfileModelsTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun party(role: String, name: String, id: String = "", phone: String = "", domicile: String = "") =
        PartyEntry(
            roleTag = role,
            data = PartyFillEngine.Data(name = name, idNumber = id, phone = phone, domicile = domicile)
        )

    @Test
    fun roleFamily_groupsEquivalentPartyRoles() {
        assertEquals("claimant_person", roleFamily("plaintiff_person"))
        assertEquals("claimant_person", roleFamily("applicant_person"))
        assertEquals("claimant_org", roleFamily("applicant_org"))
        assertEquals("respondent_person", roleFamily("defendant_person"))
        assertEquals("respondent_person", roleFamily("respondent_person"))
        assertEquals("agent", roleFamily("agent"))
    }

    @Test
    fun partiesFor_matchesAcrossEquivalentRoles() {
        val profile = CaseProfile(
            id = "c1",
            name = "张三案",
            parties = listOf(
                party("plaintiff_person", "张三"),
                party("defendant_org", "某公司"),
                party("agent", "李律师")
            )
        )
        val found = profile.partiesFor("applicant_person")
        assertEquals(1, found.size)
        assertEquals("张三", found.first().data.name)
        assertTrue(profile.partiesFor("respondent_org").any { it.data.name == "某公司" })
        assertEquals(0, profile.partiesFor("third_person").size)
    }

    @Test
    fun serialization_roundTripKeepsAllPartyFields() {
        val profile = CaseProfile.create("张三诉李四", "（2026）京01民初1号", "合同纠纷").copy(
            parties = listOf(party("plaintiff_person", "张三", "110101199001011234", "13800000000", "北京市朝阳区"))
        )
        val encoded = json.encodeToString(ListSerializer(CaseProfile.serializer()), listOf(profile))
        val decoded = json.decodeFromString(ListSerializer(CaseProfile.serializer()), encoded).first()
        assertEquals(profile.name, decoded.name)
        assertEquals(profile.caseNo, decoded.caseNo)
        assertEquals(profile.parties.first().data.idNumber, decoded.parties.first().data.idNumber)
        assertEquals(profile.parties.first().data.domicile, decoded.parties.first().data.domicile)
    }

    @Test
    fun legacyJsonWithoutParties_loadsWithDefaults() {
        val legacy = """[{"id":"old","name":"旧案件"}]"""
        val decoded = json.decodeFromString(ListSerializer(CaseProfile.serializer()), legacy).first()
        assertTrue(decoded.parties.isEmpty())
        assertEquals("旧案件", decoded.displayName)
    }

    @Test
    fun applyProfileToFieldDoc_fillsSixKeysAndKeepsOthers() {
        val doc = FieldDoc(
            lines = listOf(
                RuleLine.field("weitr", ""),
                RuleLine.field("wtrsfz", ""),
                RuleLine.field("wtrzz", ""),
                RuleLine.field("wtrdh", ""),
                RuleLine.field("anyou", ""),
                RuleLine.field("anhao", ""),
                RuleLine.field("ssqq", "原诉讼请求")
            )
        )
        val profile = CaseProfile.create("张三案", "（2026）京01民初1号", "民间借贷纠纷")
        val p = party("plaintiff_person", "张三", "110101199001011234", "13800000000", "北京市朝阳区")

        val (out, changed) = applyProfileToFieldDoc(doc, profile, p)
        assertEquals(6, changed)
        val map = out.toMap()
        assertEquals("张三", map["weitr"])
        assertEquals("110101199001011234", map["wtrsfz"])
        assertEquals("北京市朝阳区", map["wtrzz"])
        assertEquals("13800000000", map["wtrdh"])
        assertEquals("民间借贷纠纷", map["anyou"])
        assertEquals("（2026）京01民初1号", map["anhao"])
        assertEquals("原诉讼请求", map["ssqq"])
    }

    @Test
    fun applyProfileToFieldDoc_caseOnlySkipsPartyAndDoesNotOverwriteFilled() {
        val doc = FieldDoc(
            lines = listOf(
                RuleLine.field("weitr", "已填委托人"),
                RuleLine.field("anyou", ""),
                RuleLine.field("anhao", "")
            )
        )
        val profile = CaseProfile.create("张三案", "案号A", "案由A")
        val (out, changed) = applyProfileToFieldDoc(doc, profile, null)
        assertEquals(2, changed)
        assertEquals("已填委托人", out.toMap()["weitr"])
        assertEquals("案由A", out.toMap()["anyou"])
        assertEquals("案号A", out.toMap()["anhao"])
    }

    // ---------- 案件工作台路由映射 ----------

    @Test
    fun `work doc type maps to correct evidence hub tab`() {
        assertEquals(0, WorkDocType.CATALOG.evidenceTab())
        assertEquals(2, WorkDocType.TABLE_FORM.evidenceTab())
        assertEquals(0, WorkDocType.ELEMENT.evidenceTab())
        assertEquals(0, WorkDocType.DOC_GEN.evidenceTab())
    }
}
