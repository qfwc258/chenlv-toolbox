package com.wb.mdgw.ai

import com.wb.mdgw.UI_SPACE_CARD

import com.wb.mdgw.UI_RADIUS_SM
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_RADIUS_LG

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import kotlinx.coroutines.launch

/**
 * 通用 AI 调用浮层：供各业务模块复用。
 *
 * @param title 浮层标题
 * @param contextText 模块当前内容（自动作为用户消息前置上下文）
 * @param systemPrompt 该模块的专属系统提示词
 * @param quickPrompts 快捷指令（点击填入输入框）
 * @param applyLabel 回填按钮文案（null 表示不显示回填）
 * @param onApply 回填回调，把 AI 结果交回模块
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiInvokeSheet(
    title: String,
    contextText: String,
    systemPrompt: String,
    quickPrompts: List<String> = emptyList(),
    applyLabel: String? = "应用到文档",
    onApply: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { AiSettingsStore.activeProvider(context) }
    val slot = remember { AiSettingsStore.slot(context) }
    val client = remember { AiClient() }

    var instruction by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showContext by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    fun ask() {
        val text = instruction.trim()
        if (text.isBlank() || streaming) return
        if (provider.apiKey.isBlank()) {
            error = "请先在「AI 法律助手 → 设置」中填入 API Key"
            return
        }
        error = null
        result = ""
        streaming = true
        client.reset()
        val body = buildString {
            if (contextText.isNotBlank()) {
                append("【当前文档内容】\n")
                append(contextText.take(12000))
                append("\n\n")
            }
            append("【任务】\n").append(text)
        }
        scope.launch {
            try {
                val r = client.stream(
                    provider, slot,
                    listOf(ChatTurn("system", systemPrompt), ChatTurn("user", body))
                ) { delta -> result += delta.content }
                result = r.content.ifBlank { result }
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

    fun copyResult() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI 结果", result))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        windowInsets = WindowInsets(0, 0, 0, 0),
        sheetState = sheetState
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(1f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(28.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandTokens.BrandBronze,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "关闭") }
            }

            Text("把当前内容交给 AI，按指令处理后再回填。API Key 仅存本机。", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))

            // 上下文预览（可折叠）
            Row(modifier = Modifier.clickable { showContext = !showContext }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("当前内容 ${contextText.length} 字", fontSize = 11.sp, color = BrandTokens.BrandBronze)
                Icon(if (showContext) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null, modifier = Modifier.size(16.dp), tint = BrandTokens.BrandBronze)
            }
            if (showContext) {
                Surface(shape = UI_RADIUS_MD, color = Color(0xFFF7F7F8),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 90.dp)) {
                    Text(contextText.ifBlank { "（当前内容为空）" }, fontSize = 11.sp, color = Color(0xFF777777),
                        modifier = Modifier.padding(8.dp).verticalScroll(rememberScrollState()))
                }
            }

            // 快捷指令
            if (quickPrompts.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickPrompts.forEach { p ->
                        Surface(shape = UI_RADIUS_LG, color = Color(0xFFF4F4F5),
                            modifier = Modifier.clickable { instruction = p }) {
                            Text(p, fontSize = 11.sp, color = BrandTokens.BrandInk,
                                modifier = Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 6.dp))
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = instruction, onValueChange = { instruction = it },
                    modifier = Modifier.weight(1f).background(Color(0xFFF4F4F5), UI_RADIUS_LG),
                    placeholder = { Text("输入处理指令…", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !streaming,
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
            if (result.isNotBlank() || streaming) {
                Surface(shape = UI_RADIUS_MD, color = Color(0xFFFBF9F6),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    Column(Modifier.padding(UI_SPACE_CARD)) {
                        Text("AI 结果${if (streaming) " · 生成中…" else ""}", fontSize = 11.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = BrandTokens.BrandBronze)
                        Text(result.ifBlank { "正在连接模型…" }, fontSize = 13.sp, color = BrandTokens.BrandInk,
                            lineHeight = 20.sp, modifier = Modifier.verticalScroll(scroll).padding(top = 6.dp))
                    }
                }
                Row(Modifier.padding(top = 8.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { copyResult() }) { Text("复制") }
                    if (applyLabel != null && onApply != null && !streaming && result.isNotBlank()) {
                        Button(onClick = { onApply(result); onDismiss() },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed)) {
                            Text(applyLabel)
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
