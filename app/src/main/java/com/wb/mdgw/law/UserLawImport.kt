package com.wb.mdgw.law

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 用户法规 JSON 导入解析（纯 JVM，可单测）。
 *
 * 兼容四种形态：单部法律对象、法律数组、用户库对象、完整语料对象。
 */
object UserLawImport {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun parse(raw: String): List<NationalLaw> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            when (val el = json.parseToJsonElement(raw)) {
                is JsonArray -> json.decodeFromString<List<NationalLaw>>(raw)
                is JsonObject -> when {
                    "articles" in el -> listOf(json.decodeFromString<NationalLaw>(raw))
                    "laws" in el -> json.decodeFromString<UserLawData>(raw).laws
                        .ifEmpty { json.decodeFromString<NationalLawCorpus>(raw).laws }
                    else -> emptyList()
                }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }
}
