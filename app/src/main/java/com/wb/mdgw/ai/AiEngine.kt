package com.wb.mdgw.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * AI 协议引擎：纯 JVM 逻辑，无 Android 依赖，可单元测试。
 * 移植参照源码 aiClient.ts 的请求构建 / SSE 解析 / 模型列表解析。
 */
object AiEngine {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
    }

    /** SSE 解析出的增量（内容 + 思考过程） */
    data class Delta(val content: String = "", val reasoning: String = "")

    /** 构建请求端点 */
    fun normalizeEndpoint(provider: AiProviderConfig): String {
        val clean = provider.baseUrl.trim().trimEnd('/')
        if (provider.resolvedProtocol() == AiProtocol.ANTHROPIC) {
            if (clean.endsWith("/messages")) return clean
            if (clean.endsWith("/v1")) return "$clean/messages"
            return "$clean/v1/messages"
        }
        if (clean.endsWith("/chat/completions")) return clean
        return "$clean/chat/completions"
    }

    /** 请求头 */
    fun requestHeaders(provider: AiProviderConfig): Map<String, String> {
        val key = provider.apiKey.trim()
        return if (provider.resolvedProtocol() == AiProtocol.ANTHROPIC) {
            mapOf(
                "Content-Type" to "application/json",
                "x-api-key" to key,
                "anthropic-version" to "2023-06-01"
            )
        } else {
            mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $key")
        }
    }

    /** 解析视觉模型：显式配置优先，其次从模型名启发式识别 */
    fun resolveVisionModel(provider: AiProviderConfig): String {
        if (provider.visionModel.isNotBlank()) return provider.visionModel.trim()
        val preset = AiPresets.PROVIDERS.firstOrNull { it.id == provider.presetId }
        if (preset != null && preset.visionModel.isNotBlank()) return preset.visionModel
        val fallback = provider.fastModel.ifBlank { provider.reasoningModel }.trim()
        val multiModal = Regex(
            "gpt-4o|gpt-4\\.1|gpt-5|gemini|claude|vl|vision|omni|4v|glm-4v|kimi-k\\d-v|qvq|pixtral",
            RegexOption.IGNORE_CASE
        )
        return if (multiModal.containsMatchIn(fallback)) fallback else ""
    }

    /** 构建请求 payload，返回 (实际使用模型, JSON 字符串) */
    fun buildPayload(
        provider: AiProviderConfig,
        slot: ModelSlot,
        turns: List<ChatTurn>,
        temperature: Double = 0.25
    ): Pair<String, String> {
        val hasImages = turns.any { it.role == "user" && it.content.contains("data:image/") }
        val usedModel = if (hasImages) {
            resolveVisionModel(provider).also {
                if (it.isBlank()) throw IllegalArgumentException(
                    "当前服务商未配置视觉识图模型，请改用纯文本或在配置中填写视觉模型。"
                )
            }
        } else {
            (if (slot == ModelSlot.REASONING) provider.reasoningModel.ifBlank { provider.fastModel }
            else provider.fastModel).trim().also {
                if (it.isBlank()) throw IllegalArgumentException("尚未填写模型名称，请在配置中检查。")
            }
        }

        val payload = if (provider.resolvedProtocol() == AiProtocol.ANTHROPIC) {
            buildAnthropicPayload(turns, usedModel)
        } else {
            buildOpenAiPayload(turns, usedModel, temperature)
        }
        return usedModel to json.encodeToString(JsonObject.serializer(), payload)
    }

    private fun buildAnthropicPayload(turns: List<ChatTurn>, model: String): JsonObject {
        val systemText = turns.filter { it.role == "system" }.joinToString("\n\n") { it.content }
        val messages = buildJsonArray {
            turns.filter { it.role != "system" }.forEach { turn ->
                add(buildJsonObject {
                    put("role", turn.role)
                    val imageDataUrls = extractImageDataUrls(turn.content)
                    val text = stripImageMarkers(turn.content)
                    if (turn.role == "user" && imageDataUrls.isNotEmpty()) {
                        val blocks = buildJsonArray {
                            imageDataUrls.forEach { dataUrl ->
                                val mime = dataUrl.substringAfter("data:").substringBefore(";")
                                    .ifBlank { "image/jpeg" }
                                val b64 = dataUrl.substringAfter(",", "")
                                add(buildJsonObject {
                                    put("type", "image")
                                    put("source", buildJsonObject {
                                        put("type", "base64")
                                        put("media_type", mime)
                                        put("data", b64)
                                    })
                                })
                            }
                            add(buildJsonObject { put("type", "text"); put("text", text) })
                        }
                        put("content", blocks)
                    } else {
                        put("content", text)
                    }
                })
            }
        }
        return buildJsonObject {
            put("model", model)
            put("max_tokens", 4096)
            put("stream", true)
            if (systemText.isNotBlank()) put("system", systemText)
            put("messages", messages)
        }
    }

    private fun buildOpenAiPayload(turns: List<ChatTurn>, model: String, temperature: Double): JsonObject {
        val messages = buildJsonArray {
            turns.forEach { turn ->
                val imageDataUrls = if (turn.role == "user") extractImageDataUrls(turn.content) else emptyList()
                val text = stripImageMarkers(turn.content)
                add(buildJsonObject {
                    put("role", turn.role)
                    if (imageDataUrls.isNotEmpty()) {
                        val parts = buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", text) })
                            imageDataUrls.forEach { dataUrl ->
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject { put("url", dataUrl) })
                                })
                            }
                        }
                        put("content", parts)
                    } else {
                        put("content", text)
                    }
                })
            }
        }
        val isReasoner = Regex("reasoner|r1|qwq|thinking", RegexOption.IGNORE_CASE).containsMatchIn(model)
        return buildJsonObject {
            put("model", model)
            put("stream", true)
            put("messages", messages)
            if (!isReasoner) put("temperature", temperature)
        }
    }

    /** 从内容里提取内嵌图片 dataUrl（UI 用 [图片:name]data:image/...[/图片] 标记） */
    fun extractImageDataUrls(content: String): List<String> {
        val re = Regex("\\[图片:[^\\]]*\\](data:image/[^\\s\\[]+)\\[/图片\\]")
        return re.findAll(content).map { it.groupValues[1] }.toList()
    }

    fun stripImageMarkers(content: String): String =
        content.replace(Regex("\\[图片:[^\\]]*\\]data:image/[^\\s\\[]+\\[/图片\\]"), "").trim()

    /** 解析一行 SSE data: 事件；非 data 行返回 null */
    fun parseSseLine(line: String, protocol: AiProtocol): Delta? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return null
        val data = trimmed.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return null
        val evt = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return null
        return when (protocol) {
            AiProtocol.ANTHROPIC -> parseAnthropicEvent(evt)
            AiProtocol.OPENAI -> parseOpenAiEvent(evt)
        }
    }

    private fun parseOpenAiEvent(evt: JsonObject): Delta {
        val choices = evt["choices"] as? JsonArray ?: return Delta()
        val first = choices.firstOrNull() as? JsonObject ?: return Delta()
        val delta = first["delta"] as? JsonObject ?: return Delta()
        val content = delta["content"]?.jsonPrimitive?.contentOrNull ?: ""
        val reasoning = (delta["reasoning_content"] ?: delta["reasoning"])?.jsonPrimitive?.contentOrNull ?: ""
        return Delta(content, reasoning)
    }

    private fun parseAnthropicEvent(evt: JsonObject): Delta {
        if (evt["type"]?.jsonPrimitive?.contentOrNull != "content_block_delta") return Delta()
        val delta = evt["delta"] as? JsonObject ?: return Delta()
        val text = delta["text"]?.jsonPrimitive?.contentOrNull ?: ""
        val thinking = delta["thinking"]?.jsonPrimitive?.contentOrNull ?: ""
        return Delta(text, thinking)
    }

    /** 解析非流式响应（部分服务商 stream 无效时返回 JSON） */
    fun parseNonStreamResponse(body: String, protocol: AiProtocol): Delta {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return Delta()
        return when (protocol) {
            AiProtocol.ANTHROPIC -> {
                val blocks = obj["content"] as? JsonArray ?: return Delta()
                val text = blocks.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                    .joinToString("")
                Delta(text, "")
            }
            AiProtocol.OPENAI -> {
                val choices = obj["choices"] as? JsonArray ?: return Delta()
                val msg = (choices.firstOrNull() as? JsonObject)?.get("message") as? JsonObject ?: return Delta()
                val text = msg["content"]?.jsonPrimitive?.contentOrNull ?: ""
                val reasoning = (msg["reasoning_content"] ?: msg["reasoning"])?.jsonPrimitive?.contentOrNull ?: ""
                Delta(text, reasoning)
            }
        }
    }

    /** 从错误响应体中提取可读错误信息 */
    fun extractErrorMessage(body: String, httpCode: Int): String {
        var msg = "模型服务返回 HTTP $httpCode"
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val detail = obj?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("message")?.jsonPrimitive?.contentOrNull
        if (!detail.isNullOrBlank()) msg += "：$detail"
        else if (body.isNotBlank()) msg += "：${body.take(180)}"
        return msg
    }

    /** 拉取模型列表的候选端点 */
    fun modelsEndpoints(provider: AiProviderConfig): List<String> {
        val raw = provider.baseUrl.trim().trimEnd('/')
        if (raw.isBlank()) return emptyList()
        val base = raw
            .replace(Regex("/chat/completions$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/messages$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/models$", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')
        return if (provider.resolvedProtocol() == AiProtocol.ANTHROPIC) {
            if (base.endsWith("/v1")) listOf("$base/models") else listOf("$base/v1/models", "$base/models")
        } else {
            if (Regex("/v\\d+(alpha|beta)?$", RegexOption.IGNORE_CASE).containsMatchIn(base)) {
                listOf("$base/models")
            } else listOf("$base/models", "$base/v1/models")
        }
    }

    /** 解析 /models 响应为模型 id 列表 */
    fun parseModelsResponse(body: String): List<String> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["data"] ?: root["models"]) as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val nonChat = Regex(
            "(^|[/:_-])(embed|embedding|rerank|whisper|tts|speech|audio|dall-e|flux|sdxl|moderation|bge-)",
            RegexOption.IGNORE_CASE
        )
        return arr.mapNotNull { item ->
            val id = when (item) {
                is kotlinx.serialization.json.JsonPrimitive -> item.content
                is JsonObject -> (item["id"] ?: item["model"] ?: item["name"])?.jsonPrimitive?.contentOrNull
                else -> null
            }?.trim()?.removePrefix("models/")
            if (id.isNullOrBlank() || nonChat.containsMatchIn(id)) null else id
        }.distinct().sorted()
    }
}
