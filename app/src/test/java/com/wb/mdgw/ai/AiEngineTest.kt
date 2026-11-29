package com.wb.mdgw.ai

import org.junit.Assert.*
import org.junit.Test

/** AI 协议引擎单元测试（纯 JVM） */
class AiEngineTest {

    private fun provider(
        presetId: String = "deepseek",
        protocol: String = "openai",
        baseUrl: String = "https://api.deepseek.com/v1",
        fast: String = "deepseek-chat",
        reasoning: String = "deepseek-reasoner"
    ) = AiProviderConfig(
        presetId = presetId, protocol = protocol, baseUrl = baseUrl,
        apiKey = "sk-test", fastModel = fast, reasoningModel = reasoning
    )

    @Test
    fun `端点规范化`() {
        assertEquals("https://api.deepseek.com/v1/chat/completions", AiEngine.normalizeEndpoint(provider()))
        assertEquals("https://api.deepseek.com/v1/chat/completions",
            AiEngine.normalizeEndpoint(provider(baseUrl = "https://api.deepseek.com/v1/chat/completions")))
        assertEquals("https://api.deepseek.com/v1/chat/completions",
            AiEngine.normalizeEndpoint(provider(baseUrl = "https://api.deepseek.com/v1/")))
        val anthropic = provider(protocol = "anthropic", baseUrl = "https://api.anthropic.com")
        assertEquals("https://api.anthropic.com/v1/messages", AiEngine.normalizeEndpoint(anthropic))
    }

    @Test
    fun `请求头区分协议`() {
        val openai = AiEngine.requestHeaders(provider())
        assertEquals("Bearer sk-test", openai["Authorization"])
        val anthropic = AiEngine.requestHeaders(provider(protocol = "anthropic", baseUrl = "https://api.anthropic.com"))
        assertEquals("sk-test", anthropic["x-api-key"])
        assertEquals("2023-06-01", anthropic["anthropic-version"])
    }

    @Test
    fun `OpenAI payload 快速与深度模型`() {
        val turns = listOf(ChatTurn("user", "你好"))
        val (fastModel, fastJson) = AiEngine.buildPayload(provider(), ModelSlot.FAST, turns)
        assertEquals("deepseek-chat", fastModel)
        assertTrue(fastJson.contains("\"stream\":true"))
        assertTrue(fastJson.contains("\"temperature\":0.25"))
        assertTrue(fastJson.contains("你好"))

        val (reasonModel, reasonJson) = AiEngine.buildPayload(provider(), ModelSlot.REASONING, turns)
        assertEquals("deepseek-reasoner", reasonModel)
        assertFalse(reasonJson.contains("temperature"))
    }

    @Test
    fun `Anthropic payload 提取 system 消息`() {
        val turns = listOf(
            ChatTurn("system", "你是律师"),
            ChatTurn("user", "合同审查")
        )
        val (model, json) = AiEngine.buildPayload(
            provider(protocol = "anthropic", baseUrl = "https://api.anthropic.com"),
            ModelSlot.FAST, turns
        )
        assertEquals("deepseek-chat", model)
        assertTrue(json.contains("\"system\":\"你是律师\""))
        assertTrue(json.contains("\"max_tokens\":4096"))
        assertFalse(json.contains("\"role\":\"system\""))
    }

    @Test
    fun `SSE 解析 OpenAI 内容与思考`() {
        val content = AiEngine.parseSseLine(
            "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}",
            AiProtocol.OPENAI
        )!!
        assertEquals("你好", content.content)
        assertEquals("", content.reasoning)

        val reasoning = AiEngine.parseSseLine(
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"让我想想\"}}]}",
            AiProtocol.OPENAI
        )!!
        assertEquals("让我想想", reasoning.reasoning)

        assertNull(AiEngine.parseSseLine("data: [DONE]", AiProtocol.OPENAI))
        assertNull(AiEngine.parseSseLine(": keepalive", AiProtocol.OPENAI))
    }

    @Test
    fun `SSE 解析 Anthropic 事件`() {
        val text = AiEngine.parseSseLine(
            "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"合同风险\"}}",
            AiProtocol.ANTHROPIC
        )!!
        assertEquals("合同风险", text.content)

        val thinking = AiEngine.parseSseLine(
            "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"分析\"}}",
            AiProtocol.ANTHROPIC
        )!!
        assertEquals("分析", thinking.reasoning)
    }

    @Test
    fun `非流式响应解析`() {
        val delta = AiEngine.parseNonStreamResponse(
            "{\"choices\":[{\"message\":{\"content\":\"最终答案\"}}]}",
            AiProtocol.OPENAI
        )
        assertEquals("最终答案", delta.content)
    }

    @Test
    fun `模型列表解析与过滤`() {
        val json = """{"data":[{"id":"deepseek-chat"},{"id":"deepseek-reasoner"},{"id":"text-embedding-3"}]}"""
        val models = AiEngine.parseModelsResponse(json)
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), models)
        assertTrue(AiEngine.modelsEndpoints(provider()).contains("https://api.deepseek.com/v1/models"))
    }

    @Test
    fun `视觉模型识别`() {
        assertEquals("Qwen/Qwen2.5-VL-72B-Instruct", AiEngine.resolveVisionModel(provider(presetId = "siliconflow")))
        assertEquals("gpt-4o", AiEngine.resolveVisionModel(provider(presetId = "custom-openai", fast = "gpt-4o")))
        assertEquals("", AiEngine.resolveVisionModel(provider(fast = "deepseek-chat")))
    }

    @Test
    fun `图片提取与清理`() {
        val text = "请识图[图片:证据1]data:image/jpeg;base64,ABC123[/图片]谢谢"
        assertEquals(listOf("data:image/jpeg;base64,ABC123"), AiEngine.extractImageDataUrls(text))
        assertEquals("请识图\n谢谢".replace("\n", ""), AiEngine.stripImageMarkers(text).replace("\n", ""))
    }

    @Test
    fun `预设完整性`() {
        assertEquals(8, AiPresets.PROVIDERS.size)
        assertEquals(6, AiPresets.SPECIALISTS.size)
        assertTrue(AiPresets.SPECIALISTS.all { it.systemPrompt.length > 100 })
        assertTrue(AiPresets.SPECIALISTS.all { it.presetOptions.isNotEmpty() })
        assertTrue(AI_LEGAL_DISCLAIMER.contains("核对原文"))
    }
}
