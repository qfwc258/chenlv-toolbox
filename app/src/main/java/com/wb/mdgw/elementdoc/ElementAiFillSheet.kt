package com.wb.mdgw.elementdoc

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.ai.AiClient
import com.wb.mdgw.ai.AiSettingsStore
import com.wb.mdgw.ai.ChatTurn
import kotlinx.coroutines.launch

/**
 * 要素式文书「AI 按字段回填」浮层。
 *
 * 与通用 [com.wb.mdgw.ai.AiInvokeSheet] 不同：本浮层要求 AI 按字段 key 返回 JSON，
 * 解析后展示「将填入 N 个字段 / 跳过 M 个已填字段」，用户确认后才合并进草稿，
 * 绝不覆盖已有内容（除非用户勾选覆盖）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElementAiFillSheet(
    template: SpcTemplate,
    draft: ElementDraft,
    onApply: (ElementDraft) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { AiSettingsStore.provider(context) }
    val slot = remember { AiSettingsStore.slot(context) }
    val client = remember { AiClient() }

    var instruction by remember { mutableStateOf(ElementAiFillEngine.QUICK_PROMPTS.first()) }
    var rawResult by remember { mutableStateOf("") }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    var applied by remember { mutableStateOf(false) }

    val parsed = remember(rawResult, streaming) {
        if (streaming || rawResult.isBlank()) null else ElementAiFillEngine.parseResponse(rawResult)
    }
    val mergeResult = remember(parsed, overwrite) {
        parsed?.let { ElementAiFillEngine.merge(template, draft, it, overwrite) }
    }

    fun ask() {
        val text = instruction.trim()
        if (text.isBlank() || streaming) return
        if (provider.apiKey.isBlank()) {
            error = "请先在「AI 法律助手 → 设置」中填入 API Key"
            return
        }
        error = null
        rawResult = ""
        applied = false
        streaming = true
        client.reset()
        val userMsg = ElementAiFillEngine.buildUserMessage(template, draft, text)
        scope.launch {
            try {
                val r = client.stream(
                    provider, slot,
                    listOf(
                        ChatTurn("system", ElementAiFillEngine.SYSTEM_PROMPT),
                        ChatTurn("user", userMsg)
                    )
                ) { delta -> rawResult += delta.content }
                rawResult = r.content.ifBlank { rawResult }
            } catch (e: Exception) {
                error = when (e) {
                    is InterruptedException -> "已停止生成"
                    else -> "请求失败：${e.message ?: "未知错误"}"
                }
            } finally {
                streaming = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0, 0, 0, 0)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(horizontal = 16.dp)) {
            // 标题
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(28.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandTokens.BrandBronze,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("AI 填写要素", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "关闭") }
            }
            Text(
                "AI 按字段返回内容，确认后才填入；默认不覆盖你已填的内容。API Key 仅存本机。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )

            // 快捷指令
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ElementAiFillEngine.QUICK_PROMPTS.forEach { p ->
                    Surface(shape = RoundedCornerShape(14.dp),
                        color = if (instruction == p) BrandTokens.BrandRed.copy(alpha = 0.12f) else Color(0xFFF4F4F5),
                        modifier = Modifier.clickable { instruction = p }) {
                        Text(p, fontSize = 11.sp,
                            color = if (instruction == p) BrandTokens.BrandRed else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }

            // 指令输入
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = instruction, onValueChange = { instruction = it },
                    modifier = Modifier.weight(1f).background(Color(0xFFF4F4F5), RoundedCornerShape(18.dp)),
                    placeholder = { Text("告诉 AI 要补全哪些要素…", fontSize = 12.sp) },
                    singleLine = true, enabled = !streaming,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent, cursorColor = BrandTokens.BrandRed
                    ),
                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                )
                Spacer(Modifier.width(8.dp))
                if (streaming) {
                    FilledTonalIconButton(onClick = { client.cancel() }, shape = CircleShape) {
                        Icon(Icons.Default.Stop, contentDescription = "停止")
                    }
                } else {
                    FilledIconButton(onClick = { ask() }, enabled = instruction.isNotBlank(), shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = BrandTokens.BrandRed, disabledContainerColor = Color(0xFFE8E4DE))) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                    }
                }
            }

            error?.let {
                Text(it, fontSize = 11.sp, color = Color(0xFFB03A2E), modifier = Modifier.padding(top = 6.dp))
            }

            // 结果区
            if (rawResult.isNotBlank() || streaming) {
                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFFBF9F6),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("AI 返回${if (streaming) " · 生成中…" else ""}", fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                        Text(
                            if (showRaw) rawResult
                            else "将填入 ${mergeResult?.appliedKeys?.size ?: 0} 个字段 · 跳过 ${mergeResult?.skippedKeys?.size ?: 0} 个已填字段",
                            fontSize = 12.sp, color = BrandTokens.BrandInk,
                            lineHeight = 18.sp, modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp)
                        )
                        // 变更预览（字段标签 → 值）
                        if (!streaming && mergeResult != null && mergeResult.appliedKeys.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("填入预览：", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                            mergeResult.appliedKeys.take(12).forEach { key ->
                                val label = ElementAiFillEngine.collectFields(template)
                                    .firstOrNull { it.key == key }?.label ?: key
                                val valText = parsed?.values?.get(key).orEmpty()
                                Text("· $label：${valText.take(50)}", fontSize = 10.sp,
                                    color = Color(0xFF666666), modifier = Modifier.padding(top = 2.dp))
                            }
                            if (mergeResult.appliedKeys.size > 12) {
                                Text("… 还有 ${mergeResult.appliedKeys.size - 12} 个字段", fontSize = 10.sp,
                                    color = Color(0xFF999999), modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showRaw = !showRaw }) {
                                Text(if (showRaw) "看摘要" else "看原文")
                            }
                        }
                    }
                }

                if (!streaming && mergeResult != null && mergeResult.appliedKeys.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Checkbox(checked = overwrite, onCheckedChange = { overwrite = it })
                        Text("覆盖已填内容", fontSize = 11.sp, color = Color(0xFF666666))
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                if (!applied) {
                                    onApply(mergeResult.draft)
                                    applied = true
                                    Toast.makeText(context, "已填入 ${mergeResult.appliedKeys.size} 个字段", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed),
                            modifier = Modifier.height(36.dp)
                        ) { Text("确认填入 ${mergeResult.appliedKeys.size} 项", fontSize = 12.sp) }
                    }
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
