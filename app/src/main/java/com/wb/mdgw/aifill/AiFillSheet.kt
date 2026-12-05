package com.wb.mdgw.aifill

import com.wb.mdgw.UI_SPACE_MD

import com.wb.mdgw.UI_SPACE_CARD

import com.wb.mdgw.UI_RADIUS_SM
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_RADIUS_LG

import android.content.ClipboardManager
import android.content.ClipData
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
 * 全 App 统一的「AI 填表」浮层。
 *
 * 任何需要 AI 填表的页面只需实现 [AiFormAdapter] 并提供 scopeKey，即可获得：
 *  - 粘贴文书拆解 / 指令补全双模式；
 *  - 粘贴板一键粘贴、快捷指令、流式输出、随时停止；
 *  - 识别完成自动填入、逐条勾选微调、覆盖已填开关；
 *  - 结果缓存复用（免 Token）、被清空 AI 值一键恢复。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiFillSheet(
    adapter: AiFormAdapter,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { AiSettingsStore.provider(context) }
    // 填表固定走独立槽位（默认快速），不被聊天页的「深度思考」开关拖慢
    val slot = remember { AiSettingsStore.fillSlot(context) }
    val client = remember { AiClient() }

    // 统一关闭入口：关闭前取消流式请求，避免浮层关掉后后台还在跑、结果写进已销毁的实例
    fun safeDismiss() {
        client.cancel()
        onDismiss()
    }

    val cached = remember { AiFillCacheStore.find(context, adapter.scopeKey) }
    // 始终默认打开「外部模型」模式：不耗 App Token，复制提示词到豆包等免费模型跑即可。
    // 无论有无缓存都强制外部模式（用户每次进来都走这条最省成本的链路）。
    var mode by remember { mutableIntStateOf(AiFillCore.MODE_EXTERNAL) }
    val prompts = if (mode == AiFillCore.MODE_INSTRUCT) AiFillCore.QUICK_PROMPTS else AiFillCore.EXTRACT_PROMPTS
    var instruction by remember {
        mutableStateOf(
            cached?.instruction?.takeIf { it.isNotBlank() }
                ?: AiFillCore.EXTRACT_PROMPTS.first()
        )
    }
    var document by remember { mutableStateOf(cached?.document.orEmpty()) }
    var rawResult by remember { mutableStateOf(cached?.rawResult.orEmpty()) }
    var streaming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var overwrite by remember { mutableStateOf(cached?.overwrite ?: false) }
    var showRaw by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(cached?.selectedKeys ?: emptySet()) }
    // 用户在预览区手动改过的值 / 案名（从缓存恢复），空表示沿用 AI 原值
    var editedValues by remember { mutableStateOf(cached?.editedValues ?: emptyMap()) }
    var editedCaseName by remember { mutableStateOf(cached?.editedCaseName.orEmpty()) }
    // 缓存复用时预置为缓存结果：避免重新打开浮层就把缓存旧值自动回填、覆盖用户手动清空的字段。
    // 只有本次新生成（ask）/ 新解析（applyExternalJson）会把 autoFilledFor 置空，才会触发自动填入。
    var autoFilledFor by remember {
        mutableStateOf(cached?.rawResult?.takeIf { it.isNotBlank() })
    }
    var fillNotice by remember { mutableStateOf("") }

    fun fieldsNow(): List<AiFillCore.FillField> = adapter.fields()

    /** 把用户在预览区的手动修改覆盖到 AI 结果上（案名 + 各字段），全链路只走这一处 */
    fun effectiveResult(base: AiFillCore.AiFillResult): AiFillCore.AiFillResult =
        AiFillCore.applyEdits(base, editedValues, editedCaseName)

    fun persistCache(applied: Set<String> = selected) {
        // 快照取 AI 原值，但被手动改过的字段用改后值覆盖，保证「恢复被清空」也恢复成改后值
        val base = AiFillCore.parseResponse(rawResult).values.filterKeys { it in applied }
        val snapshot = base.mapValues { (k, v) -> editedValues[k].takeIf { !it.isNullOrBlank() } ?: v }
        AiFillCacheStore.save(
            context,
            AiFillCache(
                scopeKey = adapter.scopeKey,
                mode = mode,
                instruction = instruction,
                document = document,
                rawResult = rawResult,
                overwrite = overwrite,
                selectedKeys = applied,
                appliedValues = snapshot,
                editedValues = editedValues,
                editedCaseName = editedCaseName
            )
        )
    }

    // 只在本「新生成 / 新解析」完成时自动填入；缓存复用绝不自动回填，
    // 否则用户手动清空的字段会在重新打开浮层时被缓存旧值覆盖（对应「清空的值又回来了」bug）。
    // 缓存里被清空的 AI 值由下方「恢复 N 项被清空的 AI 值」按钮按需主动恢复。
    LaunchedEffect(rawResult, streaming, adapter) {
        if (!streaming && rawResult.isNotBlank() && autoFilledFor != rawResult) {
            autoFilledFor = rawResult
            val p = AiFillCore.parseResponse(rawResult)
            // 智能勾选：只勾选有实质内容的字段；空值/缺口字段不勾（勾了也会被合并跳过）
            // 勾选集合只在本次新识别时重置；缓存复用沿用用户上次的勾选
            selected = p.nonBlankKeys
            val applied = adapter.apply(effectiveResult(p), selected, overwrite)
            val extraNotice = adapter.lastApplyNotice()
            if (applied.isNotEmpty()) {
                fillNotice = "已自动填入 ${applied.size} 项，可勾选微调后重新填入" +
                    if (extraNotice.isNotBlank()) "；$extraNotice" else ""
                persistCache(applied)
            } else {
                fillNotice = if (extraNotice.isNotBlank()) extraNotice
                    else "识别结果未新增字段（已填内容默认保留）"
            }
        }
    }

    val parsed = remember(rawResult, streaming) {
        when {
            rawResult.isBlank() -> null
            streaming -> {
                // 生成中：容错解析已完整出现的字段，让用户看到字段逐个蹦出
                val partial = AiFillCore.parsePartialValues(rawResult)
                if (partial.isEmpty()) null else AiFillCore.AiFillResult(values = partial)
            }
            else -> AiFillCore.parseResponse(rawResult)
        }
    }
    // 流式生成中：把已完整收到的非空字段实时勾选，用户能看到字段"边蹦边勾"，
    // 而不是等生成完才突然全选。生成完成后上面的 LaunchedEffect 会用 nonBlankKeys 重新精确勾选。
    LaunchedEffect(parsed, streaming) {
        if (streaming && parsed != null) {
            val incoming = parsed.nonBlankKeys
            if (incoming.isNotEmpty() && !incoming.all { it in selected }) {
                selected = selected + incoming
            }
        }
    }

    val fields = fieldsNow()
    val selectedResult = remember(parsed, selected, editedValues, editedCaseName) {
        parsed?.let { eff ->
            val withEdits = effectiveResult(eff)
            withEdits.copy(values = withEdits.values.filterKeys { it in selected })
        }
    }
    val outcome = remember(selectedResult, overwrite, fields) {
        selectedResult?.let {
            AiFillCore.mergeValues(fields, it, overwrite, selected)
        }
    }
    val canReuse = cached?.hasResult == true && !streaming

    fun ask() {
        val text = instruction.trim()
        if (text.isBlank() || streaming) return
        if (mode == AiFillCore.MODE_EXTRACT && document.isBlank()) {
            error = "请先粘贴法律文书原文"
            return
        }
        if (provider.apiKey.isBlank()) {
            error = "请先在「AI 法律助手 → 设置」中填入 API Key"
            return
        }
        error = null
        // 每次新拆解都按模式重置覆盖策略：拆解=以原文为准覆盖旧值；补全=只填空白
        overwrite = (mode == AiFillCore.MODE_EXTRACT)
        rawResult = ""
        selected = emptySet()
        editedValues = emptyMap()
        editedCaseName = ""
        autoFilledFor = null
        fillNotice = ""
        streaming = true
        client.reset()
        val system = AiFillCore.systemPrompt(mode, adapter.flavor)
        val userMsg = AiFillCore.buildUserMessage(fieldsNow(), text, mode, document)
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
                document = text.take(AiFillCore.MAX_DOCUMENT_CHARS)
                error = null
            }
        } catch (_: Exception) {
            Toast.makeText(context, "读取剪贴板失败", Toast.LENGTH_SHORT).show()
        }
    }

    // 外部模型模式：粘回的 JSON 原文 / 刚复制的提示词种类（用于按钮反馈）
    var externalJson by remember { mutableStateOf("") }
    var copiedKind by remember { mutableStateOf<String?>(null) }
    // 案件原文框默认收起，点「复制完整提示词」时才展开；走「仅复制提示词」的人看不到它
    var showDocInput by remember { mutableStateOf(false) }
    LaunchedEffect(copiedKind) {
        if (copiedKind != null) {
            kotlinx.coroutines.delay(2500)
            copiedKind = null
        }
    }

    /**
     * 复制提示词到剪贴板。
     * @param withDocument true=连同案件原文+字段当前值一起复制；false=只复制指令+字段骨架，
     *                     不带任何案件信息（原文与字段当前值都不带），由用户在外部模型里自行贴原文。
     */
    fun copyExternalPrompt(withDocument: Boolean) {
        if (withDocument) {
            // 点「含案件」但原文为空：展开输入区让用户贴，不直接复制空提示词
            if (document.isBlank()) {
                showDocInput = true
                error = "请先粘贴法律文书原文（已展开输入框），或改用「仅复制提示词」"
                return
            }
        }
        val prompt = AiFillCore.buildExternalPrompt(
            fieldsNow(), document, instruction.trim(), adapter.flavor,
            includeDocument = withDocument, extraHint = adapter.extraPromptHint()
        )
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("填表提示词", prompt))
            copiedKind = if (withDocument) "full" else "plain"
            val hint = if (withDocument) "含案件原文与已填值" else "不含任何案件信息，记得先在模型里贴原文"
            Toast.makeText(context, "提示词已复制（${hint}，${prompt.length} 字），粘到豆包等模型即可", Toast.LENGTH_LONG).show()
            error = null
        }.getOrElse {
            Toast.makeText(context, "复制失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 外部模型返回的 JSON：一步到位——解析后直接填入表格并关闭浮层。
     * autoFilledFor 预置为本次 rawResult，阻止 LaunchedEffect 重复 apply。
     */
    fun applyExternalJson() {
        val text = externalJson.trim()
        if (text.isBlank()) {
            error = "请先粘贴外部模型返回的 JSON"
            return
        }
        val p = AiFillCore.parseResponse(text)
        if (!p.hasValues && p.caseName.isBlank()) {
            error = "未能从粘贴内容中解析出字段，请确认复制的是完整 JSON"
            return
        }
        val keys = p.values.keys + p.repeatedRows.keys

        fun doApply(typeNotice: String) {
            rawResult = text
            selected = keys
            editedValues = emptyMap()
            editedCaseName = ""
            autoFilledFor = text
            error = null
            // 外部模式粘贴整份 JSON 通常意图是整体替换：动态列表类表单（证据目录）强制覆盖已填字段
            val applied = adapter.apply(p, keys, overwrite || adapter.forceOverwriteOnExternal())
            persistCache(applied)
            val extra = listOf(typeNotice, adapter.lastApplyNotice()).filter { it.isNotBlank() }
                .joinToString("；")
            Toast.makeText(
                context,
                "已填入 ${applied.size} 项${if (extra.isNotBlank()) "；$extra" else ""}",
                Toast.LENGTH_LONG
            ).show()
            safeDismiss()
        }

        val target = adapter.detectTargetType(p)
        if (target != null && target.code != adapter.currentTypeCode()) {
            // 自动联动：先切到 JSON 对应的表格类型并重建表单，完成后再把值填入，避免填错当前表单
            adapter.requestTypeSwitch(target.code) {
                doApply("已识别为「${target.label}」并切换表格（${target.reason}）")
            }
        } else {
            doApply("")
        }
    }

    // 浮层本身始终全屏（见下方 sheetState）；输入区默认展开，保证一进来就能看到
    // 外部模型的「复制提示词 / 粘贴 JSON」入口。有缓存时结果区照样显示，两者并存。
    var expandPreview by remember { mutableStateOf(false) }

    // Material3 的 ModalBottomSheet 默认停在 PartiallyExpanded（半屏），必须
    // skipPartiallyExpanded=true 才会真正全屏展开，否则内容 fillMaxHeight 也会被裁在半屏。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { safeDismiss() },
        sheetState = sheetState,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(1f)
                .padding(horizontal = 16.dp)
        ) {
            // 标题 + 缓存徽标
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(28.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandTokens.BrandBronze,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(adapter.title, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                if (canReuse) {
                    Surface(shape = UI_RADIUS_MD, color = BrandTokens.BrandRed.copy(alpha = 0.10f),
                        modifier = Modifier.clickable { error = null }) {
                        Text("已识别 · 可复用", fontSize = 10.sp, color = BrandTokens.BrandRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = { safeDismiss() }) { Icon(Icons.Default.Close, contentDescription = "关闭") }
            }
            // 错误常驻标题下方：最大化预览时隐藏输入区，也能看到解析/复制失败原因
            error?.let {
                Text(it, fontSize = 11.sp, color = BrandTokens.BrandRed,
                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp))
            }

            // 展开预览时收起输入区，把全部空间让给填入结果
            if (!expandPreview) {
            // 模式切换 + 清空缓存
            Row(Modifier.fillMaxWidth().padding(top = UI_SPACE_CARD),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    AiFillCore.MODE_EXTRACT to "粘贴文书拆解",
                    AiFillCore.MODE_INSTRUCT to "指令补全",
                    AiFillCore.MODE_EXTERNAL to "外部模型"
                ).forEach { (idx, label) ->
                    Surface(shape = UI_RADIUS_LG,
                        color = if (mode == idx) BrandTokens.BrandRed else Color(0xFFF0EEEA),
                        modifier = Modifier.clickable {
                            mode = idx
                            instruction = if (idx == AiFillCore.MODE_INSTRUCT)
                                AiFillCore.QUICK_PROMPTS.first() else AiFillCore.EXTRACT_PROMPTS.first()
                            // 拆解模式整份提取以原文为准 → 自动开覆盖；指令补全只补空白 → 关覆盖
                            overwrite = (idx == AiFillCore.MODE_EXTRACT)
                            error = null
                        }) {
                        Text(label, fontSize = 11.sp,
                            color = if (mode == idx) Color.White else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = UI_SPACE_MD, vertical = 7.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                if (cached != null) {
                    Text("清空缓存", fontSize = 11.sp, color = Color(0xFF999999),
                        modifier = Modifier.clickable {
                            AiFillCacheStore.delete(context, adapter.scopeKey)
                            document = ""; rawResult = ""
                            instruction = if (mode == AiFillCore.MODE_INSTRUCT)
                                AiFillCore.QUICK_PROMPTS.first() else AiFillCore.EXTRACT_PROMPTS.first()
                            selected = emptySet(); editedValues = emptyMap(); editedCaseName = ""
                            autoFilledFor = null; fillNotice = ""; error = null
                            Toast.makeText(context, "缓存已清空", Toast.LENGTH_SHORT).show()
                        }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
            }

            if (mode == AiFillCore.MODE_EXTRACT) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("文书原文", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = BrandTokens.BrandBronze, modifier = Modifier.weight(1f))
                    Text("粘贴", fontSize = 11.sp, color = BrandTokens.BrandRed,
                        modifier = Modifier.clickable { pasteFromClipboard() }
                            .background(BrandTokens.BrandRed.copy(alpha = 0.10f), UI_RADIUS_MD)
                            .padding(horizontal = UI_SPACE_CARD, vertical = 4.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空", fontSize = 11.sp, color = Color(0xFF888888),
                        modifier = Modifier.clickable { document = "" }
                            .background(Color(0xFFF0EEEA), UI_RADIUS_MD)
                            .padding(horizontal = UI_SPACE_CARD, vertical = 4.dp))
                }
                OutlinedTextField(
                    value = document,
                    onValueChange = { document = it.take(AiFillCore.MAX_DOCUMENT_CHARS) },
                    modifier = Modifier.fillMaxWidth().height(120.dp).padding(top = 4.dp),
                    placeholder = {
                        Text("粘贴起诉状、答辩状、代理词、证据清单等法律文书全文…\n\n例如：\n民事起诉状\n原告：张三，男，1980年1月1日生…\n被告：李四…\n诉讼请求：1. 判令被告偿还借款 100000 元…",
                            fontSize = 12.sp, color = Color(0xFFAAAAAA), lineHeight = 18.sp)
                    },
                    enabled = !streaming,
                    shape = UI_RADIUS_MD,
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 18.sp)
                )
                Text("${document.length} / ${AiFillCore.MAX_DOCUMENT_CHARS} 字",
                    fontSize = 10.sp, color = Color(0xFFAAAAAA),
                    modifier = Modifier.align(Alignment.End).padding(top = 2.dp))
            }

            if (mode == AiFillCore.MODE_EXTERNAL) {
                // 外部模型模式：主推「仅复制提示词」——用户在豆包先贴原文，只复制提示词过去
                Text("推荐：豆包先贴原文 → 仅复制提示词 → 粘回 JSON · 不耗 App Token",
                    fontSize = 11.sp, color = BrandTokens.BrandInk, modifier = Modifier.padding(top = 6.dp))

                // 案件原文：折叠，点「含案件」或手动展开才显示
                if (showDocInput) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("案件原文", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            color = BrandTokens.BrandBronze, modifier = Modifier.weight(1f))
                        Text("粘贴", fontSize = 11.sp, color = BrandTokens.BrandRed,
                            modifier = Modifier.clickable { pasteFromClipboard() }
                                .background(BrandTokens.BrandRed.copy(alpha = 0.10f), UI_RADIUS_MD)
                                .padding(horizontal = UI_SPACE_CARD, vertical = 4.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("清空", fontSize = 11.sp, color = Color(0xFF888888),
                            modifier = Modifier.clickable { document = "" }
                                .background(Color(0xFFF0EEEA), UI_RADIUS_MD)
                                .padding(horizontal = UI_SPACE_CARD, vertical = 4.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("收起", fontSize = 11.sp, color = Color(0xFF888888),
                            modifier = Modifier.clickable { showDocInput = false }.padding(horizontal = 4.dp))
                    }
                    OutlinedTextField(
                        value = document,
                        onValueChange = { document = it.take(AiFillCore.MAX_DOCUMENT_CHARS) },
                        modifier = Modifier.fillMaxWidth().height(90.dp).padding(top = 4.dp),
                        placeholder = { Text("粘贴起诉状、答辩状等法律文书全文…", fontSize = 11.sp, color = Color(0xFFAAAAAA)) },
                        shape = UI_RADIUS_MD,
                        textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp)
                    )
                }

                // 主推：仅复制提示词（用户在豆包里先贴好原文，这里只复制指令+字段清单）
                Button(
                    onClick = { copyExternalPrompt(withDocument = false) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (copiedKind == "plain") "✓ 已复制提示词（粘到豆包即可）"
                        else "仅复制提示词（推荐，原文自己贴）")
                }
                OutlinedButton(
                    onClick = { copyExternalPrompt(withDocument = true) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandTokens.BrandRed),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BrandTokens.BrandRed)
                ) {
                    Text(if (copiedKind == "full") "✓ 已复制完整提示词" else "复制完整提示词（含案件原文）")
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("② 粘贴模型返回的 JSON", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = BrandTokens.BrandBronze, modifier = Modifier.weight(1f))
                    Text("粘贴", fontSize = 11.sp, color = BrandTokens.BrandRed,
                        modifier = Modifier.clickable {
                            try {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                externalJson = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                            } catch (_: Exception) {
                                Toast.makeText(context, "读取剪贴板失败", Toast.LENGTH_SHORT).show()
                            }
                        }.background(BrandTokens.BrandRed.copy(alpha = 0.10f), UI_RADIUS_MD)
                            .padding(horizontal = UI_SPACE_CARD, vertical = 4.dp))
                }
                OutlinedTextField(
                    value = externalJson,
                    onValueChange = { externalJson = it },
                    modifier = Modifier.fillMaxWidth().height(100.dp).padding(top = 4.dp),
                    placeholder = { Text("粘贴 {\"values\":{\"row_xxx\":\"内容\"}…}", fontSize = 11.sp,
                        color = Color(0xFFAAAAAA)) },
                    shape = UI_RADIUS_MD,
                    textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp)
                )
                Button(
                    onClick = { applyExternalJson() },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("解析并填入表格")
                }
            } else {
            // 快捷指令
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                prompts.forEach { p ->
                    Surface(shape = UI_RADIUS_LG,
                        color = if (instruction == p) BrandTokens.BrandRed.copy(alpha = 0.12f) else Color(0xFFF4F4F5),
                        modifier = Modifier.clickable { instruction = p }) {
                        Text(p, fontSize = 11.sp,
                            color = if (instruction == p) BrandTokens.BrandRed else BrandTokens.BrandInk,
                            modifier = Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 6.dp))
                    }
                }
            }

            // 指令输入 + 发送
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = instruction, onValueChange = { instruction = it },
                    modifier = Modifier.weight(1f).background(Color(0xFFF4F4F5), UI_RADIUS_LG),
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
                        enabled = instruction.isNotBlank() &&
                            (mode == AiFillCore.MODE_INSTRUCT || document.isNotBlank()),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = BrandTokens.BrandRed, disabledContainerColor = Color(0xFFE8E4DE)
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                    }
                }
            }
            } // end if (mode != EXTERNAL) / else
            } // end if (!expandPreview)

            // 结果区：逐条勾选 + 独立滚动
            // 外部模式：解析即填入并关闭，结果区预览无意义，不显示
            if (mode != AiFillCore.MODE_EXTERNAL && (rawResult.isNotBlank() || streaming)) {
                Surface(shape = UI_RADIUS_MD, color = Color(0xFFFBF9F6),
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .heightIn(min = if (expandPreview) 0.dp else 300.dp)
                        .padding(top = 8.dp)) {
                    Column(Modifier.padding(UI_SPACE_CARD)) {
                        Text("AI 返回${if (streaming) " · 生成中…" else " · 已缓存"}", fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze)
                        if (fillNotice.isNotBlank() && !streaming) {
                            Surface(shape = UI_RADIUS_MD, color = BrandTokens.BrandRed.copy(alpha = 0.08f),
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
                                Text("✓ $fillNotice", fontSize = 10.sp, color = BrandTokens.BrandRed,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                        val lostValues = cached?.appliedValues?.filter { (k, v) ->
                            v.isNotBlank() && adapter.isFieldBlank(k)
                        }.orEmpty()
                        if (lostValues.isNotEmpty() && !streaming) {
                            TextButton(
                                onClick = {
                                    adapter.restore(lostValues, lostValues.keys.toSet())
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
                            // 流式生成中：把已完整收到的字段实时列出，避免盯着 JSON 原文干等
                            val partialKeys = parsed?.values?.keys?.toList().orEmpty()
                            if (partialKeys.isEmpty()) {
                                Text("正在连接并拆解要素…", fontSize = 11.sp, color = Color(0xFF9A9A9A),
                                    modifier = Modifier.padding(top = 4.dp))
                            } else {
                                Text("已收到 ${partialKeys.size} 项 · 生成中…", fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium, color = BrandTokens.BrandBronze,
                                    modifier = Modifier.padding(top = 4.dp))
                                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                                    partialKeys.forEach { key ->
                                        val label = fields.firstOrNull { it.key == key }?.label ?: key
                                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                            Text("$label：", fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                                color = BrandTokens.BrandInk)
                                            Spacer(Modifier.width(4.dp))
                                            Text(parsed?.values?.get(key).orEmpty().replace("\n", " "),
                                                fontSize = 11.sp, color = Color(0xFF777777), maxLines = 2)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text("当前勾选 ${outcome?.appliedKeys?.size ?: 0} 项 · 跳过 ${outcome?.skippedKeys?.size ?: 0} 项已填（字段可直接改，改后点下方重填生效）",
                                fontSize = 11.sp, color = BrandTokens.BrandInk, modifier = Modifier.padding(top = 4.dp))
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                                val displayKeys = (parsed?.values?.keys.orEmpty() + parsed?.repeatedRows?.keys.orEmpty()).distinct()
                                // 案名虚拟字段：AI 给了案名或用户改过时显示，置于最前
                                val showCaseName = parsed?.caseName?.isNotBlank() == true || editedCaseName.isNotBlank()
                                if (showCaseName) {
                                    val caseEdited = editedCaseName.isNotBlank() && editedCaseName != parsed?.caseName
                                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("案名 / 当事人（草稿名）", fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium, color = BrandTokens.BrandInk)
                                            Spacer(Modifier.width(6.dp))
                                            if (caseEdited) {
                                                Text("已改", fontSize = 9.sp, color = BrandTokens.BrandRed)
                                                Spacer(Modifier.width(4.dp))
                                                Text("还原", fontSize = 9.sp, color = BrandTokens.BrandBronze,
                                                    modifier = Modifier.clickable {
                                                        editedCaseName = ""
                                                        persistCache()
                                                    })
                                            }
                                        }
                                        OutlinedTextField(
                                            value = editedCaseName.ifBlank { parsed?.caseName.orEmpty() },
                                            onValueChange = { editedCaseName = it; persistCache() },
                                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                            textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp),
                                            singleLine = true,
                                            colors = TextFieldDefaults.colors(
                                                focusedContainerColor = Color.Transparent,
                                                unfocusedContainerColor = Color.Transparent,
                                                focusedIndicatorColor = BrandTokens.BrandRed.copy(alpha = 0.5f),
                                                unfocusedIndicatorColor = Color(0xFFDDDDDD)
                                            )
                                        )
                                    }
                                }
                                displayKeys.forEach { key ->
                                    val label = fields.firstOrNull { it.key == key }?.label ?: key
                                    val repeated = parsed?.repeatedRows?.get(key)
                                    val aiValue = parsed?.values?.get(key).orEmpty()
                                    val edited = editedValues[key]
                                    val isEdited = edited != null && edited != aiValue
                                    val willApply = key in selected
                                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.Top) {
                                        Checkbox(checked = willApply, onCheckedChange = { chk ->
                                            selected = if (chk) selected + key else selected - key
                                            persistCache()
                                        }, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(if (repeated != null) "$label（多人分行·只读）" else label,
                                                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                                    color = if (willApply) BrandTokens.BrandInk else Color(0xFFAAAAAA),
                                                    modifier = Modifier.clickable {
                                                        selected = if (key in selected) selected - key else selected + key
                                                        persistCache()
                                                    })
                                                Spacer(Modifier.width(6.dp))
                                                if (isEdited) {
                                                    Text("已改", fontSize = 9.sp, color = BrandTokens.BrandRed)
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("还原", fontSize = 9.sp, color = BrandTokens.BrandBronze,
                                                        modifier = Modifier.clickable {
                                                            editedValues = editedValues - key
                                                            persistCache()
                                                        })
                                                }
                                            }
                                            if (repeated != null) {
                                                // 多人分行 V1 保持只读摘要，避免手改破坏一人一行的自动复制
                                                Text(
                                                    text = "${repeated.size} 个同类主体：" +
                                                        repeated.joinToString(" / ") { it.replace("\n", " ").take(20) },
                                                    fontSize = 11.sp, color = Color(0xFF777777),
                                                    maxLines = if (expandPreview) 8 else 3, lineHeight = 16.sp
                                                )
                                            } else {
                                                OutlinedTextField(
                                                    value = edited ?: aiValue,
                                                    onValueChange = { nv ->
                                                        editedValues = editedValues + (key to nv)
                                                        persistCache()
                                                    },
                                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                                    textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp),
                                                    maxLines = if (expandPreview) 8 else 3,
                                                    colors = TextFieldDefaults.colors(
                                                        focusedContainerColor = Color.Transparent,
                                                        unfocusedContainerColor = Color.Transparent,
                                                        focusedIndicatorColor = BrandTokens.BrandRed.copy(alpha = 0.5f),
                                                        unfocusedIndicatorColor = Color(0xFFDDDDDD)
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                                val missing = parsed?.missingChecklist.orEmpty().filter { it.isNotBlank() }
                                if (missing.isNotEmpty()) {
                                    Text("建议补填：", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        color = BrandTokens.BrandRed, modifier = Modifier.padding(top = 8.dp))
                                    missing.forEach { m ->
                                        Text("· $m", fontSize = 10.sp, color = Color(0xFF9A6A5A),
                                            modifier = Modifier.padding(top = 2.dp))
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showRaw = !showRaw }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Text(if (showRaw) "看填入预览" else "看 AI 原文", fontSize = 11.sp)
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { expandPreview = !expandPreview },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                Icon(
                                    if (expandPreview) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = null, modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (expandPreview) "收起" else "放大预览", fontSize = 11.sp)
                            }
                        }
                    }
                }

                // 外部模型模式：「解析并填入表格」已一步填入并关闭，不再显示结果区这个重复入口
                if (!streaming && selectedResult != null && mode != AiFillCore.MODE_EXTERNAL) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Checkbox(checked = overwrite, onCheckedChange = { overwrite = it; persistCache() },
                            modifier = Modifier.size(22.dp))
                        Text("覆盖已填", fontSize = 11.sp, color = Color(0xFF666666))
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                val applied = adapter.apply(selectedResult, selected, overwrite)
                                persistCache(applied)
                                // 填入表格后关闭浮层，直接看到填好的表格
                                safeDismiss()
                            },
                            enabled = outcome?.appliedKeys?.isNotEmpty() == true,
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed),
                            modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 150.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("填入表格并关闭 ${outcome?.appliedKeys?.size ?: 0} 项", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
