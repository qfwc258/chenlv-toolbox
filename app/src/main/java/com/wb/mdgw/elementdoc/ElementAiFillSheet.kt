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
 * 特性：
 *  - 结果按 (templateId, caseName) 缓存（[ElementAiFillCacheStore]），关闭后重开可一键复用，不重复消耗 Token；
 *  - AI 回填以官方原表骨架为准（[ElementAiFillEngine.reflowToTemplate]），保分行/同行/勾选框，勾选自动点亮；
 *  - 填入预览逐条可勾选，只把勾选的字段合并进草稿；默认不覆盖已填内容。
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

    // 从缓存恢复上次状态（按 templateId + caseName）
    val cached = remember { ElementAiFillCacheStore.find(context, template.id, draft.caseName) }
    var mode by remember { mutableIntStateOf(cached?.mode ?: 0) } // 0=粘贴文书拆解 1=指令补全
    var instruction by remember {
        mutableStateOf(
            cached?.instruction?.takeIf { it.isNotBlank() }
                ?: ElementAiFillEngine.EXTRACT_PROMPTS.first()
        )
    }
    var document by remember { mutableStateOf(cached?.document.orEmpty()) }
    var rawResult by remember { mutableStateOf(cached?.rawResult.orEmpty()) }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(cached?.overwrite ?: false) }
    var showRaw by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 进入浮层时的草稿快照：自动填入与逐条微调都基于它，避免 onApply 后草稿变化导致重复叠加
    val baseDraft = remember { draft }
    // 已自动填入对应的 rawResult，防止重组时重复填入
    var autoFilledFor by remember { mutableStateOf<String?>(null) }
    var fillNotice by remember { mutableStateOf("") }

    // 识别完成或缓存复用时：初始化选中态并自动填入。
    // 必须监听 streaming——流式结束时 rawResult 内容可能不再变化，只靠 rawResult 触发会导致首次识别不填入。
    LaunchedEffect(rawResult, streaming) {
        if (!streaming && rawResult.isNotBlank()) {
            val p = ElementAiFillEngine.parseResponse(rawResult)
            selected = p.values.keys.toSet()
            if (autoFilledFor != rawResult) {
                autoFilledFor = rawResult
                val merged = ElementAiFillEngine.merge(template, baseDraft, p, overwrite)
                if (merged.appliedKeys.isNotEmpty()) {
                    onApply(merged.draft)
                    fillNotice = "已自动填入 ${merged.appliedKeys.size} 项，可勾选微调后重新填入"
                } else {
                    fillNotice = "识别结果未新增字段（已填内容默认保留）"
                }
            }
        }
    }

    fun persistCache() {
        ElementAiFillCacheStore.save(
            context,
            ElementAiFillCache(
                templateId = template.id,
                caseName = draft.caseName,
                mode = mode,
                instruction = instruction,
                document = document,
                rawResult = rawResult,
                overwrite = overwrite
            )
        )
    }

    val prompts = if (mode == 0) ElementAiFillEngine.EXTRACT_PROMPTS else ElementAiFillEngine.QUICK_PROMPTS
    val parsed = remember(rawResult, streaming) {
        if (streaming || rawResult.isBlank()) null else ElementAiFillEngine.parseResponse(rawResult)
    }
    // 只合并用户勾选的字段
    val selectedResult = remember(parsed, selected) {
        parsed?.copy(values = parsed.values.filterKeys { it in selected })
    }
    val mergeResult = remember(selectedResult, overwrite, baseDraft) {
        selectedResult?.let { ElementAiFillEngine.merge(template, baseDraft, it, overwrite) }
    }
    val canReuse = cached?.hasResult == true && !streaming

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
        selected = emptySet()
        autoFilledFor = null
        fillNotice = ""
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
                persistCache()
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
            // 标题 + 缓存状态徽标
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
                if (canReuse) {
                    Surface(shape = RoundedCornerShape(12.dp), color = BrandTokens.BrandRed.copy(alpha = 0.10f),
                        modifier = Modifier.clickable {
                            // 一键复用：结果已在 rawResult 中，无需重新请求
                            error = null
                        }) {
                        Text("已识别 · 可复用", fontSize = 10.sp, color = BrandTokens.BrandRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "关闭") }
            }

            // 模式切换 + 清空缓存
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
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
                Spacer(Modifier.weight(1f))
                if (cached != null) {
                    Text("清空缓存", fontSize = 11.sp, color = Color(0xFF999999),
                        modifier = Modifier.clickable {
                            ElementAiFillCacheStore.delete(context, template.id, draft.caseName)
                            document = ""
                            rawResult = ""
                            instruction = prompts[mode]
                            selected = emptySet()
                            autoFilledFor = null
                            fillNotice = ""
                            error = null
                            Toast.makeText(context, "缓存已清空", Toast.LENGTH_SHORT).show()
                        }.padding(horizontal = 6.dp, vertical = 4.dp))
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
                Text(it, fontSize = 11.sp, color = Color(0xFFB03A2E), modifier = Modifier.padding(top = 4.dp))
            }

            // 结果区：分区 + 逐条勾选 + 独立滚动
            if (rawResult.isNotBlank() || streaming) {
                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFFBF9F6),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("AI 返回${if (streaming) " · 生成中…" else " · 已缓存"}", fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                        if (fillNotice.isNotBlank() && !streaming) {
                            Surface(shape = RoundedCornerShape(8.dp),
                                color = BrandTokens.BrandRed.copy(alpha = 0.08f),
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
                                Text("✓ $fillNotice", fontSize = 10.sp, color = BrandTokens.BrandRed,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                        if (showRaw) {
                            Text(rawResult, fontSize = 11.sp, color = BrandTokens.BrandInk,
                                lineHeight = 16.sp,
                                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                                    .padding(top = 4.dp))
                        } else if (streaming) {
                            Text("正在拆解要素…", fontSize = 11.sp, color = Color(0xFF9A9A9A),
                                modifier = Modifier.padding(top = 4.dp))
                        } else {
                            val fields = ElementAiFillEngine.collectFields(template)
                            val appliedKeys = mergeResult?.appliedKeys ?: emptyList()
                            val skippedCount = mergeResult?.skippedKeys?.size ?: 0
                            Text(
                                "当前勾选 ${appliedKeys.size} 项 · 跳过 $skippedCount 项已填（点字段可取消勾选后重填）",
                                fontSize = 11.sp, color = BrandTokens.BrandInk, modifier = Modifier.padding(top = 4.dp)
                            )
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                                parsed?.values?.keys?.forEach { key ->
                                    val label = fields.firstOrNull { it.key == key }?.label ?: key
                                    val valText = parsed.values[key].orEmpty()
                                    val willApply = key in selected
                                    Row(
                                        Modifier.fillMaxWidth().clickable {
                                            selected = if (key in selected) selected - key else selected + key
                                        }.padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Checkbox(checked = willApply, onCheckedChange = null,
                                            modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                                color = if (willApply) BrandTokens.BrandInk else Color(0xFFAAAAAA))
                                            // 完整行文本只显示冒号后的填入值，避免整段前缀淹没预览
                                            val preview = valText.substringAfter('：').substringAfter(':').trim()
                                                .ifBlank { valText }.replace("\n", " ")
                                            Text(preview.take(70), fontSize = 10.sp, color = Color(0xFF888888))
                                        }
                                    }
                                }
                                // 材料未提供、建议人工补填的缺口（参照官方批量转写引擎）
                                val missing = parsed?.missingChecklist.orEmpty().filter { it.isNotBlank() }
                                if (missing.isNotEmpty()) {
                                    Text("建议补填：", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB03A2E), modifier = Modifier.padding(top = 8.dp))
                                    missing.forEach { m ->
                                        Text("· $m", fontSize = 10.sp, color = Color(0xFF9A6A5A),
                                            modifier = Modifier.padding(top = 2.dp))
                                    }
                                }
                            }
                        }
                        TextButton(onClick = { showRaw = !showRaw }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                            Text(if (showRaw) "看填入预览" else "看 AI 原文", fontSize = 11.sp)
                        }
                    }
                }

                // 操作区：覆盖勾选 + 微调后重新填入（识别完成已自动填入，这里用于取消部分勾选后重填）
                if (!streaming && mergeResult != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Checkbox(checked = overwrite, onCheckedChange = {
                            overwrite = it
                            persistCache()
                        }, modifier = Modifier.size(22.dp))
                        Text("覆盖已填", fontSize = 11.sp, color = Color(0xFF666666))
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                onApply(mergeResult.draft)
                                fillNotice = "已按勾选重新填入 ${mergeResult.appliedKeys.size} 项"
                            },
                            enabled = mergeResult.appliedKeys.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed),
                            modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 150.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("按勾选重填 ${mergeResult.appliedKeys.size} 项", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
