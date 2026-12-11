package com.wb.mdgw.ai

import kotlinx.serialization.Serializable

/** AI 接口协议：OpenAI /chat/completions 与 Anthropic /v1/messages */
enum class AiProtocol(val id: String) {
    OPENAI("openai"),
    ANTHROPIC("anthropic");

    companion object {
        fun fromId(id: String?): AiProtocol =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OPENAI
    }
}

/** 模型槽位：快速对话 / 深度思考 */
enum class ModelSlot(val id: String, val label: String) {
    FAST("fast", "快速"),
    REASONING("reasoning", "深度思考");

    companion object {
        fun fromId(id: String?): ModelSlot =
            entries.firstOrNull { it.id == id } ?: FAST
    }
}

/** 服务商预设（参照源码 aiClient.ts AI_PROVIDER_PRESETS） */
data class ProviderPreset(
    val id: String,
    val name: String,
    val protocol: AiProtocol,
    val baseUrl: String,
    val fastModel: String,
    val reasoningModel: String,
    val visionModel: String = "",
    val applyUrl: String = "",
    val badge: String = "",
    val guide: String = ""
)

/** 用户保存的服务商配置 */
@Serializable
data class AiProviderConfig(
    val id: String = "default",
    val presetId: String = "deepseek",
    val name: String = "DeepSeek",
    val protocol: String = "openai",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val fastModel: String = "deepseek-chat",
    val reasoningModel: String = "deepseek-reasoner",
    val visionModel: String = "",
    val lastTestedAt: String = "",
    /** 「拉取模型列表」后保存的可用模型，用于列表页显示真实模型数、编辑时点选填入 */
    val models: List<String> = emptyList()
) {
    fun resolvedProtocol(): AiProtocol = AiProtocol.fromId(protocol)
    /** 展示用：已填写的模型槽位数 */
    fun filledModelCount(): Int = listOf(fastModel, reasoningModel, visionModel).count { it.isNotBlank() }
    /** 脱敏 API Key：前 6 位 + … + 后 4 位 */
    fun maskedKey(): String = if (apiKey.length <= 12) apiKey
        else apiKey.take(6) + "…" + apiKey.takeLast(4)
}

/** 对话消息（持久化用） */
@Serializable
data class ChatTurn(
    val role: String,           // system / user / assistant
    val content: String,
    val reasoning: String = "", // 深度思考过程
    val usedModel: String = "",
    val timestamp: Long = 0L
) {
    fun isUser(): Boolean = role == "user"
    fun isSystem(): Boolean = role == "system"
}

/** 图片附件：dataUrl = data:image/jpeg;base64,... */
@Serializable
data class AiImageAttachment(
    val id: String = "",
    val name: String = "",
    val dataUrl: String = "",
    val mimeType: String = "image/jpeg",
    val sizeKb: Int = 0
)

/** 文档附件：name 文件名，text 已提取的正文（截断至 20000 字） */
@Serializable
data class AiDocAttachment(
    val id: String = "",
    val name: String = "",
    val text: String = "",
    val sizeKb: Int = 0
)

/** 专家场景预设选项 */
data class PresetOption(val group: String, val label: String, val value: String)

/** 法律专家（参照源码 AI_SPECIALISTS_REGISTRY） */
data class AiSpecialist(
    val id: String,
    val code: String,
    val title: String,
    val shortTitle: String,
    val badge: String,
    val recommendedSlot: ModelSlot,
    val desc: String,
    val placeholder: String,
    val systemPrompt: String,
    val presetOptions: List<PresetOption> = emptyList()
)

/** 一次 AI 回复的流式结果 */
data class StreamResult(
    val content: String,
    val reasoning: String,
    val usedModel: String
)

/** AI 生成内容统一免责声明（与参照源码一致） */
const val AI_LEGAL_DISCLAIMER =
    "以下内容由 AI 生成，引用的法条和案例须经承办律师核对原文后方可使用。"
