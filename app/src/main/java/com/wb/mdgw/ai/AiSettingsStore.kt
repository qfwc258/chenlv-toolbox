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
    private const val K_PROVIDER = "provider_json"          // 旧版单服务商，保留用于迁移
    private const val K_PROVIDERS = "providers_json"        // 新版多服务商列表
    private const val K_ACTIVE_PROVIDER = "active_provider_id"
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

    /** 当前激活服务商（兼容旧调用：底层已改为多服务商列表） */
    fun provider(ctx: Context): AiProviderConfig = activeProvider(ctx)

    fun saveProvider(ctx: Context, config: AiProviderConfig) {
        upsertProvider(ctx, config)
        setActiveProvider(ctx, config.id)
    }

    // ---------------- 多服务商 ----------------

    /** 全部服务商；首次从旧版单配置迁移 */
    fun providers(ctx: Context): List<AiProviderConfig> {
        val p = prefs(ctx)
        val raw = p.getString(K_PROVIDERS, null)
        if (raw != null) {
            return runCatching { json.decodeFromString(ListSerializer(AiProviderConfig.serializer()), raw) }
                .getOrDefault(emptyList())
        }
        // 迁移旧版单配置（保留 API Key，不丢用户配置）
        val oldRaw = p.getString(K_PROVIDER, null)
        val migrated = if (oldRaw != null) {
            runCatching { json.decodeFromString<AiProviderConfig>(oldRaw) }.getOrNull()
        } else null
        val list = if (migrated != null && migrated.apiKey.isNotBlank()) listOf(migrated) else emptyList()
        p.edit().putString(K_PROVIDERS, json.encodeToString(ListSerializer(AiProviderConfig.serializer()), list)).apply()
        if (list.isNotEmpty() && p.getString(K_ACTIVE_PROVIDER, null).isNullOrBlank()) {
            p.edit().putString(K_ACTIVE_PROVIDER, list.first().id).apply()
        }
        return list
    }

    fun saveProviders(ctx: Context, list: List<AiProviderConfig>) {
        prefs(ctx).edit().putString(K_PROVIDERS, json.encodeToString(ListSerializer(AiProviderConfig.serializer()), list)).apply()
    }

    fun activeProviderId(ctx: Context): String = prefs(ctx).getString(K_ACTIVE_PROVIDER, "") ?: ""

    fun setActiveProvider(ctx: Context, id: String) {
        prefs(ctx).edit().putString(K_ACTIVE_PROVIDER, id).apply()
    }

    fun activeProvider(ctx: Context): AiProviderConfig {
        val list = providers(ctx)
        val id = activeProviderId(ctx)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull() ?: AiProviderConfig()
    }

    /** 新增或更新服务商，返回更新后的列表 */
    fun upsertProvider(ctx: Context, config: AiProviderConfig): List<AiProviderConfig> {
        val list = providers(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == config.id }
        if (idx >= 0) list[idx] = config else list.add(config)
        saveProviders(ctx, list)
        return list
    }

    /** 删除服务商；若删的是当前激活项则自动切到第一个，返回 (新列表, 新激活id) */
    fun deleteProvider(ctx: Context, id: String): Pair<List<AiProviderConfig>, String> {
        val list = providers(ctx).filterNot { it.id == id }
        saveProviders(ctx, list)
        var active = activeProviderId(ctx)
        if (active == id) {
            active = list.firstOrNull()?.id ?: ""
            setActiveProvider(ctx, active)
        }
        return list to active
    }

    /** 应用服务商预设时保留用户已填的 API Key */
    fun applyPreset(ctx: Context, presetId: String): AiProviderConfig {
        val old = activeProvider(ctx)
        val updated = AiPresets.configFromPreset(AiPresets.preset(presetId)).copy(
            id = old.id, apiKey = old.apiKey, models = old.models
        )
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
