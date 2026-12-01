package com.wb.mdgw.batch

import android.content.Context
import com.wb.mdgw.JsonFileStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * 批量批次落盘：每个板块一份 Batch（按 kind 分文件），复用 [JsonFileStore] 的
 * 私有目录读写 + 失败静默风格。
 */
open class BatchStoreImpl(
    private val kind: String,
    override val fileName: String
) : JsonFileStore<Batch>() {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    override fun serializer(): KSerializer<Batch> = Batch.serializer()

    fun load(context: Context): Batch =
        (read(context) ?: Batch(kind = kind)).copy(kind = kind)

    fun save(context: Context, batch: Batch) =
        write(context, batch.copy(kind = kind, updatedAt = System.currentTimeMillis()))
}

object EvidenceBatchStore : BatchStoreImpl(Batch.KIND_EVIDENCE, "batch_evidence.json")
object DocGenBatchStore : BatchStoreImpl(Batch.KIND_DOCGEN, "batch_docgen.json")
object ElementBatchStore : BatchStoreImpl(Batch.KIND_ELEMENT, "batch_element.json")

fun batchStoreOf(kind: String): BatchStoreImpl = when (kind) {
    Batch.KIND_DOCGEN -> DocGenBatchStore
    Batch.KIND_ELEMENT -> ElementBatchStore
    else -> EvidenceBatchStore
}
