package com.wb.mdgw.ai

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** 多服务商配置模型：脱敏、模型计数、旧格式兼容（纯 JVM） */
class AiProviderConfigTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `脱敏Key保留前六后四`() {
        val p = AiProviderConfig(apiKey = "sk-wcm1234567890Wzd")
        assertEquals("sk-wcm…0Wzd", p.maskedKey())
        // 短 Key 原样返回
        assertEquals("sk-123", AiProviderConfig(apiKey = "sk-123").maskedKey())
        // 空 Key
        assertEquals("", AiProviderConfig(apiKey = "").maskedKey())
    }

    @Test
    fun `已填模型槽位计数`() {
        val p = AiProviderConfig(fastModel = "deepseek-chat", reasoningModel = "", visionModel = "qwen-vl")
        assertEquals(2, p.filledModelCount())
        assertEquals(0, AiProviderConfig(fastModel = "", reasoningModel = "", visionModel = "").filledModelCount())
    }

    @Test
    fun `旧JSON无models字段可兼容`() {
        // v5.6.6 及以前保存的单配置，没有 models 字段
        val old = """{"id":"default","presetId":"deepseek","name":"DeepSeek","protocol":"openai","baseUrl":"https://api.deepseek.com/v1","apiKey":"sk-x","fastModel":"deepseek-chat","reasoningModel":"deepseek-reasoner","visionModel":"","lastTestedAt":""}"""
        val parsed = json.decodeFromString<AiProviderConfig>(old)
        assertEquals("DeepSeek", parsed.name)
        assertTrue("旧配置 models 应为空列表", parsed.models.isEmpty())
        assertEquals(2, parsed.filledModelCount())
    }

    @Test
    fun `新JSON保留models列表`() {
        val p = AiProviderConfig(id = "p1", name = "Kimi", models = listOf("kimi-k2", "kimi-thinking", "kimi-vision"))
        val raw = json.encodeToString(AiProviderConfig.serializer(), p)
        val roundTrip = json.decodeFromString<AiProviderConfig>(raw)
        assertEquals(3, roundTrip.models.size)
        assertEquals("kimi-k2", roundTrip.models.first())
    }

    @Test
    fun `多服务商列表序列化`() {
        val list = listOf(
            AiProviderConfig(id = "p1", name = "A"),
            AiProviderConfig(id = "p2", name = "B", models = listOf("m1"))
        )
        val s = ListSerializer(AiProviderConfig.serializer())
        val raw = json.encodeToString(s, list)
        val back = json.decodeFromString(s, raw)
        assertEquals(2, back.size)
        assertEquals("B", back[1].name)
        assertEquals(1, back[1].models.size)
    }

    @Test
    fun `协议分组判定`() {
        assertEquals(AiProtocol.OPENAI, AiProviderConfig(protocol = "openai").resolvedProtocol())
        assertEquals(AiProtocol.ANTHROPIC, AiProviderConfig(protocol = "anthropic").resolvedProtocol())
        // 非法值回退 OpenAI
        assertEquals(AiProtocol.OPENAI, AiProviderConfig(protocol = "???").resolvedProtocol())
    }
}
