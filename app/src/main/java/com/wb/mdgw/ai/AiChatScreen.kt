package com.wb.mdgw.ai

import com.wb.mdgw.UI_SPACE_MD

import com.wb.mdgw.UI_SPACE_CARD

import com.wb.mdgw.UI_RADIUS_SM
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_RADIUS_LG

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.AppSettings
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.calc.SegmentedButton2
import com.wb.mdgw.law.LawSearchNewScreen
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * AI 法律对话（豆包风格简约 UI）：6 个法律专家 + 多服务商 + 流式问答 + 防幻觉护栏。
 * 顶部两个 Tab：对话 / 法律查询（法律查询已合并进本模块）。
 * 移植参照源码 qwertyzhu/cn-lawyer-ai-toolbox 的 AiHubTab 核心交互。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiChatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) } // 0=对话 1=法律查询

    var provider by remember { mutableStateOf(AiSettingsStore.provider(context)) }
    var specialistId by remember { mutableStateOf(AiSettingsStore.specialistId(context)) }
    var slot by remember { mutableStateOf(AiSettingsStore.slot(context)) }
    var scenario by remember { mutableStateOf(AiSettingsStore.scenario(context)) }
    var turns by remember { mutableStateOf(AiSettingsStore.history(context)) }
    var input by remember { mutableStateOf("") }
    var pendingImages by remember { mutableStateOf<List<AiImageAttachment>>(emptyList()) }
    var pendingDocs by remember { mutableStateOf<List<AiDocAttachment>>(emptyList()) }
    var streaming by remember { mutableStateOf(false) }
    var streamContent by remember { mutableStateOf("") }
    var streamReasoning by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showConfig by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(!AiSettingsStore.disclaimerSeen(context)) }
    var expandedReasoning by remember { mutableStateOf<Int?>(null) }
    var showSpecialistPicker by remember { mutableStateOf(false) }
    var showScenarioPicker by remember { mutableStateOf(false) }
    var outputFormat by remember { mutableStateOf(AiSettingsStore.outputFormat(context)) }
    var showExport by remember { mutableStateOf(false) }
    var immersive by remember { mutableStateOf(false) } // 沉浸阅读：隐藏工具栏与输入区，输出区占满
    var expandedUser by remember { mutableStateOf<Set<Int>>(emptySet()) } // 展开的长用户消息索引
    var showAttachMenu by remember { mutableStateOf(false) } // 底部附件「+」展开菜单

    val specialist = AiPresets.specialist(specialistId)
    val client = remember { AiClient() }
    val listState = rememberLazyListState()

    // 导出文件选择器（Android SAF）
    var pendingExport by remember { mutableStateOf<Pair<String, () -> ByteArray>?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val job = pendingExport
        if (uri != null && job != null) {
            scope.launch {
                runCatching {
                    val bytes = job.second()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("无法写入文件")
                }.onSuccess {
                    Toast.makeText(context, "已导出：${job.first}", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
        pendingExport = null
    }

    // 一键把某条回复导出为 Word：跳过格式选择，直接走 DOCX 引擎 + SAF 保存
    fun exportWord(content: String) {
        if (content.isBlank()) {
            Toast.makeText(context, "回复内容为空，无法导出", Toast.LENGTH_SHORT).show()
            return
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
        val name = "AI文书-$stamp.docx"
        pendingExport = name to { AiOutputEngine.markdownToDocx(content, AppSettings.currentWordOptions(context)) }
        exportLauncher.launch(name)
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes == null) throw IllegalStateException("读取图片失败")
                    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    val att = AiImageAttachment(
                        id = UUID.randomUUID().toString(),
                        name = "截图-${pendingImages.size + 1}",
                        dataUrl = "data:$mime;base64,$base64",
                        mimeType = mime,
                        sizeKb = bytes.size / 1024
                    )
                    pendingImages = pendingImages + att
                }.onFailure { Toast.makeText(context, "图片读取失败：${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    // 文档附件选择器（txt/md/json/csv/docx）
    val docPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                when (val r = AiDocReader.read(context, uri)) {
                    is AiDocReader.Result -> if (r.ok) {
                        pendingDocs = pendingDocs + AiDocAttachment(
                            id = UUID.randomUUID().toString(),
                            name = AiDocReader.displayName(context, uri),
                            text = r.text,
                            sizeKb = r.text.length / 1024
                        )
                    } else {
                        Toast.makeText(context, r.error, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    LaunchedEffect(turns.size, streamContent.length, streamReasoning.length) {
        if (turns.isNotEmpty() || streaming) {
            runCatching { listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1) }
        }
    }

    fun persist() = AiSettingsStore.saveHistory(context, turns)

    fun send() {
        val text = input.trim()
        if ((text.isEmpty() && pendingImages.isEmpty() && pendingDocs.isEmpty()) || streaming) return
        if (provider.apiKey.isBlank()) {
            errorMsg = "请先在「设置」中填入 API Key（密钥只保存在本机）"
            showConfig = true
            return
        }

        errorMsg = null
        val imageMarks = pendingImages.joinToString("") { "[图片:${it.name}]${it.dataUrl}[/图片]" }
        val docBlock = if (pendingDocs.isEmpty()) "" else buildString {
            append("\n\n【上传的文档】\n")
            pendingDocs.forEach { d ->
                append("——《${d.name}》——\n")
                append(d.text)
                append("\n")
            }
        }
        val userContent = text + (if (imageMarks.isEmpty()) "" else "\n$imageMarks") + docBlock
        val userTurn = ChatTurn("user", userContent, timestamp = System.currentTimeMillis())
        val baseTurns = turns + userTurn
        turns = baseTurns
        input = ""
        pendingImages = emptyList()
        pendingDocs = emptyList()
        persist()

        streaming = true
        streamContent = ""
        streamReasoning = ""
        client.reset()

        scope.launch {
            val systemTurn = ChatTurn("system", buildSystemPrompt(specialist, scenario))
            try {
                val result = client.stream(provider, slot, baseTurns.map { it.copy(role = "user") }
                    .let { listOf(systemTurn) + it }) { delta ->
                    streamContent += delta.content
                    streamReasoning += delta.reasoning
                }
                val assistantTurn = ChatTurn(
                    "assistant", result.content.ifBlank { "（模型未返回内容）" },
                    reasoning = result.reasoning, usedModel = result.usedModel,
                    timestamp = System.currentTimeMillis()
                )
                turns = turns + assistantTurn
                persist()
            } catch (e: Exception) {
                errorMsg = when (e) {
                    is InterruptedException -> "已停止生成"
                    else -> "请求失败：${e.message ?: "未知错误"}"
                }
                if (streamContent.isNotBlank()) {
                    turns = turns + ChatTurn("assistant", streamContent + "\n\n【生成中断】", timestamp = System.currentTimeMillis())
                    persist()
                }
            } finally {
                streaming = false
                streamContent = ""
                streamReasoning = ""
            }
        }
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI 回复", text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        containerColor = Color(0xFFFFFFFF),
        topBar = {
            Column(Modifier.background(Color(0xFFFFFFFF))) {
                // 极简顶栏：标题 20pt；沉浸模式下只留返回 / 标题 / 退出沉浸 / 设置
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                    Text(
                        "AI 法律助手",
                        style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp),
                        modifier = Modifier.weight(1f)
                    )
                    if (tab == 0 && turns.any { !it.isUser() && !it.isSystem() }) {
                        IconButton(onClick = { immersive = !immersive }) {
                            Icon(
                                if (immersive) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = if (immersive) "退出沉浸" else "沉浸阅读"
                            )
                        }
                    }
                    if (!immersive && tab == 0 && turns.any { !it.isUser() && !it.isSystem() }) {
                        IconButton(onClick = { showExport = true }) { Icon(Icons.Default.Share, contentDescription = "导出") }
                    }
                    if (!immersive && tab == 0 && turns.isNotEmpty()) {
                        IconButton(onClick = {
                            AiSettingsStore.clearHistory(context)
                            turns = emptyList()
                            Toast.makeText(context, "已新建对话", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Default.Add, contentDescription = "新建对话") }
                    }
                    IconButton(onClick = { showConfig = true }) { Icon(Icons.Default.Settings, contentDescription = "设置") }
                }
                // 紧凑内联 Tab（替代独立 TabRow，省约 16dp）：沉浸模式隐藏
                if (!immersive) {
                    Row(Modifier.fillMaxWidth().height(34.dp)) {
                        listOf("对话", "法律查询").forEachIndexed { i, label ->
                            val selected = tab == i
                            Box(
                                Modifier.weight(1f).fillMaxHeight().clickable { tab = i },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        label, fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) BrandTokens.BrandRed else Color(0xFF888888)
                                    )
                                    Box(
                                        Modifier.size(width = 22.dp, height = 2.dp)
                                            .background(if (selected) BrandTokens.BrandRed else Color.Transparent, UI_RADIUS_MD)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { pad ->
        when (tab) {
            0 -> {
                Column(Modifier.fillMaxSize().padding(pad).background(Color(0xFFFFFFFF))) {
                    // 轻量工具栏：单行横向滚动（不再 FlowRow 换行占高）；沉浸模式隐藏
                    if (!immersive) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ToolChip(
                                text = specialist.shortTitle,
                                selected = true,
                                onClick = { showSpecialistPicker = true }
                            )
                            ToolChip(
                                text = if (scenario.isBlank()) "场景" else "场景·${scenario.take(6)}",
                                selected = false,
                                onClick = { showScenarioPicker = true }
                            )
                            SegmentedButton2(
                                left = "快速", right = "深度", leftSelected = slot == ModelSlot.FAST,
                                onSelect = { isFast ->
                                    slot = if (isFast) ModelSlot.FAST else ModelSlot.REASONING
                                    AiSettingsStore.saveSlot(context, slot)
                                }
                            )
                            ToolChip(
                                text = outputFormat.label,
                                selected = false,
                                onClick = {
                                    outputFormat = when (outputFormat) {
                                        AiOutputEngine.Format.PLAIN -> AiOutputEngine.Format.MARKDOWN
                                        AiOutputEngine.Format.MARKDOWN -> AiOutputEngine.Format.RICH
                                        AiOutputEngine.Format.RICH -> AiOutputEngine.Format.PLAIN
                                    }
                                    AiSettingsStore.saveOutputFormat(context, outputFormat)
                                }
                            )
                        }
                    }

                    if (errorMsg != null) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFFDECEA)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                            shape = UI_RADIUS_MD
                        ) {
                            Row(Modifier.padding(UI_SPACE_CARD), verticalAlignment = Alignment.CenterVertically) {
                                Text(errorMsg!!, fontSize = 12.sp, color = Color(0xFFB03A2E), modifier = Modifier.weight(1f))
                                IconButton(onClick = { errorMsg = null }) { Icon(Icons.Default.Close, contentDescription = "关闭") }
                            }
                        }
                    }

                    // 对话列表（豆包风格：AI 无气泡纯文本，用户浅灰气泡）
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().weight(1f)
                            .padding(horizontal = if (immersive) 20.dp else 14.dp),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (turns.isEmpty() && !streaming) {
                            item {
                                WelcomeBlock(
                                    specialist = specialist,
                                    onPick = { q -> input = q },
                                    onPickSpecialist = { showSpecialistPicker = true }
                                )
                            }
                        }

                        itemsIndexed(turns) { idx, turn ->
                            ChatMessage(
                                turn = turn,
                                format = outputFormat,
                                expandedReasoning = expandedReasoning == idx,
                                onToggleReasoning = { expandedReasoning = if (expandedReasoning == idx) null else idx },
                                userExpanded = idx in expandedUser,
                                onToggleUser = {
                                    expandedUser = if (idx in expandedUser) expandedUser - idx else expandedUser + idx
                                },
                                onCopy = { copyText(turn.content) },
                                onExportWord = { exportWord(turn.content) }
                            )
                        }

                        if (streaming) {
                            item {
                                StreamingMessage(
                                    content = streamContent,
                                    reasoning = streamReasoning,
                                    expanded = expandedReasoning == -1,
                                    onToggleReasoning = { expandedReasoning = if (expandedReasoning == -1) null else -1 }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(8.dp)) }
                    }

                    // 输入区（豆包风格：浅灰圆角框，无外露按钮）；沉浸模式隐藏
                    if (!immersive) Column(Modifier.fillMaxWidth().background(Color(0xFFFFFFFF))) {
                        if (pendingImages.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pendingImages.forEach { img ->
                                    InputChip(
                                        selected = true,
                                        onClick = { pendingImages = pendingImages - img },
                                        label = { Text("${img.name} ${img.sizeKb}KB", fontSize = 10.sp) },
                                        trailingIcon = {
                                            Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(14.dp))
                                        }
                                    )
                                }
                            }
                        }
                        if (pendingDocs.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pendingDocs.forEach { doc ->
                                    InputChip(
                                        selected = true,
                                        onClick = { pendingDocs = pendingDocs - doc },
                                        label = { Text("📄 ${doc.name} ${doc.sizeKb}KB", fontSize = 10.sp) },
                                        trailingIcon = {
                                            Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(14.dp))
                                        }
                                    )
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Surface(
                                shape = UI_RADIUS_LG,
                                color = Color(0xFFF4F4F5),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    // 附件合并为一个「+」：点击展开截图/文档菜单，省一个图标宽度
                                    Box {
                                        IconButton(onClick = { showAttachMenu = !showAttachMenu }, enabled = !streaming) {
                                            Icon(Icons.Default.Add, contentDescription = "添加附件",
                                                tint = BrandTokens.BrandInk)
                                        }
                                        DropdownMenu(
                                            expanded = showAttachMenu,
                                            onDismissRequest = { showAttachMenu = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("添加截图", fontSize = 13.sp) },
                                                leadingIcon = { Icon(Icons.Default.AddPhotoAlternate, contentDescription = null) },
                                                onClick = {
                                                    showAttachMenu = false
                                                    imagePicker.launch("image/*")
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("上传文档", fontSize = 13.sp) },
                                                leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null) },
                                                onClick = {
                                                    showAttachMenu = false
                                                    docPicker.launch(AiDocReader.PICK_MIME)
                                                }
                                            )
                                        }
                                    }
                                    TextField(
                                        value = input,
                                        onValueChange = { input = it },
                                        modifier = Modifier.weight(1f).padding(bottom = 4.dp),
                                        placeholder = { Text("给 AI 法律助手发消息…", fontSize = 13.sp, color = Color(0xFF9A9A9A)) },
                                        maxLines = 5,
                                        enabled = !streaming,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                        colors = TextFieldDefaults.colors(
                                            focusedContainerColor = Color.Transparent,
                                            unfocusedContainerColor = Color.Transparent,
                                            disabledContainerColor = Color.Transparent,
                                            focusedIndicatorColor = Color.Transparent,
                                            unfocusedIndicatorColor = Color.Transparent,
                                            disabledIndicatorColor = Color.Transparent,
                                            cursorColor = BrandTokens.BrandRed
                                        ),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, color = BrandTokens.BrandInk)
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            if (streaming) {
                                FilledTonalIconButton(
                                    onClick = { client.cancel(); errorMsg = "已停止生成" },
                                    shape = CircleShape,
                                    modifier = Modifier.size(44.dp)
                                ) { Icon(Icons.Default.Stop, contentDescription = "停止") }
                            } else {
                                FilledIconButton(
                                    onClick = { send() },
                                    enabled = input.isNotBlank() || pendingImages.isNotEmpty() || pendingDocs.isNotEmpty(),
                                    shape = CircleShape,
                                    modifier = Modifier.size(44.dp),
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = BrandTokens.BrandRed,
                                        disabledContainerColor = Color(0xFFE8E4DE)
                                    )
                                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送") }
                            }
                        }
                        Text(
                            "AI 生成内容仅供参考 · 法条须经承办律师核对原文",
                            fontSize = BrandTokens.TYPE_BADGE_SP.sp, color = Color(0xFFBDBDBD),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            1 -> LawSearchNewScreen(onBack = {}, embedded = true, contentPadding = pad)
        }
    }

    // 专家选择
    if (showSpecialistPicker) {
        AlertDialog(
            onDismissRequest = { showSpecialistPicker = false },
            title = { Text("选择法律专家", fontSize = BrandTokens.TYPE_TITLE_SP.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AiPresets.SPECIALISTS.forEach { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                specialistId = s.id
                                AiSettingsStore.saveSpecialistId(context, s.id)
                                slot = s.recommendedSlot
                                AiSettingsStore.saveSlot(context, s.recommendedSlot)
                                scenario = ""
                                AiSettingsStore.saveScenario(context, "")
                                showSpecialistPicker = false
                            }.padding(vertical = UI_SPACE_CARD),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${s.code} · ${s.shortTitle}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(s.desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (s.id == specialistId) Icon(Icons.Default.Check, contentDescription = null, tint = BrandTokens.BrandRed)
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSpecialistPicker = false }) { Text("关闭") } }
        )
    }

    // 场景预设
    if (showScenarioPicker) {
        AlertDialog(
            onDismissRequest = { showScenarioPicker = false },
            title = { Text("${specialist.shortTitle} · 场景预设", fontSize = BrandTokens.TYPE_TITLE_SP.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    specialist.presetOptions.forEach { opt ->
                        Text(opt.group, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            color = BrandTokens.BrandBronze, modifier = Modifier.padding(top = 8.dp))
                        Text(opt.label, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                scenario = opt.value
                                AiSettingsStore.saveScenario(context, opt.value)
                                showScenarioPicker = false
                            }.padding(vertical = 8.dp))
                        HorizontalDivider()
                    }
                    if (specialist.presetOptions.isEmpty()) Text("该专家暂无预设场景", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scenario = ""; AiSettingsStore.saveScenario(context, ""); showScenarioPicker = false
                }) { Text("恢复通用") }
            }
        )
    }

    if (showExport) {
        val lastAssistant = turns.lastOrNull { !it.isUser() && !it.isSystem() }?.content.orEmpty()
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("导出最后一条回复", fontSize = BrandTokens.TYPE_TITLE_SP.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "Markdown 源码" to "md",
                        "HTML 网页" to "html",
                        "Word 文档" to "docx"
                    ).forEach { (label, ext) ->
                        Text(
                            label, fontSize = 14.sp, color = BrandTokens.BrandInk,
                            modifier = Modifier.fillMaxWidth().clickable {
                                showExport = false
                                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
                                val name = "AI回复-$stamp.$ext"
                                pendingExport = when (ext) {
                                    "md" -> name to { lastAssistant.toByteArray(Charsets.UTF_8) }
                                    "html" -> name to { AiOutputEngine.markdownToHtmlFile(lastAssistant).toByteArray(Charsets.UTF_8) }
                                    else -> name.replace(".docx", "") + ".docx" to { AiOutputEngine.markdownToDocx(lastAssistant, AppSettings.currentWordOptions(context)) }
                                }
                                exportLauncher.launch(name)
                            }.padding(vertical = 12.dp)
                        )
                        HorizontalDivider()
                    }
                    Text("仅导出最后一条 AI 回复；需要多条请先逐条复制。", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = { TextButton(onClick = { showExport = false }) { Text("取消") } }
        )
    }

    if (showConfig) {
        ConfigSheet(
            provider = provider,
            onDismiss = { showConfig = false },
            onSave = { updated ->
                provider = updated
                AiSettingsStore.saveProvider(context, updated)
                showConfig = false
                Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
            },
            onTest = { updated ->
                val result = AiClient().runCatching { testConnection(updated) }
                result.getOrElse { "测试失败：${it.message}" }
            }
        )
    }

    if (showDisclaimer) {
        AlertDialog(
            onDismissRequest = { showDisclaimer = false; AiSettingsStore.markDisclaimerSeen(context) },
            title = { Text("使用须知", fontSize = BrandTokens.TYPE_TITLE_SP.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("1. $AI_LEGAL_DISCLAIMER", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("2. API Key 仅保存在本机 SharedPreferences，不上传、不随 APK 分发。请自行向服务商申请并充值。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("3. 法律查询已合并进本模块，顶部切换即可核对法条原文；本模块仅提供执业辅助，不替代承办律师的专业判断。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("4. 对话历史保存在本机，最多保留最近 60 轮。请勿输入未脱敏的当事人敏感信息。", fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDisclaimer = false; AiSettingsStore.markDisclaimerSeen(context) }) { Text("我已了解") }
            }
        )
    }
}

/** 构建 system prompt：专家提示词 + 场景预设 */
private fun buildSystemPrompt(specialist: AiSpecialist, scenario: String): String {
    return if (scenario.isBlank()) specialist.systemPrompt
    else "${specialist.systemPrompt}\n\n【本次任务的补充立场/场景】\n$scenario"
}

@Composable
private fun ToolChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = UI_RADIUS_LG,
        color = if (selected) BrandTokens.BrandParchment else Color(0xFFF4F4F5),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, fontSize = 12.sp, color = if (selected) BrandTokens.BrandInk else Color(0xFF666666))
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(14.dp),
                tint = if (selected) BrandTokens.BrandInk else Color(0xFF999999))
        }
    }
}

@Composable
private fun WelcomeBlock(specialist: AiSpecialist, onPick: (String) -> Unit, onPickSpecialist: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(56.dp)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Gavel, contentDescription = null, tint = BrandTokens.BrandBronze, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(UI_SPACE_MD))
        Text("AI 法律助手", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandInk)
        Spacer(Modifier.height(6.dp))
        Text("当前专家：${specialist.shortTitle}", fontSize = 13.sp, color = BrandTokens.BrandBronze,
            modifier = Modifier.clickable(onClick = onPickSpecialist))
        Spacer(Modifier.height(6.dp))
        Text(specialist.desc, fontSize = 12.sp, color = Color(0xFF8A8A8A), textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(24.dp))
        listOf(
            "帮我审查这份合同的违约风险",
            "起草一份民间借贷起诉状",
            "工伤认定需要哪些证据"
        ).forEach { q ->
            Surface(shape = UI_RADIUS_LG, color = Color(0xFFF7F7F8),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onPick(q) }) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(q, fontSize = 13.sp, color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        modifier = Modifier.size(16.dp), tint = Color(0xFFB0B0B0))
                }
            }
        }
    }
}

/** 按格式渲染 AI 回复：纯文本/Markdown 用 Text，富文本用 WebView */
@Composable
private fun AiContent(content: String, format: AiOutputEngine.Format) {
    when (format) {
        AiOutputEngine.Format.RICH -> {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        settings.apply {
                            javaScriptEnabled = false
                            loadWithOverviewMode = true
                            useWideViewPort = false
                            setSupportZoom(false)
                            defaultFontSize = 14
                        }
                        setBackgroundColor(0x00000000)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                    }
                },
                update = { web ->
                    val html = AiOutputEngine.markdownToHtmlFile(content)
                    web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
        else -> {
            val shown = if (format == AiOutputEngine.Format.MARKDOWN) content
                        else AiOutputEngine.plainText(content)
            Text(shown, fontSize = 14.sp, color = BrandTokens.BrandInk, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun ChatMessage(
    turn: ChatTurn,
    format: AiOutputEngine.Format,
    expandedReasoning: Boolean,
    onToggleReasoning: () -> Unit,
    userExpanded: Boolean,
    onToggleUser: () -> Unit,
    onCopy: () -> Unit,
    onExportWord: () -> Unit
) {
    val isUser = turn.isUser()
    if (isUser) {
        val isLong = turn.content.length > 200
        val collapsed = isLong && !userExpanded
        val shown = if (collapsed) turn.content.take(80).replace("\n", " ") + "…" else turn.content
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Surface(shape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp), color = Color(0xFFF5F3EF)) {
                Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                    Text(shown, fontSize = 14.sp, color = BrandTokens.BrandInk, lineHeight = 21.sp)
                    if (isLong) {
                        Text(
                            if (userExpanded) "收起" else "我：粘贴了一段 ${turn.content.length} 字的文书 · 展开",
                            fontSize = 11.sp, color = BrandTokens.BrandBronze,
                            modifier = Modifier.padding(top = 4.dp).clickable(onClick = onToggleUser)
                        )
                    }
                }
            }
        }
    } else {
        // 去掉 AI 头像与缩进，回复正文从最左侧开始（用户偏好：左边不要留空）
        Column(Modifier.fillMaxWidth()) {
                if (turn.reasoning.isNotBlank()) {
                    Row(modifier = Modifier.clickable(onClick = onToggleReasoning), verticalAlignment = Alignment.CenterVertically) {
                        Text("思考过程 · ${turn.reasoning.length} 字", fontSize = 11.sp,
                            fontWeight = FontWeight.Light, color = BrandTokens.BrandBronze)
                        Icon(if (expandedReasoning) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null, modifier = Modifier.size(15.dp), tint = BrandTokens.BrandBronze)
                    }
                    if (expandedReasoning) {
                        Surface(shape = UI_RADIUS_MD, color = Color(0xFFFAF9F7),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text(turn.reasoning, fontSize = 12.sp, color = Color(0xFF7A7A7A),
                                modifier = Modifier.padding(UI_SPACE_CARD), lineHeight = 18.sp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                AiContent(turn.content, format)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(20.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(13.dp),
                            tint = Color(0xFFBBBBBB))
                    }
                    Surface(
                        shape = UI_RADIUS_SM,
                        color = BrandTokens.BrandParchment,
                        modifier = Modifier.clickable(onClick = onExportWord)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Icon(Icons.Default.Description, contentDescription = null,
                                modifier = Modifier.size(12.dp), tint = BrandTokens.BrandRed)
                            Spacer(Modifier.width(4.dp))
                            Text("导出 Word", fontSize = 10.sp, color = BrandTokens.BrandRed)
                        }
                    }
                    if (turn.usedModel.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(turn.usedModel.take(24), fontSize = BrandTokens.TYPE_BADGE_SP.sp, color = Color(0xFFC4C4C4))
                    }
                }
        }
    }
}

@Composable
private fun StreamingMessage(content: String, reasoning: String, expanded: Boolean, onToggleReasoning: () -> Unit) {
    // 去掉 AI 头像与缩进，流式内容从最左侧开始
    Column(Modifier.fillMaxWidth()) {
            if (reasoning.isNotBlank()) {
                Row(modifier = Modifier.clickable(onClick = onToggleReasoning), verticalAlignment = Alignment.CenterVertically) {
                    Text("思考中 · ${reasoning.length} 字", fontSize = 11.sp,
                        fontWeight = FontWeight.Light, color = BrandTokens.BrandBronze)
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null, modifier = Modifier.size(16.dp), tint = BrandTokens.BrandBronze)
                }
                if (expanded) {
                    Surface(shape = UI_RADIUS_MD, color = Color(0xFFF7F7F8),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(reasoning, fontSize = 12.sp, color = Color(0xFF777777), modifier = Modifier.padding(UI_SPACE_CARD))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (content.isNotBlank()) {
                Text(content, fontSize = 14.sp, color = BrandTokens.BrandInk, lineHeight = 22.sp)
            } else if (reasoning.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = BrandTokens.BrandRed)
                    Spacer(Modifier.width(8.dp))
                    Text("正在连接模型…", fontSize = 12.sp, color = Color(0xFF9A9A9A))
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigSheet(
    provider: AiProviderConfig,
    onDismiss: () -> Unit,
    onSave: (AiProviderConfig) -> Unit,
    onTest: suspend (AiProviderConfig) -> String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(provider) }
    var fillSlot by remember { mutableStateOf(AiSettingsStore.fillSlot(context)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var showModels by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelLoading by remember { mutableStateOf(false) }
    // API Key：普通文本键盘（不用安全键盘），可复制粘贴；仅做视觉遮蔽
    var showKey by remember { mutableStateOf(false) }

    fun pasteKey(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
    }

    fun copyKey() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("API Key", draft.apiKey))
        Toast.makeText(context, "API Key 已复制", Toast.LENGTH_SHORT).show()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("AI 服务配置", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("API Key 仅存本机，请自行向服务商申请；可直接粘贴 Token。", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text("服务商预设", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiPresets.PROVIDERS.forEach { p ->
                    FilterChip(
                        selected = draft.presetId == p.id,
                        onClick = { draft = AiPresets.configFromPreset(p).copy(apiKey = draft.apiKey); testResult = null },
                        label = { Text(p.shortName(), fontSize = 11.sp) }
                    )
                }
            }
            val preset = AiPresets.preset(draft.presetId)
            Text(preset.guide, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = draft.baseUrl, onValueChange = { draft = draft.copy(baseUrl = it) },
                label = { Text("Base URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.apiKey,
                onValueChange = { draft = draft.copy(apiKey = it.trim()) },
                label = { Text("API Key / Token") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row {
                        IconButton(onClick = {
                            val v = pasteKey()
                            if (v.isNotBlank()) { draft = draft.copy(apiKey = v); Toast.makeText(context, "已粘贴", Toast.LENGTH_SHORT).show() }
                            else Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                        }) { Text("贴", fontSize = 12.sp, color = BrandTokens.BrandRed) }
                        IconButton(onClick = { copyKey() }) { Icon(Icons.Default.ContentCopy, contentDescription = "复制") }
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "显示或隐藏")
                        }
                    }
                }
            )
            Text("提示：若输入法弹出的安全键盘无法粘贴，请点上方粘贴按钮直接读取剪贴板。", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = draft.fastModel, onValueChange = { draft = draft.copy(fastModel = it) },
                label = { Text("快速模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.reasoningModel, onValueChange = { draft = draft.copy(reasoningModel = it) },
                label = { Text("深度思考模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.visionModel, onValueChange = { draft = draft.copy(visionModel = it) },
                label = { Text("视觉模型（可选，用于截图识图）") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )

            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("AI 填表模型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
                SegmentedButton2(
                    left = "快速", right = "深度", leftSelected = fillSlot == ModelSlot.FAST,
                    onSelect = { isFast ->
                        fillSlot = if (isFast) ModelSlot.FAST else ModelSlot.REASONING
                        AiSettingsStore.saveFillSlot(context, fillSlot)
                    }
                )
            }
            Text("填表默认快速；抽取字段无需深度推理，深度模式会明显变慢。", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        modelLoading = true
                        try {
                            models = AiClient().fetchModels(draft)
                            showModels = true
                        } catch (e: Exception) {
                            testResult = "拉取模型失败：${e.message}"
                        } finally { modelLoading = false }
                    }
                }, enabled = !modelLoading) { Text(if (modelLoading) "拉取中…" else "拉取模型列表") }

                TextButton(onClick = {
                    scope.launch {
                        testing = true; testResult = "测试中…"
                        testResult = onTest(draft)
                        testing = false
                    }
                }, enabled = !testing) { Text(if (testing) "测试中…" else "测试连通") }
            }

            if (testResult != null) {
                Text(testResult!!, fontSize = 12.sp,
                    color = if (testResult!!.contains("失败")) Color(0xFFB03A2E) else BrandTokens.BrandBronze)
            }

            if (showModels && models.isNotEmpty()) {
                Text("可用模型（点击填入快速模型）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                    models.forEach { m ->
                        Text(m, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                            .clickable { draft = draft.copy(fastModel = m) }.padding(vertical = 6.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = { onSave(draft) }, modifier = Modifier.weight(1f)) { Text("保存") }
            }
        }
    }
}

private fun ProviderPreset.shortName(): String = when (id) {
    "deepseek" -> "DeepSeek"
    "siliconflow" -> "硅基流动"
    "aliyun-bailian" -> "阿里百炼"
    "moonshot-kimi" -> "Kimi"
    "zhipu-glm" -> "智谱GLM"
    "volcengine-ark" -> "火山方舟"
    "custom-openai" -> "自定义OpenAI"
    "custom-anthropic" -> "自定义Claude"
    else -> name
}
