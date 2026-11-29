package com.wb.mdgw.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 流式 AI HTTP 客户端。
 * 用 JDK 原生 HttpURLConnection 实现（项目离线环境，不引入 OkHttp）。
 * 通过 [cancel] 中止正在进行的请求。
 */
class AiClient {

    private val cancelled = AtomicBoolean(false)
    private var currentConnection: HttpURLConnection? = null

    fun cancel() {
        cancelled.set(true)
        runCatching { currentConnection?.disconnect() }
    }

    fun reset() {
        cancelled.set(false)
    }

    /**
     * 发起流式请求。
     * @param onDelta 每收到一段增量回调（内容/思考过程）
     * @return 完整结果
     */
    suspend fun stream(
        provider: AiProviderConfig,
        slot: ModelSlot,
        turns: List<ChatTurn>,
        onDelta: (AiEngine.Delta) -> Unit
    ): StreamResult = withContext(Dispatchers.IO) {
        if (provider.apiKey.isBlank()) {
            throw IllegalStateException("尚未填写 API Key，请先在「AI 配置」中填入您自己的密钥。")
        }

        val (usedModel, payload) = AiEngine.buildPayload(provider, slot, turns)
        val endpoint = AiEngine.normalizeEndpoint(provider)
        val headers = AiEngine.requestHeaders(provider)

        val conn = URL(endpoint).openConnection() as HttpURLConnection
        currentConnection = conn
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 90_000
            conn.doOutput = true
            conn.doInput = true
            conn.setRequestProperty("Accept", "text/event-stream")
            conn.setRequestProperty("Cache-Control", "no-cache")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }

            conn.outputStream.use { out ->
                out.write(payload.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errorBody = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                }.getOrDefault("")
                throw IllegalStateException(AiEngine.extractErrorMessage(errorBody, code))
            }

            val contentSb = StringBuilder()
            val reasoningSb = StringBuilder()
            var sawSse = false
            var buffer = ""

            conn.inputStream.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
                    while (!cancelled.get()) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) continue
                        val trimmed = line.trim()
                        if (trimmed.startsWith("data:")) {
                            sawSse = true
                            val delta = AiEngine.parseSseLine(line, provider.resolvedProtocol())
                            if (delta != null && (delta.content.isNotEmpty() || delta.reasoning.isNotEmpty())) {
                                contentSb.append(delta.content)
                                reasoningSb.append(delta.reasoning)
                                onDelta(delta)
                            }
                        } else if (!trimmed.startsWith(":") && !sawSse && trimmed.startsWith("{")) {
                            // 非流式 JSON 响应兜底
                            buffer += trimmed
                        }
                    }
                }
            }

            if (!sawSse && buffer.isNotBlank()) {
                val delta = AiEngine.parseNonStreamResponse(buffer, provider.resolvedProtocol())
                if (delta.content.isNotEmpty()) {
                    contentSb.append(delta.content)
                    reasoningSb.append(delta.reasoning)
                    onDelta(delta)
                }
            }

            if (cancelled.get()) throw InterruptedException("已停止生成")
            StreamResult(contentSb.toString(), reasoningSb.toString(), usedModel)
        } finally {
            currentConnection = null
            runCatching { conn.disconnect() }
        }
    }

    /** 拉取可用模型列表 */
    suspend fun fetchModels(provider: AiProviderConfig): List<String> = withContext(Dispatchers.IO) {
        if (provider.apiKey.isBlank()) throw IllegalStateException("请先填写 API Key")
        val endpoints = AiEngine.modelsEndpoints(provider)
        if (endpoints.isEmpty()) throw IllegalStateException("请先填写有效的接口地址")

        val headers = AiEngine.requestHeaders(provider).minus("Content-Type")
        var lastError = "该接口未返回模型列表"
        for (endpoint in endpoints) {
            val conn = URL(endpoint).openConnection() as HttpURLConnection
            currentConnection = conn
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastError = "HTTP $code"
                    continue
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val models = AiEngine.parseModelsResponse(body)
                if (models.isNotEmpty()) return@withContext models
            } catch (e: Exception) {
                lastError = e.message ?: "网络异常"
            } finally {
                currentConnection = null
                runCatching { conn.disconnect() }
            }
        }
        throw IllegalStateException(lastError)
    }

    /** 连通性测试 */
    suspend fun testConnection(provider: AiProviderConfig): String = withContext(Dispatchers.IO) {
        reset()
        val testTurns = listOf(ChatTurn("user", "请仅回复「AI接口连通正常」七个字，不要标点。"))
        val result = stream(provider.copy(apiKey = provider.apiKey), ModelSlot.FAST, testTurns) { }
        "${result.usedModel} 响应成功：「${result.content.trim().take(30)}」"
    }

    companion object {
        private const val TAG = "AiClient"
    }
}
