package com.wb.mdgw.docgen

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
 * 生成文书模块「AI 填表」浮层（仿要素式文书 ElementAiFillSheet）。
 *
 * 两种模式：
 *  - **粘贴文书拆解**：粘贴起诉状/答辩状等原文，AI 拆解到各字段 key；
 *  - **指令补全**：用快捷指令让 AI 补全空白字段。
 *
 * 特性：
 *  - 结果按 (docTypeCode, caseKey) 缓存，关闭后重开可一键复用，不重复消耗 Token；
 *  - 识别完成或缓存复用时自动填入，逐条勾选可微调后重填；
 *  - 默认不覆盖用户已填内容。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocGenAiFillSheet(
    docTypeCode: String,
    caseKey: String,
    doc: FieldDoc,
    /** 回传合并后的字段，以及本次由 AI 填入的 key（供主界面记录角标元数据） */
    onApply: (List<RuleLine>, Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { AiSettingsStore.provider(context) }
    val slot = remember { AiSettingsStore.slot(context) }
    val client = remember { AiClient() }

    val cached = remember { DocGenAiFillCacheStore.find(context, docTypeCode, caseKey) }
    var mode by remember { mutableIntStateOf(cached?.mode ?: 0) } // 0=粘贴文书拆解 1=指令补全
    val prompts = if (mode == 0) DocGenAiFillEngine.EXTRACT_PROMPTS else DocGenAiFillEngine.QUICK_PROMPTS
    var instruction by remember {
        mutableStateOf(
            cached?.instruction?.takeIf { it.isNotBlank() }
                ?: DocGenAiFillEngine.EXTRACT_PROMPTS.first()
        )
    }
    var document by remember { mutableStateOf(cached?.document.orEmpty()) }
    var rawResult by remember { mutableStateOf(cached?.rawResult.orEmpty()) }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(cached?.overwrite ?: false) }
    var showRaw by remember { mutableStateOf(false) }
    // v5.2.0：重开时用缓存里的勾选态初始化；无缓存时由 parse 结果全选（下方 LaunchedEffect 兜底）
    var selected by remember { mutableStateOf(cached?.selectedKeys ?: emptySet()) }
    val baseDoc = remember { doc }
    var autoFilledFor by remember { mutableStateOf<String?>(null) }
    var fillNotice by remember { mutableStateOf("") }

    fun persistCache(applied: Set<String> = selected) {
        // v5.2.0：把应用过的字段值也存进缓存，字段值被清空后可从缓存恢复
        val parsedNow = DocGenAiFillEngine.parseResponse(rawResult)
        val valuesSnapshot = parsedNow.values.filterKeys { it in applied }
        DocGenAiFillCacheStore.save(
            context,
            DocGenAiFillCache(
                docTypeCode = docTypeCode,
                caseKey = caseKey,
                mode = mode,
                instruction = instruction,
                document = document,
                rawResult = rawResult,
                overwrite = overwrite,
                selectedKeys = applied,
                appliedValues = valuesSnapshot
            )
        )
    }

    // 识别完成或缓存复用时：初始化选中态并自动填入（监听 streaming，流式结束内容可能不再变化）
    LaunchedEffect(rawResult, streaming) {
        if (!streaming && rawResult.isNotBlank()) {
            val p = DocGenAiFillEngine.parseResponse(rawResult)
            selected = p.values.keys.toSet()
            if (autoFilledFor != rawResult) {
                autoFilledFor = rawResult
                val merged = DocGenAiFillEngine.merge(baseDoc, p, overwrite)
                if (merged.appliedKeys.isNotEmpty()) {
                    onApply(merged.lines, merged.appliedKeys.toSet())
                    fillNotice = "已自动填入 ${merged.appliedKeys.size} 项，可勾选微调后重新填入"
                    // v5.2.0：自动填入后立即固化勾选态与值快照，重开可恢复
                    persistCache(merged.appliedKeys.toSet())
                } else {
                    fillNotice = "识别结果未新增字段（已填内容默认保留）"
                }
            }
        }
    }

    val parsed = remember(rawResult, streaming) {
        if (streaming || rawResult.isBlank()) null else DocGenAiFillEngine.parseResponse(rawResult)
    }
    val selectedResult = remember(parsed, selected) {
        parsed?.copy(values = parsed.values.filterKeys { it in selected })
    }
    val mergeResult = remember(selectedResult, overwrite, baseDoc) {
        selectedResult?.let { DocGenAiFillEngine.merge(baseDoc, it, overwrite) }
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
            DocGenAiFillEngine.SYSTEM_PROMPT_EXTRACT to
                DocGenAiFillEngine.buildUserMessageFromDocument(baseDoc, document, text)
        } else {
            DocGenAiFillEngine.SYSTEM_PROMPT to
                DocGenAiFillEngine.buildUserMessage(baseDoc, text)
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
                document = text.take(DocGenAiFillEngine.MAX_DOCUMENT_CHARS)
                error = null
            }
        } catch (_: Exception) {
            Toast.makeText(context, "读取剪贴板失败", Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0, 0, 0, 0)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(horizontal = 16.dp)) {
            // 标题 + 缓存徽标
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(28.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandTokens.BrandBronze,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("AI 填表", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                if (canReuse) {
                    Surface(shape = RoundedCornerShape(12.dp), color = BrandTokens.BrandRed.copy(alpha = 0.10f),
                        modifier = Modifier.clickable { error = null }) {
                        Text("已识别 · 可复用", fontSize = 10.sp, color = BrandTokens.BrandRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "关闭") }
            }

            // 模式切换 + 清空缓存
            Row(Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("粘贴文书拆解", "指令补全").forEachIndexed { idx, label ->
                    Surface(shape = RoundedCornerShape(16.dp),
                        color = if (mode == idx) BrandTokens.BrandRed else Color(0xFFF0EEEA),
                        modifier = Modifier.clickable {
                            mode = idx
                            instruction = if (idx == 0) DocGenAiFillEngine.EXTRACT_PROMPTS.first()
                                else DocGenAiFillEngine.QUICK_PROMPTS.first()
                            error = null
                        }) {
                        Text(label, fontSize = 12.sp,
                            color = if (mode == idx) Color.White else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                if (cached != null) {
                    Text("清空缓存", fontSize = 11.sp, color = Color(0xFF999999),
                        modifier = Modifier.clickable {
                            DocGenAiFillCacheStore.delete(context, docTypeCode, caseKey)
                            document = ""
                            rawResult = ""
                            instruction = if (mode == 0) DocGenAiFillEngine.EXTRACT_PROMPTS.first()
                                else DocGenAiFillEngine.QUICK_PROMPTS.first()
                            selected = emptySet()
                            autoFilledFor = null
                            fillNotice = ""
                            error = null
                            Toast.makeText(context, "缓存已清空", Toast.LENGTH_SHORT).show()
                        }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
            }

            if (mode == 0) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("文书原文", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = BrandTokens.BrandBronze, modifier = Modifier.weight(1f))
                    Text("粘贴", fontSize = 11.sp, color = BrandTokens.BrandRed,
                        modifier = Modifier.clickable { pasteFromClipboard() }
                            .background(BrandTokens.BrandRed.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空", fontSize = 11.sp, color = Color(0xFF888888),
                        modifier = Modifier.clickable { document = "" }
                            .background(Color(0xFFF0EEEA), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp))
                }
                OutlinedTextField(
                    value = document,
                    onValueChange = { document = it.take(DocGenAiFillEngine.MAX_DOCUMENT_CHARS) },
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp),
                    placeholder = {
                        Text("粘贴起诉状、答辩状、代理词等法律文书全文…\n\n例如：\n民事起诉状\n原告：张三，男，1980年1月1日生…\n被告：李四…\n诉讼请求：1. 判令被告偿还借款 100000 元…",
                            fontSize = 12.sp, color = Color(0xFFAAAAAA), lineHeight = 18.sp)
                    },
                    enabled = !streaming,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 18.sp)
                )
                Text("${document.length} / ${DocGenAiFillEngine.MAX_DOCUMENT_CHARS} 字",
                    fontSize = 10.sp, color = Color(0xFFAAAAAA),
                    modifier = Modifier.align(Alignment.End).padding(top = 2.dp))
            }

            // 快捷指令
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    placeholder = { Text("告诉 AI 要拆解/补全哪些字段…", fontSize = 12.sp) },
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

            // 结果区：逐条勾选 + 独立滚动
            if (rawResult.isNotBlank() || streaming) {
                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFFBF9F6),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("AI 返回${if (streaming) " · 生成中…" else " · 已缓存"}", fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                        if (fillNotice.isNotBlank() && !streaming) {
                            Surface(shape = RoundedCornerShape(8.dp), color = BrandTokens.BrandRed.copy(alpha = 0.08f),
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
                                Text("✓ $fillNotice", fontSize = 10.sp, color = BrandTokens.BrandRed,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                        // v5.2.0：缓存里存了 AI 填过的值，当前被清空时可一键恢复
                        val lostValues = cached?.appliedValues?.filter { (k, v) ->
                            v.isNotBlank() && baseDoc.lines.firstOrNull { it.isField && it.key == k }?.value.isNullOrBlank()
                        }.orEmpty()
                        if (lostValues.isNotEmpty() && !streaming) {
                            TextButton(
                                onClick = {
                                    val restored = baseDoc.lines.map { line ->
                                        if (line.isField && line.key in lostValues && line.value.isBlank())
                                            line.copy(value = lostValues[line.key].orEmpty())
                                        else line
                                    }
                                    onApply(restored, lostValues.keys.toSet())
                                    fillNotice = "已从缓存恢复 ${lostValues.size} 项 AI 填写值"
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("恢复 ${lostValues.size} 项被清空的 AI 值", fontSize = 11.sp)
                            }
                        }
                        if (showRaw) {
                            Text(rawResult, fontSize = 11.sp, color = BrandTokens.BrandInk, lineHeight = 16.sp,
                                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                                    .padding(top = 4.dp))
                        } else if (streaming) {
                            Text("正在拆解要素…", fontSize = 11.sp, color = Color(0xFF9A9A9A),
                                modifier = Modifier.padding(top = 4.dp))
                        } else {
                            val fields = DocGenAiFillEngine.collectFields(baseDoc)
                            val appliedKeys = mergeResult?.appliedKeys ?: emptyList()
                            val skippedCount = mergeResult?.skippedKeys?.size ?: 0
                            Text("当前勾选 ${appliedKeys.size} 项 · 跳过 $skippedCount 项已填（点字段可取消勾选后重填）",
                                fontSize = 11.sp, color = BrandTokens.BrandInk, modifier = Modifier.padding(top = 4.dp))
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                                parsed?.values?.keys?.forEach { key ->
                                    val label = fields.firstOrNull { it.key == key }?.label ?: key
                                    val valText = parsed.values[key].orEmpty()
                                    val willApply = key in selected
                                    Row(Modifier.fillMaxWidth().clickable {
                                        selected = if (key in selected) selected - key else selected + key
                                    }.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                                        Checkbox(checked = willApply, onCheckedChange = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                                color = if (willApply) BrandTokens.BrandInk else Color(0xFFAAAAAA))
                                            Text(valText.replace("\n", " ").take(70), fontSize = 10.sp, color = Color(0xFF888888))
                                        }
                                    }
                                }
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

                if (!streaming && mergeResult != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Checkbox(checked = overwrite, onCheckedChange = { overwrite = it; persistCache() },
                            modifier = Modifier.size(22.dp))
                        Text("覆盖已填", fontSize = 11.sp, color = Color(0xFF666666))
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                onApply(mergeResult.lines, mergeResult.appliedKeys.toSet())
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
