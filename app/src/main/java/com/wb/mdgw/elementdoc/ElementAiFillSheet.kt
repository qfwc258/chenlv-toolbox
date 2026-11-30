package com.wb.mdgw.elementdoc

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
 * 要素式文书「AI 填写要素」浮层。
 *
 * 两种模式：
 *  - **粘贴文书拆解**：粘贴起诉状/答辩状等原文，AI 拆解要素回填（[ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT]）；
 *  - **指令补全**：用快捷指令让 AI 补全表述性要素（[ElementAiFillEngine.SYSTEM_PROMPT]）。
 *
 * AI 按字段 key 返回 JSON，解析后展示「将填入 N 个字段 / 跳过 M 个已填字段」，
 * 用户确认后才合并进草稿，绝不覆盖已有内容（除非勾选覆盖）。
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

    var mode by remember { mutableIntStateOf(0) } // 0=粘贴文书拆解 1=指令补全
    var instruction by remember { mutableStateOf(ElementAiFillEngine.EXTRACT_PROMPTS.first()) }
    var document by remember { mutableStateOf("") }
    var rawResult by remember { mutableStateOf("") }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    var applied by remember { mutableStateOf(false) }

    val prompts = if (mode == 0) ElementAiFillEngine.EXTRACT_PROMPTS else ElementAiFillEngine.QUICK_PROMPTS
    val parsed = remember(rawResult, streaming) {
        if (streaming || rawResult.isBlank()) null else ElementAiFillEngine.parseResponse(rawResult)
    }
    val mergeResult = remember(parsed, overwrite) {
        parsed?.let { ElementAiFillEngine.merge(template, draft, it, overwrite) }
    }

    fun ask() {
        val text = instruction.trim()
        if (text.isBlank() || streaming) return
        if (mode == 0 && document.isBlank()) {
            error = "请先粘贴法律文书原文"
            return
        }
        if (provider.apiKey.isBlank()) {
            error = "请先在「AI 法律助手 → 设置」中填入 API Key"
            return
        }
        error = null
        rawResult = ""
        applied = false
        streaming = true
        client.reset()
        val (system, userMsg) = if (mode == 0) {
            ElementAiFillEngine.SYSTEM_PROMPT_EXTRACT to
                ElementAiFillEngine.buildUserMessageFromDocument(template, draft, document, text)
        } else {
            ElementAiFillEngine.SYSTEM_PROMPT to
                ElementAiFillEngine.buildUserMessage(template, draft, text)
        }
        scope.launch {
            try {
                val r = client.stream(
                    provider, slot,
                    listOf(ChatTurn("system", system), ChatTurn("user", userMsg))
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

    fun pasteFromClipboard() {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            if (text.isBlank()) {
                Toast.makeText(context, "剪贴板没有文本", Toast.LENGTH_SHORT).show()
            } else {
                document = text.take(ElementAiFillEngine.MAX_DOCUMENT_CHARS)
                error = null
            }
        } catch (_: Exception) {
            Toast.makeText(context, "读取剪贴板失败", Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0, 0, 0, 0)) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(horizontal = 16.dp)
        ) {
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
                "粘贴起诉状等文书，AI 拆解要素回填；推断项标注「（待核对）」。确认后才填入，默认不覆盖已填内容。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )

            // 模式切换
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("粘贴文书拆解", "指令补全").forEachIndexed { idx, label ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (mode == idx) BrandTokens.BrandRed else Color(0xFFF0EEEA),
                        modifier = Modifier.clickable {
                            mode = idx
                            instruction = prompts[idx]
                            error = null
                        }
                    ) {
                        Text(
                            label, fontSize = 12.sp,
                            color = if (mode == idx) Color.White else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (mode == 0) {
                // 粘贴文书：多行大输入框 + 粘贴/清空按钮
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("文书原文", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = BrandTokens.BrandBronze, modifier = Modifier.weight(1f))
                    Text(
                        "粘贴", fontSize = 11.sp, color = BrandTokens.BrandRed,
                        modifier = Modifier.clickable { pasteFromClipboard() }
                            .background(BrandTokens.BrandRed.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "清空", fontSize = 11.sp, color = Color(0xFF888888),
                        modifier = Modifier.clickable { document = "" }
                            .background(Color(0xFFF0EEEA), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                OutlinedTextField(
                    value = document,
                    onValueChange = { document = it.take(ElementAiFillEngine.MAX_DOCUMENT_CHARS) },
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp),
                    placeholder = {
                        Text(
                            "粘贴起诉状、答辩状、代理词等法律文书全文…\n\n例如：\n民事起诉状\n原告：张三，男，1980年1月1日生，住北京市朝阳区…\n被告：李四…\n诉讼请求：1. 判令被告偿还借款 100000 元…\n事实与理由：…",
                            fontSize = 12.sp, color = Color(0xFFAAAAAA), lineHeight = 18.sp
                        )
                    },
                    enabled = !streaming,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 18.sp)
                )
                Text(
                    "${document.length} / ${ElementAiFillEngine.MAX_DOCUMENT_CHARS} 字",
                    fontSize = 10.sp, color = Color(0xFFAAAAAA),
                    modifier = Modifier.align(Alignment.End).padding(top = 2.dp)
                )
            } else {
                Spacer(Modifier.height(8.dp))
            }

            // 快捷指令
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                prompts.forEach { p ->
                    Surface(shape = RoundedCornerShape(14.dp),
                        color = if (instruction == p) BrandTokens.BrandRed.copy(alpha = 0.12f) else Color(0xFFF4F4F5),
                        modifier = Modifier.clickable { instruction = p }) {
                        Text(p, fontSize = 11.sp,
                            color = if (instruction == p) BrandTokens.BrandRed else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }

            // 指令输入 + 发送
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = instruction, onValueChange = { instruction = it },
                    modifier = Modifier.weight(1f).background(Color(0xFFF4F4F5), RoundedCornerShape(18.dp)),
                    placeholder = { Text("告诉 AI 要拆解/补全哪些要素…", fontSize = 12.sp) },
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
                    FilledIconButton(
                        onClick = { ask() },
                        enabled = instruction.isNotBlank() && (mode == 1 || document.isNotBlank()),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = BrandTokens.BrandRed, disabledContainerColor = Color(0xFFE8E4DE)
                        )
                    ) {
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
                            lineHeight = 18.sp,
                            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp)
                        )
                        // 变更预览（字段标签 → 值）
                        if (!streaming && mergeResult != null && mergeResult.appliedKeys.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("填入预览：", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                            val fields = ElementAiFillEngine.collectFields(template)
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                                mergeResult.appliedKeys.take(30).forEach { key ->
                                    val label = fields.firstOrNull { it.key == key }?.label ?: key
                                    val valText = parsed?.values?.get(key).orEmpty()
                                    Text("· $label：${valText.take(60)}", fontSize = 10.sp,
                                        color = Color(0xFF666666), modifier = Modifier.padding(top = 2.dp))
                                }
                                if (mergeResult.appliedKeys.size > 30) {
                                    Text("… 还有 ${mergeResult.appliedKeys.size - 30} 个字段", fontSize = 10.sp,
                                        color = Color(0xFF999999), modifier = Modifier.padding(top = 2.dp))
                                }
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
            } else if (mode == 1) {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
