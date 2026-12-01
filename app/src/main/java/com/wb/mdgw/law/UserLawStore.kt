package com.wb.mdgw.law

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 用户自建法规库。
 *
 * 与内置全国库（assets 只读）完全分离：新增的法律和被隐藏的内置法律都写在本应用私有目录，
 * 不改动上游快照。加载时由 [UserLawMerge] 与内置语料合并，重建检索与核验索引。
 */
@Serializable
data class UserLawData(
    val laws: List<NationalLaw> = emptyList(),
    val hiddenLawIds: Set<String> = emptySet()
)

object UserLawStore {

    private const val FILE = "user_laws.json"
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Volatile
    private var cached: UserLawData? = null

    fun load(context: Context): UserLawData {
        cached?.let { return it }
        val file = File(context.filesDir, FILE)
        val data = if (!file.exists() || file.length() == 0L) {
            UserLawData()
        } else {
            runCatching { json.decodeFromString<UserLawData>(file.readText()) }
                .getOrDefault(UserLawData())
        }
        cached = data
        return data
    }

    /** 保存并让全国库缓存失效，下次进入自动重新合并 */
    fun save(context: Context, data: UserLawData) {
        cached = data
        runCatching {
            context.openFileOutput(FILE, Context.MODE_PRIVATE).use {
                it.write(json.encodeToString(data).toByteArray(Charsets.UTF_8))
            }
        }
        NationalLawStore.clearCache()
    }

    /** JSON 解析（导入与测试共用） */
    fun parse(raw: String): UserLawData? =
        runCatching { json.decodeFromString<UserLawData>(raw) }.getOrNull()

    fun clearCache() {
        cached = null
        NationalLawStore.clearCache()
    }
}
