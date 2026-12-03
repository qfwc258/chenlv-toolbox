package com.wb.mdgw.prompt

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/** 一条保存的提示词 */
@Serializable
data class SavedPrompt(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val content: String = "",
    val updatedAt: Long = 0L
)

/**
 * 提示词库落盘：单个 `prompts.json`，存于 filesDir 根下，自动纳入 App 备份。
 * 读写失败静默，不影响编辑流程。
 */
object PromptStore : JsonFileStore<List<SavedPrompt>>() {
    override val fileName: String = "prompts.json"
    override fun serializer(): KSerializer<List<SavedPrompt>> = ListSerializer(SavedPrompt.serializer())

    /** 按修改时间倒序 */
    fun load(context: Context): List<SavedPrompt> =
        read(context).orEmpty().sortedByDescending { it.updatedAt }

    fun save(context: Context, items: List<SavedPrompt>) = write(context, items)

    /** 新增或更新一条，返回置顶后的完整列表 */
    fun upsert(context: Context, prompt: SavedPrompt): List<SavedPrompt> {
        val now = System.currentTimeMillis()
        val updated = prompt.copy(updatedAt = now)
        val all = PromptOps.upsert(load(context), updated)
        save(context, all)
        return all
    }

    fun remove(context: Context, id: String): List<SavedPrompt> {
        val all = PromptOps.remove(load(context), id)
        save(context, all)
        return all
    }
}

/** 提示词增删改的纯逻辑（不依赖 Android Context，可单测） */
object PromptOps {
    fun upsert(all: List<SavedPrompt>, updated: SavedPrompt): List<SavedPrompt> =
        listOf(updated) + all.filterNot { it.id == updated.id }

    fun remove(all: List<SavedPrompt>, id: String): List<SavedPrompt> =
        all.filterNot { it.id == id }

    fun newId(): String = UUID.randomUUID().toString()

    /** 查找：返回 query 在 text 中所有出现位置（大小写不敏感），空 query 返回空 */
    fun findAll(text: String, query: String): List<IntRange> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val lowerText = text.lowercase()
        val lowerQuery = query.lowercase()
        val out = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val idx = lowerText.indexOf(lowerQuery, from)
            if (idx < 0) break
            out += idx until (idx + query.length)
            from = idx + query.length
        }
        return out
    }

    /** 替换指定区间；返回新文本与新的光标位置（落在替换后文本末尾） */
    fun replaceRange(text: String, range: IntRange, replacement: String): Pair<String, Int> {
        val start = range.first.coerceIn(0, text.length)
        val end = range.last.coerceIn(start, text.length)
        val next = text.substring(0, start) + replacement + text.substring(end + 1)
        return next to (start + replacement.length)
    }

    /** 全部替换，返回 (新文本, 替换次数) */
    fun replaceAll(text: String, query: String, replacement: String): Pair<String, Int> {
        val ranges = findAll(text, query)
        if (ranges.isEmpty()) return text to 0
        var result = text
        var shift = 0
        ranges.forEach { r ->
            val s = r.first + shift
            val e = r.last + shift
            result = result.substring(0, s) + replacement + result.substring(e + 1)
            shift += replacement.length - (e - s + 1)
        }
        return result to ranges.size
    }
}
