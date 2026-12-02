package com.wb.mdgw.ai

import android.content.Context
import com.wb.mdgw.SettingsStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * AI 配置与对话历史的本地持久化。
 * API Key 仅保存在本机 SharedPreferences，不上传、不随 APK 分发。
 */
object AiSettingsStore {

    private const val PREF = "ai_chat_settings"
    private const val K_PROVIDER = "provider_json"
    private const val K_SPECIALIST = "specialist_id"
    private const val K_SLOT = "model_slot"
    /** AI 填表独立槽位：默认快速，不被聊天页的「深度思考」开关影响 */
    private const val K_FILL_SLOT = "fill_model_slot"
    private const val K_SCENARIO = "scenario_value"
    private const val K_HISTORY = "chat_history_json"
    private const val K_DISCLAIMER_SEEN = "disclaimer_seen"
    private const val K_OUTPUT_FORMAT = "output_format"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun provider(ctx: Context): AiProviderConfig {
        val raw = prefs(ctx).getString(K_PROVIDER, null) ?: return AiProviderConfig()
        return runCatching { json.decodeFromString<AiProviderConfig>(raw) }.getOrDefault(AiProviderConfig())
    }

    fun saveProvider(ctx: Context, config: AiProviderConfig) {
        prefs(ctx).edit().putString(K_PROVIDER, json.encodeToString(AiProviderConfig.serializer(), config)).apply()
    }

    /** 应用服务商预设时保留用户已填的 API Key */
    fun applyPreset(ctx: Context, presetId: String): AiProviderConfig {
        val old = provider(ctx)
        val updated = AiPresets.configFromPreset(AiPresets.preset(presetId)).copy(apiKey = old.apiKey)
        saveProvider(ctx, updated)
        return updated
    }

    fun specialistId(ctx: Context): String =
        prefs(ctx).getString(K_SPECIALIST, AiPresets.SPECIALISTS.first().id) ?: AiPresets.SPECIALISTS.first().id

    fun saveSpecialistId(ctx: Context, id: String) {
        prefs(ctx).edit().putString(K_SPECIALIST, id).apply()
    }

    fun slot(ctx: Context): ModelSlot =
        ModelSlot.fromId(prefs(ctx).getString(K_SLOT, ModelSlot.FAST.id))

    fun saveSlot(ctx: Context, slot: ModelSlot) {
        prefs(ctx).edit().putString(K_SLOT, slot.id).apply()
    }

    /** 填表模型槽位，默认 FAST（抽取任务不需要深度推理） */
    fun fillSlot(ctx: Context): ModelSlot =
        ModelSlot.fromId(prefs(ctx).getString(K_FILL_SLOT, ModelSlot.FAST.id))

    fun saveFillSlot(ctx: Context, slot: ModelSlot) {
        prefs(ctx).edit().putString(K_FILL_SLOT, slot.id).apply()
    }

    fun scenario(ctx: Context): String = prefs(ctx).getString(K_SCENARIO, "") ?: ""

    fun saveScenario(ctx: Context, value: String) {
        prefs(ctx).edit().putString(K_SCENARIO, value).apply()
    }

    fun history(ctx: Context): List<ChatTurn> {
        val raw = prefs(ctx).getString(K_HISTORY, null) ?: return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(ChatTurn.serializer()), raw) }
            .getOrDefault(emptyList())
    }

    fun saveHistory(ctx: Context, turns: List<ChatTurn>) {
        val capped = turns.takeLast(60)
        prefs(ctx).edit().putString(K_HISTORY, json.encodeToString(ListSerializer(ChatTurn.serializer()), capped)).apply()
    }

    fun clearHistory(ctx: Context) {
        prefs(ctx).edit().remove(K_HISTORY).apply()
    }

    fun outputFormat(ctx: Context): AiOutputEngine.Format =
        AiOutputEngine.Format.fromId(prefs(ctx).getString(K_OUTPUT_FORMAT, AiOutputEngine.Format.PLAIN.id))

    fun saveOutputFormat(ctx: Context, format: AiOutputEngine.Format) {
        prefs(ctx).edit().putString(K_OUTPUT_FORMAT, format.id).apply()
    }

    fun disclaimerSeen(ctx: Context): Boolean = prefs(ctx).getBoolean(K_DISCLAIMER_SEEN, false)

    fun markDisclaimerSeen(ctx: Context) {
        prefs(ctx).edit().putBoolean(K_DISCLAIMER_SEEN, true).apply()
    }
}
