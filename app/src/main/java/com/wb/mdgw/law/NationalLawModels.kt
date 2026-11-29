package com.wb.mdgw.law

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 全国法规离线语料模型。
 *
 * 数据源：china-law-mcp v0.1.1（MIT，github.com/thu-lawyer/china-law-mcp），
 * 底层为国家法律法规数据库现行条文快照。导出时仅保留「现行有效 / 已被修改」
 * 状态的条文，共 353 部法律 / 23995 条，gzip 压缩后约 2.3 MB。
 */
@Serializable
data class NationalLawCorpus(
    val generatedAt: String = "",
    val source: String = "",
    val sourceUrl: String = "",
    val dataAsOf: String = "",
    val lawCount: Int = 0,
    val articleCount: Int = 0,
    val alias: Map<String, String> = emptyMap(),
    val laws: List<NationalLaw> = emptyList()
)

@Serializable
data class NationalLaw(
    @SerialName("law_id") val lawId: String = "",
    @SerialName("law_name") val lawName: String = "",
    @SerialName("doc_type") val docType: String = "",
    val level: String = "",
    @SerialName("issuing_body") val issuingBody: String = "",
    @SerialName("publish_date") val publishDate: String = "",
    @SerialName("effective_date") val effectiveDate: String = "",
    @SerialName("version_date") val versionDate: String = "",
    val status: String = "",
    @SerialName("law_department") val lawDepartment: String = "",
    val articles: List<NationalArticle> = emptyList()
)

@Serializable
data class NationalArticle(
    val no: Int,                       // 阿拉伯数字条号
    val label: String = "",            // 中文条号「第一千二百五十四条」
    val chapter: String = "",
    val section: String = "",
    val text: String = "",
    val status: String = ""
)

/** 归一化检索条目（把全国法规转成与 [StatuteEntry] 同构的轻量条目） */
data class NationalEntry(
    val key: String,
    val lawName: String,               // 全名
    val shortName: String,             // 去掉「中华人民共和国」的简称
    val department: String,
    val status: String,
    val articleNo: Int,
    val articleLabel: String,
    val chapter: String,
    val text: String
)

/** 单条引用核验结果 */
data class CitationCheck(
    val citation: String,              // 《民法典》第1254条
    val rawLaw: String,
    val rawNo: String,
    val verified: Boolean,
    val resolvedLaw: String = "",      // 解析到的法律全名
    val reason: String = "",           // law_not_found / bad_article_no / article_not_found / ok
    val message: String = "",
    val articleText: String = "",
    val articleStatus: String = "",
    val chapter: String = ""
)

/** 批量核验汇总 */
data class CitationReport(
    val total: Int,
    val valid: Int,
    val invalid: Int,
    val invalidCitations: List<String>,
    val details: List<CitationCheck>
)
