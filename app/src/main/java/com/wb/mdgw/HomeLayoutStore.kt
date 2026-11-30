package com.wb.mdgw

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 首页宫格布局持久化：入口顺序、隐藏项。
 * 以 Route.name 作为稳定 key，不依赖显示文案，改文案不会丢配置。
 */
object HomeLayoutStore {
    private const val PREF = "home_layout"
    private const val K_ORDER = "order_json"
    private const val K_HIDDEN = "hidden_json"

    private val json = Json { ignoreUnknownKeys = true }
    private val stringList = ListSerializer(String.serializer())

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun order(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(K_ORDER, null) ?: return emptyList()
        return runCatching { json.decodeFromString(stringList, raw) }.getOrDefault(emptyList())
    }

    fun saveOrder(ctx: Context, order: List<String>) {
        prefs(ctx).edit().putString(K_ORDER, json.encodeToString(stringList, order)).apply()
    }

    fun hidden(ctx: Context): Set<String> {
        val raw = prefs(ctx).getString(K_HIDDEN, null) ?: return emptySet()
        return runCatching { json.decodeFromString(stringList, raw).toSet() }.getOrDefault(emptySet())
    }

    fun saveHidden(ctx: Context, hidden: Set<String>) {
        prefs(ctx).edit().putString(K_HIDDEN, json.encodeToString(stringList, hidden.toList())).apply()
    }

    fun reset(ctx: Context) {
        prefs(ctx).edit().remove(K_ORDER).remove(K_HIDDEN).apply()
    }

    /** 按用户顺序 + 隐藏项过滤默认列表；keyOf 提供稳定 key */
    fun <T> arrange(ctx: Context, defaults: List<T>, keyOf: (T) -> String): List<T> {
        val ord = order(ctx)
        val hid = hidden(ctx)
        val byName = defaults.associateBy(keyOf)
        val ordered = ord.mapNotNull { byName[it] }
        val rest = defaults.filter { keyOf(it) !in ord }
        return (ordered + rest).filter { keyOf(it) !in hid }
    }
}
