package com.wb.mdgw

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import android.net.Uri
import android.os.ParcelFileDescriptor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Subject
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wb.mdgw.SegmentedTabs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private enum class PdfTab { SPLIT, MERGE, PAGE_NUM, SEAL }
private enum class PdfStage { IDLE, LOADED, DONE }
/** 盖章/签名共用同一套定位预览：这里只区分图片来源。 */

/** 大文件阈值（MB），超过则弹出警告 */
private const val LARGE_FILE_MB = 30

private fun isPdf(uri: Uri, fileName: String): Boolean {
    val n = fileName.lowercase()
    if (n.endsWith(".pdf")) return true
    return uri.toString().contains("pdf", ignoreCase = true)
}

/** 把角度归一化到 [0, 360) */
private fun normDeg(deg: Float): Float {
    var d = deg % 360f
    if (d < 0f) d += 360f
    return d
}

/**
 * 把印章位图按角度（顺时针）旋转，返回新的透明正方形位图。
 * 旋转后外接正方形边长取原图对角线，确保任意角度都不裁切；调用方据此等比例放大
 * 绘制方框，使「印章直径」在预览（原地旋转）与导出（矩阵缩放）中保持一致。
 */
private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
    if (degrees % 360f == 0f) return src
    val w = src.width
    val h = src.height
    val diag = kotlin.math.hypot(w.toDouble(), h.toDouble()).toInt()
    val result = Bitmap.createBitmap(diag, diag, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(result)
    canvas.translate(diag / 2f, diag / 2f)
    canvas.rotate(degrees)
    canvas.translate(-w / 2f, -h / 2f)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    canvas.drawBitmap(src, 0f, 0f, paint)
    return result
}

/**
 * 把异常翻译为用户友好的中文提示。
 * 策略：只对明确已知的场景做专门翻译；其余一律保留原始异常信息（类名+消息），
 * 避免把非加密错误误报成"加密格式"。
 */
private fun friendlyError(t: Throwable): String {
    if (t is OutOfMemoryError || t.message?.contains("OutOfMemory", ignoreCase = true) == true) {
        return "文件过大，内存不足。\n\n建议：先用电脑压缩 PDF（如打印成缩小版）再导入；或拆分成小文件分别处理。"
    }
    val excName = t.javaClass.simpleName
    val msg = t.message ?: ""
    if (excName == "InvalidPasswordException" ||
        msg.contains("password", ignoreCase = true) && (
            excName.contains("Crypt", ignoreCase = true) ||
            excName.contains("Encryption", ignoreCase = true)
        )
    ) {
        return "该 PDF 设有打开密码或权限加密。\n\n请在电脑上用 PDF 阅读器打开后「另存为」导出无密码版本，再导入本应用。"
    }
    val detail = msg.ifBlank { "(无详细信息)" }.take(200)
    return "处理失败（$excName）：\n$detail"
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun PdfScreen(initialUri: Uri? = null, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var stage by remember { mutableStateOf(PdfStage.IDLE) }
    var fileName by remember { mutableStateOf("") }
    var pdfBytes by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var savedPath by remember { mutableStateOf("") }
    var outName by remember { mutableStateOf("") }
    var savedFile by remember { mutableStateOf<FileUtils.SavedFile?>(null) }

    // 处理进度（真实逐页进度）
    var processedPages by remember { mutableStateOf(0) }
    var totalPages by remember { mutableStateOf(0) }
    var progress by remember { mutableStateOf(0f) }

    var showErrorDialog by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var showLargeFileWarning by remember { mutableStateOf(false) }

    // 最近打开
    var pdfRecent by remember {
        mutableStateOf(RecentFilesStore.list(context, RecentFile.KIND_PDF))
    }

    // 功能页签：加页码 / 盖章
    var tab by remember { mutableStateOf(PdfTab.SPLIT) }

    var position by remember { mutableStateOf(PdfPageNum.Position.BOTTOM_RIGHT) }
    var startPage by remember { mutableStateOf("1") }
    var fontSize by remember { mutableStateOf("4") }
    var marginMm by remember { mutableStateOf("10") }
    var prefix by remember { mutableStateOf("") }
    var colorPreset by remember { mutableStateOf(PdfPageNum.ColorPreset.BLACK) }

    // 拆分：页号规则 + 各片段自定义名称 + 拆分产物
    // 命名偏好持久化：前缀默认「证据」、序号默认中文，切换 PDF 文件不清空
    var splitRule by remember { mutableStateOf("") }
    val splitNames = remember { mutableStateListOf<String>() }
    var splitPrefix by remember { mutableStateOf(SettingsStore.pdfSplitPrefix(context)) }
    var splitChineseNumber by remember { mutableStateOf(SettingsStore.pdfSplitChineseNumber(context)) }
    var splitSuffix by remember { mutableStateOf(SettingsStore.pdfSplitSuffix(context)) }
    LaunchedEffect(splitPrefix) { withContext(Dispatchers.IO) { SettingsStore.savePdfSplitPrefix(context, splitPrefix) } }
    LaunchedEffect(splitChineseNumber) { withContext(Dispatchers.IO) { SettingsStore.savePdfSplitChineseNumber(context, splitChineseNumber) } }
    LaunchedEffect(splitSuffix) { withContext(Dispatchers.IO) { SettingsStore.savePdfSplitSuffix(context, splitSuffix) } }
    var splitResults by remember { mutableStateOf<List<Pair<String, FileUtils.SavedFile>>>(emptyList()) }
    var splitTotalPages by remember { mutableStateOf(0) }

    // 拆分后对每份输出加页码
    var splitAddPageNum by remember { mutableStateOf(false) }
    var splitNumStartAt by remember { mutableStateOf(1) } // 编号方式：每份从1开始 / 全局连续

    // 页号规则解析结果：同时供拆分区与吸底操作栏使用，保证单一数据源
    val splitParsed = remember(splitRule) { PdfEvidenceExtract.parse(splitRule) }
    val splitRangeError = if (splitRule.isBlank()) null else splitParsed.error
    val splitBoundsError = remember(splitParsed.segments, splitTotalPages) {
        if (splitTotalPages > 0 && splitParsed.segments.isNotEmpty())
            PdfEvidenceExtract.validate(splitParsed.segments, splitTotalPages) else null
    }

    // 合并：待合并文件列表
    var mergeItems by remember { mutableStateOf<List<FileUtils.SavedFile>>(emptyList()) }
    var mergeAddPageNum by remember { mutableStateOf(false) }
    var mergeOutName by remember { mutableStateOf("") }

    fun loadUri(uri: Uri) {
        scope.launch {
            busy = true
            FileUtils.persistRead(context, uri)
            runCatching {
                withContext(Dispatchers.IO) {
                    val name = FileUtils.displayName(context, uri)
                    if (!isPdf(uri, name)) throw IllegalStateException("请选择 PDF 文件")
                    name to FileUtils.readBytes(context, uri)
                }
            }.onSuccess { (name, bytes) ->
                fileName = name
                pdfBytes = bytes
                stage = PdfStage.LOADED
                savedPath = ""
                splitResults = emptyList()
                splitTotalPages = 0
                splitRule = ""
                splitNames.clear()
                RecentFilesStore.touch(context, RecentFile.KIND_PDF, uri, name, "PDF")
                pdfRecent = RecentFilesStore.list(context, RecentFile.KIND_PDF)
            }.onFailure { e ->
                if (e is SecurityException || e is java.io.FileNotFoundException) {
                    RecentFilesStore.remove(context, RecentFile.KIND_PDF, uri.toString())
                    pdfRecent = RecentFilesStore.list(context, RecentFile.KIND_PDF)
                    errorMessage = "文件已移动、删除或授权失效，请重新选择"
                } else {
                    errorMessage = friendlyError(e)
                }
                showErrorDialog = true
            }
            busy = false
        }
    }

    LaunchedEffect(initialUri) {
        initialUri?.let { loadUri(it) }
    }

    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { loadUri(it) }
    }

    /** 合并：多选 PDF 文件 */
    val mergePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        val name = FileUtils.displayName(context, uri).ifBlank { "PDF_${uri.hashCode()}.pdf" }
                        val bytes = FileUtils.readBytes(context, uri)
                        if (bytes.isEmpty()) null else FileUtils.SavedFile(uri, name)
                    }
                }
            }.onSuccess { items ->
                mergeItems = items
                mergeOutName = "合并_${System.currentTimeMillis() / 1000}.pdf"
                snackbar.showSnackbar("✓ 已选取 ${items.size} 份 PDF")
            }.onFailure {
                errorMessage = friendlyError(it)
                showErrorDialog = true
            }
            busy = false
        }
    }

    /** 加页码：实际执行处理 */
    fun executeProcess() {
        val data = pdfBytes ?: return
        scope.launch {
            busy = true
            processedPages = 0
            totalPages = 0
            progress = 0f
            runCatching {
                withContext(Dispatchers.IO) {
                    val opts = PdfPageNum.Options(
                        position = position,
                        startPage = startPage.toIntOrNull()?.coerceAtLeast(0) ?: 1,
                        fontSize = fontSize.toIntOrNull()?.coerceIn(4, 72) ?: 4,
                        marginMm = marginMm.toDoubleOrNull()?.coerceIn(0.0, 50.0) ?: 10.0,
                        colorR = colorPreset.r,
                        colorG = colorPreset.g,
                        colorB = colorPreset.b,
                        prefix = prefix
                    )
                    val bytes = PdfPageNum.addPageNumbersRobust(data, opts) { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            processedPages = done
                            totalPages = total
                            progress = if (total > 0) done.toFloat() / total else 0f
                        }
                    }
                    val name = (FileUtils.baseName(fileName).ifBlank { "文档" }) + "_页码.pdf"
                    val sf = FileUtils.saveToDownloads(context, name, bytes, FileUtils.PDF_MIME)
                    Pair(sf, name)
                }
            }.onSuccess { (sf, name) ->
                savedFile = sf
                outName = name
                savedPath = sf.displayPath
                stage = PdfStage.DONE
                scope.launch { snackbar.showSnackbar("✓ 页码已添加完成") }
            }.onFailure {
                errorMessage = friendlyError(it)
                showErrorDialog = true
            }
            busy = false
        }
    }

    fun doProcess() {
        val data = pdfBytes ?: return
        val mb = data.size / (1024 * 1024)
        if (mb > LARGE_FILE_MB) showLargeFileWarning = true else executeProcess()
    }

    /** 提取证据：按片段拆分并逐份保存为「[前缀][序号]-名称[-后缀].pdf」。 */
    fun executeSplit(
        segments: List<PdfEvidenceExtract.Segment>,
        names: List<String>,
        prefix: String,
        cnNum: Boolean,
        suffix: String
    ) {
        val data = pdfBytes ?: return
        scope.launch {
            busy = true
            processedPages = 0
            totalPages = segments.size
            progress = 0f
            splitResults = emptyList()
            runCatching {
                withContext(Dispatchers.IO) {
                    val outputs = PdfEvidenceExtract.extract(data, segments) { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            processedPages = done
                            totalPages = total
                            progress = if (total > 0) done.toFloat() / total else 0f
                        }
                    }
                    // 可选：对每份拆分输出加页码
                    val finalOutputs = if (splitAddPageNum) {
                        var globalOffset = 1
                        outputs.mapIndexed { i, bytes ->
                            val segmentPageCount = segments.getOrNull(i)?.let {
                                (it.end - it.start + 1).coerceAtLeast(1)
                            } ?: 1
                            // splitNumStartAt==0 → 每份从第1页重新编号；==1 → 按原 PDF 顺序全局连续
                            val startPage = if (splitNumStartAt == 0) 1 else globalOffset
                            val opts = PdfPageNum.Options(
                                position = position,
                                startPage = startPage,
                                fontSize = fontSize.toIntOrNull()?.coerceIn(4, 72) ?: 4,
                                marginMm = marginMm.toDoubleOrNull()?.coerceIn(0.0, 50.0) ?: 10.0,
                                colorR = colorPreset.r,
                                colorG = colorPreset.g,
                                colorB = colorPreset.b,
                                prefix = prefix
                            )
                            val numbered = PdfPageNum.addPageNumbersRobust(bytes, opts) { _, _ -> }
                            globalOffset += segmentPageCount
                            numbered
                        }
                    } else {
                        outputs
                    }
                    val saved = ArrayList<Pair<String, FileUtils.SavedFile>>(finalOutputs.size)
                    finalOutputs.forEachIndexed { i, bytes ->
                        val name = PdfEvidenceExtract.outputName(
                            i, names.getOrElse(i) { "" }, suffix, prefix, cnNum
                        )
                        saved += name to FileUtils.saveToDownloads(context, name, bytes, FileUtils.PDF_MIME)
                    }
                    saved
                }
            }.onSuccess { saved ->
                splitResults = saved
                scope.launch { snackbar.showSnackbar("✓ 已拆分 ${saved.size} 份") }
            }.onFailure {
                errorMessage = friendlyError(it)
                showErrorDialog = true
            }
            busy = false
        }
    }

    fun shareResult(open: Boolean) {
        val sf = savedFile ?: return
        runCatching {
            context.startActivity(
                if (open) FileUtils.openIntent(sf.uri, FileUtils.PDF_MIME)
                else FileUtils.shareIntent(sf.uri, outName, FileUtils.PDF_MIME)
            )
        }.onFailure {
            scope.launch { snackbar.showSnackbar(friendlyError(it)) }
        }
    }

    /** 合并多个 PDF，可选加页码 */
    fun executeMerge() {
        val sources = mergeItems
        if (sources.isEmpty()) return
        scope.launch {
            busy = true
            processedPages = 0
            totalPages = sources.size
            progress = 0f
            runCatching {
                withContext(Dispatchers.IO) {
                    val srcItems = sources.map { src ->
                        PdfMerge.SourceItem(src.displayPath, FileUtils.readBytes(context, src.uri))
                    }
                    var merged = PdfMerge.merge(srcItems) { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            processedPages = done
                            totalPages = total
                            progress = if (total > 0) done.toFloat() / total else 0f
                        }
                    }
                    if (mergeAddPageNum) {
                        val opts = PdfPageNum.Options(
                            position = position,
                            startPage = 1,
                            fontSize = fontSize.toIntOrNull()?.coerceIn(4, 72) ?: 4,
                            marginMm = marginMm.toDoubleOrNull()?.coerceIn(0.0, 50.0) ?: 10.0,
                            colorR = colorPreset.r,
                            colorG = colorPreset.g,
                            colorB = colorPreset.b,
                            prefix = prefix
                        )
                        merged = PdfPageNum.addPageNumbersRobust(merged, opts) { _, _ -> }
                    }
                    merged
                }
            }.onSuccess { bytes ->
                val outFileName = mergeOutName.ifBlank { "合并_${System.currentTimeMillis() / 1000}.pdf" }
                savedFile = FileUtils.saveToDownloads(context, outFileName, bytes, FileUtils.PDF_MIME)
                savedFile?.let {
                    outName = outFileName
                    savedPath = it.displayPath
                }
                stage = PdfStage.DONE
                scope.launch { snackbar.showSnackbar("✓ 已合并 ${sources.size} 份 PDF") }
            }.onFailure {
                errorMessage = friendlyError(it)
                showErrorDialog = true
            }
            busy = false
        }
    }

    // ====== 全屏加载遮罩 ======
    if (busy) {
        Dialog(
            onDismissRequest = { /* 处理中不可关闭 */ },
            DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(240.dp)
                    .background(MaterialTheme.colorScheme.surface, UI_RADIUS_LG)
                    .padding(24.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(44.dp),
                        strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        when (tab) {
                            PdfTab.SEAL -> "正在处理签章…"
                            PdfTab.SPLIT -> "正在拆分…"
                            PdfTab.PAGE_NUM -> "正在添加页码…"
                            PdfTab.MERGE -> "正在合并…"
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(UI_SPACE_MD))
                    if ((tab == PdfTab.SPLIT || tab == PdfTab.MERGE) && totalPages > 0) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(UI_RADIUS_SM),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "已处理 $processedPages / $totalPages 份（${(progress * 100).toInt()}%）",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (tab == PdfTab.PAGE_NUM && totalPages > 0) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(UI_RADIUS_SM),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "已处理 $processedPages / $totalPages 页（${(progress * 100).toInt()}%）",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "正在准备…",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    // ====== 错误弹窗 ======
    if (showErrorDialog) {
        AlertDialog(
            onDismissRequest = { showErrorDialog = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = BrandTokens.StatusWarning) },
            title = { Text("处理失败") },
            text = { Text(errorMessage) },
            confirmButton = {
                TextButton(onClick = { showErrorDialog = false }) { Text("知道了") }
            }
        )
    }

    // ====== 大文件警告弹窗 ======
    if (showLargeFileWarning) {
        AlertDialog(
            onDismissRequest = { showLargeFileWarning = false },
            icon = { Icon(Icons.Default.Info, contentDescription = null, tint = BrandTokens.StatusInfo) },
            title = { Text("文件较大") },
            text = {
                val mb = (pdfBytes?.size ?: 0) / (1024 * 1024)
                Text("该文件约 ${mb} MB，处理可能需要较长时间（取决于页数和设备性能）。\n\n是否继续？")
            },
            confirmButton = {
                Button(onClick = {
                    showLargeFileWarning = false
                    executeProcess()
                }) { Text("继续处理") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showLargeFileWarning = false }) { Text("取消") }
            }
        )
    }

    // 签名/盖章页：一屏固定布局，预览区用 weight 占据剩余高度并 contain 完整显示，无需上下滑动
    val sealOneScreen = tab == PdfTab.SEAL && pdfBytes != null
    // 签章页载入 PDF 后，顶部页签/文件卡片/页码条默认折叠成细条，把高度让给预览
    var sealTopCollapsed by remember { mutableStateOf(true) }
    LaunchedEffect(pdfBytes) { if (pdfBytes != null) sealTopCollapsed = true }
    // 预览区正在拖动/缩放时临时禁用父滚动，防止滚动容器吞掉手势（非签章页仍用）
    var previewInteracting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (sealOneScreen) Modifier else Modifier.verticalScroll(
                    rememberScrollState(), enabled = !previewInteracting))
                .padding(horizontal = if (sealOneScreen) 0.dp else 12.dp,
                    vertical = if (sealOneScreen) 3.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (sealOneScreen) 3.dp else UI_SPACE_CARD)
        ) {
        // ---------- 功能页签（签章一屏折叠时隐藏）----------
        if (!(sealOneScreen && sealTopCollapsed)) {
            SegmentedTabs(
                items = listOf(
                    "拆分" to Icons.Default.ContentCut,
                    "合并" to Icons.Default.MergeType,
                    "加页码" to Icons.Default.Subject,
                    "签章" to Icons.Default.GppGood
                ),
                selectedIndex = tab.ordinal,
                onSelect = { tab = PdfTab.values()[it] },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // ---------- 步骤 1 选择文件 ----------
        if (tab == PdfTab.MERGE) {
            // 合并：独立多选
            ElevatedCard(shape = UI_RADIUS_LG) {
                Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                    StepTitle(1, "选择多个 PDF 文件")
                    Text(
                        "按选取顺序依次合并为一份；可先在文件管理器中长按多选。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { mergePicker.launch(arrayOf("application/pdf")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = UI_RADIUS_MD
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (mergeItems.isEmpty()) "选取多个 PDF 文件" else "重新选取")
                    }
                    if (mergeItems.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = UI_RADIUS_MD,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("已选取 ${mergeItems.size} 份：", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                mergeItems.forEachIndexed { i, sf ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${i + 1}.", fontSize = 12.sp, modifier = Modifier.width(22.dp))
                                        Text(sf.displayPath, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (sealOneScreen && sealTopCollapsed) {
            // 签章一屏 + 顶部折叠：文件名与"展开"入口压成一行极细条，最大化预览高度
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(fileName, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { sealTopCollapsed = false },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("展开工具", fontSize = 12.sp)
                }
            }
        } else if (sealOneScreen) {
            // 签名/盖章一屏模式（顶部已展开）：文件选择压成单行 + 收起按钮
            ElevatedCard(shape = UI_RADIUS_MD) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null,
                        modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(fileName.ifBlank { "选择 PDF 文件" },
                            fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val kb = (pdfBytes?.size ?: 0) / 1024
                        Text(if (kb > 1024) "${kb / 1024} MB" else "$kb KB",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                        enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("更换", fontSize = 12.sp)
                    }
                    IconButton(onClick = { sealTopCollapsed = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "收起工具")
                    }
                }
            }
        } else {
        ElevatedCard(shape = UI_RADIUS_LG) {
            Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                StepTitle(1, "选择 PDF 文件")
                Button(
                    onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (stage == PdfStage.IDLE) "选取 PDF 文件" else "重新选择文件")
                }
                if (fileName.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = UI_RADIUS_MD,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(UI_SPACE_CARD))
                            Column(Modifier.weight(1f)) {
                                Text(fileName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val kb = (pdfBytes?.size ?: 0) / 1024
                                val sizeStr = if (kb > 1024) "${kb / 1024} MB" else "$kb KB"
                                Text(sizeStr, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        }

        // ---------- 最近打开（仅未载入时） ----------
        if (stage == PdfStage.IDLE && pdfRecent.isNotEmpty()) {
            RecentFilesSection(
                items = pdfRecent,
                onOpen = { rf -> runCatching { loadUri(Uri.parse(rf.uri)) } },
                onRemove = { rf ->
                    RecentFilesStore.remove(context, RecentFile.KIND_PDF, rf.uri)
                    pdfRecent = RecentFilesStore.list(context, RecentFile.KIND_PDF)
                }
            )
        }

        // ---------- 功能内容 ----------
        if (tab == PdfTab.MERGE) {
            MergeSection(
                items = mergeItems, onClearItems = { mergeItems = emptyList() },
                addPageNum = mergeAddPageNum, onAddPageNum = { mergeAddPageNum = it },
                outName = mergeOutName, onOutName = { mergeOutName = it },
                onMerge = { executeMerge() }, busy = busy
            )
        } else if (pdfBytes != null) {
            when (tab) {
                PdfTab.PAGE_NUM -> PageNumberSection(
                    stage = stage, position = position, onPosition = { position = it },
                    startPage = startPage, onStartPage = { startPage = it },
                    fontSize = fontSize, onFontSize = { fontSize = it },
                    marginMm = marginMm, onMarginMm = { marginMm = it },
                    prefix = prefix, onPrefix = { prefix = it },
                    colorPreset = colorPreset, onColorPreset = { colorPreset = it },
                    onProcess = { doProcess() }, busy = busy
                )
                PdfTab.SEAL -> SealSection(
                    context = context, scope = scope, density = density,
                    pdfBytes = pdfBytes!!, fileName = fileName,
                    snackbar = snackbar,
                    modifier = if (sealOneScreen) Modifier.weight(1f) else Modifier,
                    oneScreen = sealOneScreen,
                    topCollapsed = sealOneScreen && sealTopCollapsed,
                    // 一屏模式外层无滚动容器，无需切换 previewInteracting（避免每次按下都重组整页）
                    onInteract = if (sealOneScreen) { { _ -> } } else { { previewInteracting = it } },
                    onBusy = { busy = it }, onError = {
                        errorMessage = it
                        showErrorDialog = true
                    }
                )
                PdfTab.SPLIT -> SplitSection(
                    rule = splitRule, onRule = { splitRule = it },
                    segments = splitParsed.segments,
                    rangeError = splitRangeError, boundsError = splitBoundsError,
                    names = splitNames,
                    prefix = splitPrefix, onPrefix = { splitPrefix = it },
                    cnNum = splitChineseNumber, onCnNum = { splitChineseNumber = it },
                    suffix = splitSuffix, onSuffix = { splitSuffix = it },
                    totalPages = splitTotalPages,
                    onTotalPages = { splitTotalPages = it },
                    pdfBytes = pdfBytes!!,
                    addPageNum = splitAddPageNum, onAddPageNum = { splitAddPageNum = it },
                    numStartAt = splitNumStartAt, onNumStartAt = { splitNumStartAt = it }
                )
                PdfTab.MERGE -> {}
            }
        }

        // ---------- 加页码结果 ----------
        if (tab == PdfTab.PAGE_NUM && stage == PdfStage.DONE) {
            ElevatedCard(shape = UI_RADIUS_LG) {
                Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandTokens.StatusSuccess)
                        Spacer(Modifier.width(8.dp))
                        Text("✓ 页码已添加并保存", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Text(outName, fontWeight = FontWeight.Medium)
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
                        Text("保存位置：$savedPath", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(UI_SPACE_CARD))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                        OutlinedButton(onClick = { shareResult(open = true) }, modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开文件")
                        }
                        Button(onClick = { shareResult(open = false) }, modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("分享文件")
                        }
                    }
                }
            }
        }

        // ---------- 合并结果 ----------
        if (tab == PdfTab.MERGE && stage == PdfStage.DONE && savedFile != null) {
            ElevatedCard(shape = UI_RADIUS_LG) {
                Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandTokens.StatusSuccess)
                        Spacer(Modifier.width(8.dp))
                        Text("✓ 已合并并保存", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Text(outName, fontWeight = FontWeight.Medium)
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
                        Text("保存位置：$savedPath", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(UI_SPACE_CARD))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                        OutlinedButton(onClick = { shareResult(open = true) }, modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开文件")
                        }
                        Button(onClick = { shareResult(open = false) }, modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("分享文件")
                        }
                    }
                }
            }
        }

        // ---------- 拆分结果 ----------
        if (tab == PdfTab.SPLIT && splitResults.isNotEmpty()) {
            ElevatedCard(shape = UI_RADIUS_LG) {
                Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandTokens.StatusSuccess)
                        Spacer(Modifier.width(8.dp))
                        Text("✓ 已拆分 ${splitResults.size} 份并保存", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    splitResults.forEach { (name, sf) ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = UI_RADIUS_MD,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(FileUtils.openIntent(sf.uri, FileUtils.PDF_MIME))
                                    }.onFailure { scope.launch { snackbar.showSnackbar(friendlyError(it)) } }
                                }
                        ) {
                            Row(
                                Modifier.padding(UI_SPACE_CARD),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PdfThumb(
                                    uri = sf.uri,
                                    modifier = Modifier.size(width = 34.dp, height = 46.dp)
                                        .clip(UI_RADIUS_MD).background(MaterialTheme.colorScheme.surface)
                                )
                                Spacer(Modifier.width(UI_SPACE_CARD))
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sf.displayPath, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "打开", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        FileUtils.openIntent(splitResults.first().second.uri, FileUtils.PDF_MIME)
                                    )
                                }.onFailure { scope.launch { snackbar.showSnackbar(friendlyError(it)) } }
                            },
                            modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_RADIUS_MD
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开第一份")
                        }
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        FileUtils.shareMultipleIntent(splitResults.map { it.second.uri }, FileUtils.PDF_MIME)
                                    )
                                }.onFailure { scope.launch { snackbar.showSnackbar(friendlyError(it)) } }
                            },
                            modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_RADIUS_MD
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("全部分享")
                        }
                    }
                }
            }
        }

        // ---------- 说明 ----------
        if (stage == PdfStage.IDLE) {
            ElevatedCard(shape = UI_RADIUS_LG) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("功能说明", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text("• 加页码：在每页按所选位置叠加页码，不改变原文字与版式", fontSize = 14.sp)
                    Text("• 盖章/签名：选透明印章 PNG 或直接屏幕手写，拖动定位、缩放旋转后导出", fontSize = 14.sp)
                    Text("• 拆分：页号用逗号或顿号分隔（如 1、2-3、4），一次拆成多份独立 PDF，命名为「前缀序号-名称[-后缀]」（前缀默认「证据」，序号可选中/数字）\n• 合并：多份 PDF 按顺序合成一份，可选加页码", fontSize = 14.sp)
                    Text("• 纯本地处理，文件不上传任何服务器", fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("暂不支持已加密（设密码）的 PDF。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        }

        // ---------- 拆分页：主操作按钮吸底，长表单无需滚到底 ----------
        if (tab == PdfTab.SPLIT && pdfBytes != null) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(
                        onClick = {
                            when {
                                splitRangeError != null -> { errorMessage = splitRangeError; showErrorDialog = true }
                                splitBoundsError != null -> { errorMessage = splitBoundsError; showErrorDialog = true }
                                splitParsed.segments.isEmpty() -> { errorMessage = "请先输入页号规则"; showErrorDialog = true }
                                else -> executeSplit(
                                    splitParsed.segments, splitNames.toList(),
                                    splitPrefix, splitChineseNumber, splitSuffix
                                )
                            }
                        },
                        enabled = !busy && splitParsed.segments.isNotEmpty() &&
                            splitRangeError == null && splitBoundsError == null,
                        modifier = Modifier.fillMaxWidth().height(UI_PRIMARY_BUTTON_HEIGHT),
                        shape = UI_BTN_RADIUS
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp), strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(UI_SPACE_CARD))
                            Text("拆分中…")
                        } else {
                            Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (splitParsed.segments.isEmpty()) "拆分并保存"
                                else "拆分并保存 ${splitParsed.segments.size} 份",
                                fontSize = 15.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Text(
                        "保存位置：${FileUtils.outputLocationText(context)}（可在「设置 → 默认保存位置」修改）",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// =====================================================================
// 加页码功能区
// =====================================================================
@Composable
private fun PageNumberSection(
    stage: PdfStage,
    position: PdfPageNum.Position,
    onPosition: (PdfPageNum.Position) -> Unit,
    startPage: String, onStartPage: (String) -> Unit,
    fontSize: String, onFontSize: (String) -> Unit,
    marginMm: String, onMarginMm: (String) -> Unit,
    prefix: String, onPrefix: (String) -> Unit,
    colorPreset: PdfPageNum.ColorPreset, onColorPreset: (PdfPageNum.ColorPreset) -> Unit,
    onProcess: () -> Unit, busy: Boolean
) {
    ElevatedCard(shape = UI_RADIUS_LG) {
        Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
            StepTitle(2, "页码设置")
            Text("页码位置", fontWeight = FontWeight.Medium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PdfPageNum.Position.values().forEach { v ->
                    FilterChip(
                        selected = position == v, onClick = { onPosition(v) },
                        label = {
                            Text(
                                when (v) {
                                    PdfPageNum.Position.TOP_LEFT -> "↖"
                                    PdfPageNum.Position.TOP_CENTER -> "↑"
                                    PdfPageNum.Position.TOP_RIGHT -> "↗"
                                    PdfPageNum.Position.BOTTOM_LEFT -> "↙"
                                    PdfPageNum.Position.BOTTOM_CENTER -> "↓"
                                    PdfPageNum.Position.BOTTOM_RIGHT -> "↘"
                                }
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                PagePreview(position, colorPreset, prefix)
            }
            OutlinedTextField(
                value = prefix, onValueChange = onPrefix,
                label = { Text("前缀（可选，如「第」）") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                OutlinedTextField(
                    value = startPage, onValueChange = { onStartPage(it.filter { c -> c.isDigit() }) },
                    label = { Text("起始页码") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = fontSize, onValueChange = { onFontSize(it.filter { c -> c.isDigit() }) },
                    label = { Text("字号(pt)") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = marginMm, onValueChange = { onMarginMm(it.filter { c -> c.isDigit() || c == '.' }) },
                    label = { Text("边距(mm)") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Text("页码颜色", fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PdfPageNum.ColorPreset.values().forEach { cp ->
                    Surface(
                        onClick = { onColorPreset(cp) }, shape = RoundedCornerShape(50),
                        color = Color(cp.r, cp.g, cp.b),
                        modifier = Modifier
                            .size(34.dp)
                            .then(if (colorPreset == cp) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(50)) else Modifier)
                    ) {}
                }
            }
            Text(
                "页码从「起始页码」开始连续递增，可加前缀。字体为 Helvetica，颜色可自定义。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Button(
        onClick = onProcess, enabled = !busy,
        modifier = Modifier.fillMaxWidth().height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(UI_SPACE_CARD))
            Text("处理中…")
        } else {
            Icon(Icons.AutoMirrored.Filled.Subject, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("添加页码", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// =====================================================================
// 拆分功能区
// =====================================================================

/**
 * 拆分结果缩略图：用 PdfRenderer 渲染每份 PDF 的首页（96px 宽小图）。
 * 渲染在 IO 线程完成；uri 无效 / 加密 / 无页面时返回 null，由调用方回退 PDF 图标。
 */
@Composable
private fun PdfThumb(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val thumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val renderer = PdfRenderer(pfd)
                    try {
                        if (renderer.pageCount > 0) {
                            renderer.openPage(0).use { page ->
                                val ratio = page.height.toFloat() / page.width.toFloat()
                                val w = 96
                                val h = (w * ratio).roundToInt().coerceIn(64, 160)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bmp.asImageBitmap()
                            }
                        } else null
                    } finally {
                        renderer.close()
                    }
                }
            }.getOrNull()
        }
    }
    if (thumb != null) {
        Image(
            bitmap = thumb!!, contentDescription = null, modifier = modifier,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop
        )
    } else {
        Icon(
            Icons.Default.PictureAsPdf, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary, modifier = modifier.size(18.dp)
        )
    }
}

@Composable
private fun SplitSection(
    rule: String, onRule: (String) -> Unit,
    segments: List<PdfEvidenceExtract.Segment>,
    rangeError: String?, boundsError: String?,
    names: MutableList<String>,
    prefix: String, onPrefix: (String) -> Unit,
    cnNum: Boolean, onCnNum: (Boolean) -> Unit,
    suffix: String, onSuffix: (String) -> Unit,
    totalPages: Int, onTotalPages: (Int) -> Unit,
    pdfBytes: ByteArray,
    addPageNum: Boolean, onAddPageNum: (Boolean) -> Unit,
    numStartAt: Int, onNumStartAt: (Int) -> Unit
) {
    // 读取原 PDF 页数（仅一次；失败时保持 0，校验时会提示）。大文件解析较重，放 IO 线程。
    LaunchedEffect(pdfBytes) {
        val n = withContext(Dispatchers.IO) {
            runCatching { PdfEvidenceExtract.pageCount(pdfBytes) }.getOrDefault(0)
        }
        onTotalPages(n)
    }

    // 名称列表随片段数量自动增减：保留已输入名称，避免改规则时全部清空
    LaunchedEffect(segments.size) {
        while (names.size > segments.size) names.removeAt(names.size - 1)
        while (names.size < segments.size) names.add("")
    }

    // 命名示例随前缀 / 序号格式 / 后缀实时变化，所见即所得
    val sampleName = PdfEvidenceExtract.outputName(0, "合同首页", suffix, prefix, cnNum)

    ElevatedCard(shape = UI_RADIUS_MD) {
        Column(Modifier.padding(UI_SPACE_CARD), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepTitle(2, "页号规则")
            Text(
                "逗号或顿号分隔，如 1、2-3、4、5",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
            )
            CompactField(
                value = rule,
                onValueChange = onRule,
                placeholder = "1、2-3、4、5",
                isError = rangeError != null || boundsError != null
            )
            val statusText = when {
                rangeError != null -> rangeError
                boundsError != null -> boundsError
                segments.isNotEmpty() ->
                    "共 ${segments.size} 段：${segments.joinToString("，") { it.toString() }}" +
                        (if (totalPages > 0) "  ·  本 PDF 共 $totalPages 页" else "")
                totalPages > 0 -> "本 PDF 共 $totalPages 页"
                else -> ""
            }
            val statusColor = when {
                rangeError != null || boundsError != null -> MaterialTheme.colorScheme.error
                segments.isNotEmpty() -> BrandTokens.StatusSuccess
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            if (statusText.isNotEmpty()) {
                Text(statusText, fontSize = 11.sp, color = statusColor, maxLines = 2)
            }
        }
    }

    if (segments.isNotEmpty()) {
        ElevatedCard(shape = UI_RADIUS_MD) {
            Column(Modifier.padding(UI_SPACE_CARD), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepTitle(3, "自定义名称")
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = UI_RADIUS_SM,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "示例：$sampleName",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                // 前缀 + 序号格式合并一行，避免大字体下芯片折行
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactField(
                        value = prefix,
                        onValueChange = onPrefix,
                        label = "统一前缀（留空仅保留序号）",
                        placeholder = "证据 / 附件",
                        modifier = Modifier.weight(1f)
                    )
                    Column(Modifier.width(112.dp)) {
                        Text(
                            "序号格式", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp), maxLines = 1
                        )
                        Row(
                            Modifier
                                .clip(UI_RADIUS_SM)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .height(48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NumberStyleToggle("一、二", selected = cnNum, onClick = { onCnNum(true) })
                            NumberStyleToggle("1、2", selected = !cnNum, onClick = { onCnNum(false) })
                        }
                    }
                }
                CompactField(
                    value = suffix,
                    onValueChange = onSuffix,
                    label = "统一后缀（可选）",
                    placeholder = "如 张三，追加到所有文件名末尾"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Text("各段名称", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                segments.forEachIndexed { i, seg ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.width(84.dp)) {
                            Text(
                                PdfEvidenceExtract.labelOf(i, prefix, cnNum),
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                            )
                            Text(
                                "第 $seg 页", fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                            )
                        }
                        CompactField(
                            value = names.getOrElse(i) { "" },
                            onValueChange = { v -> if (i < names.size) names[i] = v },
                            placeholder = "名称，如 合同首页",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 可选：拆分后为每份产物加页码
        ElevatedCard(shape = UI_RADIUS_MD) {
            Column(Modifier.padding(UI_SPACE_CARD), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onAddPageNum(!addPageNum) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = addPageNum, onCheckedChange = { onAddPageNum(it) }, modifier = Modifier.size(32.dp))
                    Text("为每份拆分产物加页码", fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                }
                if (addPageNum) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(UI_RADIUS_SM)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .height(44.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NumberStyleToggle("全局连续", selected = numStartAt == 1, onClick = { onNumStartAt(1) })
                        NumberStyleToggle("每份重编", selected = numStartAt == 0, onClick = { onNumStartAt(0) })
                    }
                }
            }
        }
    }

}

/** 紧凑单行输入框：高度固定 48dp，不随系统字体放大产生浮动标签式的巨大留白。 */
@Composable
private fun CompactField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    label: String? = null,
    isError: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        if (label != null) {
            Text(
                label, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 12.sp, maxLines = 1) },
            singleLine = true,
            isError = isError,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
            shape = UI_RADIUS_MD,
            modifier = Modifier.fillMaxWidth().height(48.dp)
        )
    }
}

/** 等宽二选一分段按钮，适合中文/数字序号等短标签，避免大字体下换行。 */
@Composable
private fun RowScope.NumberStyleToggle(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(UI_RADIUS_SM)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 12.sp,
            maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// =====================================================================
// 合并功能区
// =====================================================================
@Composable
private fun MergeSection(
    items: List<FileUtils.SavedFile>,
    onClearItems: () -> Unit,
    addPageNum: Boolean, onAddPageNum: (Boolean) -> Unit,
    outName: String, onOutName: (String) -> Unit,
    onMerge: () -> Unit,
    busy: Boolean
) {
    ElevatedCard(shape = UI_RADIUS_LG) {
        Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
            StepTitle(2, "合并选项")
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onAddPageNum(!addPageNum) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = addPageNum, onCheckedChange = { onAddPageNum(it) })
                Text("为合并后的 PDF 添加页码")
            }
            OutlinedTextField(
                value = outName,
                onValueChange = onOutName,
                label = { Text("输出文件名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (items.isNotEmpty()) {
                Text(
                    "合并后共 ${items.size} 份 PDF",
                    fontSize = 12.sp, color = BrandTokens.StatusSuccess
                )
            }
        }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedButton(
            onClick = onClearItems,
            enabled = !busy && items.isNotEmpty(),
            modifier = Modifier.weight(0.4f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_RADIUS_LG
        ) {
            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("清空")
        }
        Button(
            onClick = onMerge,
            enabled = !busy && items.size >= 2,
            modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_RADIUS_LG
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(UI_SPACE_CARD))
                Text("合并中…")
            } else {
                Icon(Icons.Default.MergeType, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("合并并保存", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// =====================================================================
// 盖章功能区
// =====================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SealSection(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    density: androidx.compose.ui.unit.Density,
    pdfBytes: ByteArray,
    fileName: String,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    oneScreen: Boolean = false,
    topCollapsed: Boolean = false,
    onInteract: (Boolean) -> Unit = {},
    onBusy: (Boolean) -> Unit,
    onError: (String) -> Unit
) {
    // 预览 PDF 渲染器
    val rendererPair = remember(pdfBytes) {
        val f = File(context.cacheDir, "seal_preview_${System.currentTimeMillis()}.pdf")
        f.writeBytes(pdfBytes)
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfRenderer(pfd) to f
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { rendererPair.first.close() }
            runCatching { rendererPair.second.delete() }
        }
    }
    val pdDocument = remember(pdfBytes) { runCatching { PDDocument.load(pdfBytes) }.getOrNull() }
    DisposableEffect(pdDocument) { onDispose { runCatching { pdDocument?.close() } } }
    val renderer = rendererPair.first
    val pageCount = renderer.pageCount

    var currentPage by remember { mutableStateOf(0) }
    if (currentPage >= pageCount && pageCount > 0) currentPage = pageCount - 1

    // ===== 多标记状态 =====
    val marks = remember { mutableStateListOf<PlacedMark>() }
    val markBitmaps = remember { mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>() }
    var selectedId by remember { mutableStateOf<String?>(null) }
    fun selectedMark(): PlacedMark? = marks.find { it.id == selectedId }
    // 删除二次确认：点删除手柄先弹确认，避免误触把签名删掉
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    var source by remember { mutableStateOf(MarkSource.SIGN) } // 当前 tab，决定「添加」的类型
    var signatures by remember { mutableStateOf(SignatureStore.list(context)) }
    // 【抗卡顿】签名库缩略图解码缓存：重组时直接复用，不再每次 load() 解码文件
    val signatureThumbs = remember { mutableMapOf<String, androidx.compose.ui.graphics.ImageBitmap?>() }
    LaunchedEffect(signatures.map { it.path }) {
        signatures.forEach { info ->
            if (!signatureThumbs.containsKey(info.path)) {
                signatureThumbs[info.path] = SignatureStore.load(info.path)?.asImageBitmap()
            }
        }
        // 清掉已删除签名的缓存
        val live = signatures.map { it.path }.toSet()
        signatureThumbs.keys.removeAll { it !in live }
    }
    var showPad by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var settingsExpanded by remember { mutableStateOf(false) }
    // 设置卡可拖动偏移：调滑杆时可把卡拖到不遮挡签名的位置，做到所见即所得
    var settingsCardOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var brushStrength by remember { mutableStateOf(BrushDynamics.Strength.NORMAL) }

    // 全局默认（添加新标记时套用）
    var selectedPreset by remember { mutableStateOf<SizeUtils.Preset?>(SizeUtils.Preset.COMPANY) }
    var customCm by remember { mutableStateOf("4") }
    var signPreset by remember { mutableStateOf<SizeUtils.SignaturePreset?>(null) }
    var customSignCm by remember { mutableStateOf(SizeUtils.SIGN_DEFAULT_CM.toString()) }
    var globalAlpha by remember { mutableStateOf(0.85f) }
    var globalUnderText by remember { mutableStateOf(false) }
    var globalApplyAll by remember { mutableStateOf(false) }

    // 文档视图缩放/平移（仅查看，不改标记 PDF 坐标）
    var docScale by remember { mutableStateOf(1f) }
    var docOffsetX by remember { mutableStateOf(0f) }
    var docOffsetY by remember { mutableStateOf(0f) }

    // 预览页位图与尺寸
    var previewBmp by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var pdfPageW by remember { mutableStateOf(0f) }
    var pdfPageH by remember { mutableStateOf(0f) }
    var pdfPtW by remember { mutableStateOf(0f) }
    var pdfPtH by remember { mutableStateOf(0f) }
    var viewW by remember { mutableStateOf(0f) }
    var viewH by remember { mutableStateOf(0f) }

    LaunchedEffect(renderer, currentPage) {
        if (pageCount == 0) return@LaunchedEffect
        val p = renderer.openPage(currentPage)
        pdfPageW = p.width.toFloat()
        pdfPageH = p.height.toFloat()
        val bmp = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        p.close()
        previewBmp = bmp.asImageBitmap()
        pdDocument?.let { doc ->
            runCatching {
                val mb = doc.getPage(currentPage).mediaBox
                pdfPtW = mb.width; pdfPtH = mb.height
            }
        }
    }

    /** 依据标记数据源重建显示位图，并刷新宽高比。renderW 越小越快（滑杆拖动时用低分辨率）。 */
    fun refreshBitmap(mark: PlacedMark, renderW: Int = 900): android.graphics.Bitmap? {
        val bmp = if (mark.source == MarkSource.SIGN && mark.vector != null) {
            SignatureRender.render(mark.vector, renderW, mark.strokeMultiplier)
        } else {
            BitmapFactory.decodeFile(mark.path)
        }
        if (bmp != null) {
            mark.bitmapAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
            markBitmaps[mark.id] = bmp.asImageBitmap()
        }
        return bmp
    }

    /**
     * 【预览清晰度对齐导出】按标记的显示宽度自适应分辨率重绘位图。
     * 导出按 wPt × RASTER_SCALE 光栅化，预览显示宽度是 widthPx，二者同密度，
     * 因此预览也按 widthPx × RASTER_SCALE 渲染，放大后不再发虚，所见即所得。
     * 上限 2400px 防止极端尺寸占内存；下限 360px 保证小签名清晰。
     */
    fun refreshBitmapFit(mark: PlacedMark) {
        if (mark.source != MarkSource.SIGN || mark.vector == null) return // 印章/旧图无需矢量重绘
        val w = (mark.widthPx * SignatureRender.RASTER_SCALE).roundToInt().coerceIn(360, 2400)
        refreshBitmap(mark, renderW = w)
    }

    /** 添加一个标记到预览（默认位置：签名右下 75%/80%，印章正中），并选中它。 */
    fun addMark(path: String, vector: SignatureVector?, name: String, src: MarkSource, widthCm: Float) {
        val mark = PlacedMark(
            id = PlacedMark.newId(), source = src, path = path, vector = vector, displayName = name,
            centerX = 0f, centerY = 0f, widthPx = 0f,
            alpha = globalAlpha, underText = globalUnderText, applyAllPages = globalApplyAll,
            // 【所见即所得】默认倍率 1.0：手写时多重，放到 PDF 上就多重
            strokeMultiplier = 1.0f
        )
        refreshBitmap(mark)
        // 文档坐标下的默认尺寸与位置
        mark.widthPx = if (pdfPageW > 0f && viewW > 0f)
            SizeUtils.cmToPt(widthCm) * (viewW / pdfPageW) else 200f
        // 按最终显示宽度重绘位图，预览清晰度与导出一致
        refreshBitmapFit(mark)
        if (src == MarkSource.SIGN) {
            // 【修复】同类标记级联错开：连续添加多个签名不再叠在同一点。
            val idx = marks.count { it.source == src }
            val (px, py) = MarkGesture.cascadedPosition(
                idx, viewW * 0.72f, viewH * 0.78f,
                dx = viewW * 0.10f, dy = viewH * 0.06f, countPerRow = 4)
            mark.centerX = px
            mark.centerY = py
        } else {
            val idx = marks.count { it.source == src }
            val (px, py) = MarkGesture.cascadedPosition(
                idx, viewW * 0.5f, viewH * 0.48f,
                dx = viewW * 0.12f, dy = viewH * 0.09f, countPerRow = 4)
            mark.centerX = px
            mark.centerY = py
        }
        marks.add(mark)
        selectedId = mark.id
    }

    fun removeMark(id: String) {
        marks.removeAll { it.id == id }
        markBitmaps.remove(id)
        if (selectedId == id) selectedId = marks.lastOrNull()?.id
    }

    // 选印章图片：追加一个印章标记
    val sealPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            runCatching {
                context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val name = FileUtils.displayName(context, it)
                val dir = File(context.filesDir, "seals").apply { mkdirs() }
                val safe = (name.ifBlank { "seal" }).replace(Regex("[^\\w.\\-]"), "_")
                val dst = File(dir, "seal_${System.currentTimeMillis()}_$safe")
                dst.writeBytes(FileUtils.readBytes(context, it))
                if (BitmapFactory.decodeFile(dst.absolutePath) == null)
                    throw IllegalStateException("无法解码该图片，请选择透明 PNG 印章")
                val cm = selectedPreset?.cm ?: (customCm.toFloatOrNull() ?: 4f)
                addMark(dst.absolutePath, null, "印章", MarkSource.SEAL, cm)
            }.onFailure { onError(friendlyError(it)) }
        }
    }

    // 相册导入签名：去白底 → 存库 → 追加
    val signImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            runCatching {
                val raw = BitmapFactory.decodeStream(context.contentResolver.openInputStream(it))
                    ?: throw IllegalStateException("无法解码该图片")
                val clean = SignatureImport.fromBitmap(raw)
                    ?: throw IllegalStateException("图片里没识别出笔迹，请选择白底签名照片")
                val info = SignatureStore.save(context, clean, "相册签名")
                signatures = SignatureStore.list(context)
                showAddMenu = false
                val cm = signPreset?.cm ?: (customSignCm.toFloatOrNull() ?: SizeUtils.SIGN_DEFAULT_CM)
                addMark(info.path, SignatureStore.loadVector(info), info.name, MarkSource.SIGN, cm)
            }.onFailure { e -> onError(friendlyError(e)) }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (oneScreen) 3.dp else 12.dp)
    ) {
        // ===== 页码条：顶部折叠时隐藏，把高度全部让给预览 =====
        if (!topCollapsed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("第", fontSize = 13.sp)
                IconButton(onClick = { if (currentPage > 0) currentPage-- },
                    enabled = currentPage > 0, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "上一页")
                }
                Text("${currentPage + 1}", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("/ 共 $pageCount 页", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { if (currentPage < pageCount - 1) currentPage++ },
                    enabled = currentPage < pageCount - 1, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.KeyboardArrowRight, contentDescription = "下一页")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { docScale = 1f; docOffsetX = 0f; docOffsetY = 0f },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("重置视图", fontSize = 13.sp) }
            }
        }

        // ===== 预览区：PDF 页面带边界框；签名/印章可拖动缩放旋转；文档可缩放平移 =====
        // 一屏模式用 weight 占据父列剩余高度，按 contain 取「满宽」与「满高」的较小值，
        // 整页完整显示且不超出屏幕，无需上下滑动。非一屏模式保持满宽撑高。
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .then(if (oneScreen) Modifier.weight(1f) else Modifier)
                // 页面四周的空隙（contain 留白）垫灰底，与页面边界的灰底连成一体
                .background(BrandTokens.SubtleGray, UI_RADIUS_SM)
        ) {
            val maxW = constraints.maxWidth.toFloat()
            val maxH = constraints.maxHeight.toFloat()
            val ratio = if (pdfPageW > 0f) pdfPageH / pdfPageW else 1.414f
            val vw = if (oneScreen && maxH > 0f) minOf(maxW, maxH / ratio) else maxW
            val vh = vw * ratio
            viewW = vw; viewH = vh

            // 顶部折叠时的极简页码浮标（仅多页显示），避免为翻页而展开整条工具栏
            if (topCollapsed && pageCount > 1) {
                Row(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { if (currentPage > 0) currentPage-- },
                        enabled = currentPage > 0, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "上一页")
                    }
                    Text("${currentPage + 1}/$pageCount", fontSize = 12.sp,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    IconButton(onClick = { if (currentPage < pageCount - 1) currentPage++ },
                        enabled = currentPage < pageCount - 1, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.KeyboardArrowRight, contentDescription = "下一页")
                    }
                }
            }

            Box(
                modifier = Modifier
                    .width(with(density) { vw.toDp() })
                    .height(with(density) { vh.toDp() })
                    .align(Alignment.Center)
                    // 页面下方垫灰底：缩放/平移露出页面边界时能明显区分「纸」与「背景」。
                    // 内层 PDF 页面 Box 仍是白底，只有页面之外的区域才透出这层灰色。
                    .background(BrandTokens.SubtleGray, UI_RADIUS_SM)
                    .border(1.dp, BrandTokens.Hairline, UI_RADIUS_SM)
                    .clip(UI_RADIUS_SM)
            ) {
                // ===== 唯一手势层 =====
                // 【彻底修复】此前把「拖动/页面缩放」放在下层手势层，把「旋转/缩放手柄」放在
                // 上层各自的 pointerInput。Compose 事件按「下层先、上层后」分发，下层先 consume
                // 了 down，上层手柄的 detectDragGestures 永远拿不到按下事件 → 移动/缩放/旋转
                // 长期不跟手。现改为全场仅此一个 pointerInput：按下时一次性判定落在「手柄 /
                // 标记体 / 空白」哪一区域，之后整个过程只跑这一个模式；手柄 Box 只绘制不监听。
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                onInteract(true)
                                try {
                                    // 屏幕点 → 文档坐标
                                    val downDoc = MarkGesture.screenToDoc(
                                        down.position.x, down.position.y, vw, vh, docScale, docOffsetX, docOffsetY)

                                    // --- 判定模式与操作目标 ---
                                    var mode = MarkGestureMode.PAGE
                                    var targetId: String? = null

                                    // 1) 先看是否按在「选中标记」的手柄上（屏幕坐标命中，已按旋转校正手柄位置）。
                                    // 【取消签名旋转 + 修复误触发】签名只有左上删除手柄：
                                    // 缩放/旋转手柄对签名关闭，点签名右上角/右下角落入标记体拖动，
                                    // 不再误触发缩放/旋转。印章保留三个手柄。统一走可单测的 hitHandle。
                                    val sel = selectedId?.let { sid -> marks.firstOrNull { it.id == sid } }
                                    if (sel != null && markBitmaps.containsKey(sel.id)) {
                                        val sc = MarkGesture.docToScreen(
                                            sel.centerX, sel.centerY, vw, vh, docScale, docOffsetX, docOffsetY)
                                        val halfW = sel.widthPx / 2f * docScale
                                        val halfH = sel.heightPx / 2f * docScale
                                        val radius = with(density) { 22.dp.toPx() }
                                        val isSign = sel.source == MarkSource.SIGN
                                        val hit = MarkGesture.hitHandle(
                                            down.position.x, down.position.y, sc.x, sc.y, halfW, halfH,
                                            radius, sel.effectiveRotation,
                                            allowScale = !isSign, allowRotate = !isSign)
                                        if (hit != null) {
                                            mode = hit
                                            targetId = sel.id
                                        }
                                    }

                                    // 2) 未命中手柄：按文档坐标倒序命中标记体（上层优先）
                                    if (mode == MarkGestureMode.PAGE) {
                                        targetId = marks.asReversed().firstOrNull { m ->
                                            markBitmaps.containsKey(m.id) && m.hit(downDoc.x, downDoc.y)
                                        }?.id
                                        if (targetId != null) mode = MarkGestureMode.DRAG
                                    }

                                    down.consume()

                                    // --- 模式基准量 ---
                                    var last = down.position
                                    var lastSpan = 0f
                                    var moved = false
                                    // 【修复】本次 SCALE 是否由双指捏合进入（区别于单指手柄缩放）。
                                    // 双指抬起一指后必须切回 DRAG，否则会用单指距离比重算而缩回原尺寸。
                                    var scaleByPinch = false
                                    var prevCount = 1
                                    var panRebased = false
                                    var didScale = false // 本次手势是否发生过缩放（切回 DRAG 后仍需重绘位图）

                                    // 目标标记的屏幕中心与几何（拖动/缩放/旋转共用，按 id 实时取）
                                    fun centerScreenOf(m: PlacedMark) = MarkGesture.docToScreen(
                                        m.centerX, m.centerY, vw, vh, docScale, docOffsetX, docOffsetY)
                                    val target = targetId?.let { id -> marks.firstOrNull { it.id == id } }
                                    var startWidth = target?.widthPx ?: 0f
                                    var startRotation = target?.rotation ?: 0f
                                    // SCALE 模式双指捏合的起始跨度；首次双指事件时记录，之后按跨度比缩放
                                    var scaleStartSpan = 0f
                                    val center0 = target?.let { centerScreenOf(it) } ?: FPoint(0f, 0f)
                                    val startDist = MarkGesture.dist(
                                        down.position.x, down.position.y, center0.x, center0.y)
                                    val startAngle = MarkGesture.angleDeg(
                                        center0.x, center0.y, down.position.x, down.position.y)

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val active = event.changes.filter { it.pressed }
                                        if (active.isEmpty()) break
                                        active.forEach { it.consume() }
                                        val centroid = active.fold(Offset.Zero) { acc, c -> acc + c.position }
                                            .div(active.size.toFloat())
                                        val span = if (active.size >= 2)
                                            (active[0].position - active[1].position).getDistance() else 0f

                                        // 【关键修复】双指捏合中抬起一指（2→1）：立即切回 DRAG。
                                        // 否则 mode 停在 SCALE，剩余单指走距离比分支，用放大前的
                                        // startWidth 重算 → 签名瞬间缩回原尺寸，且这一指被当成缩放而非拖动。
                                        // 同时把拖动基准 rebase 到当前质心，避免质心从两指中点跳到单指
                                        // 产生的巨大 pan，导致签名位置突跳。
                                        if (MarkGesture.shouldExitPinchScale(
                                                mode, scaleByPinch, prevCount, active.size)) {
                                            mode = MarkGestureMode.DRAG
                                            scaleByPinch = false
                                            panRebased = true
                                            moved = true
                                        }
                                        prevCount = active.size

                                        val zoom = if (lastSpan > 0f && span > 0f) span / lastSpan else 1f
                                        // panRebased 帧丢弃质心突变造成的假位移；此后正常按质心增量拖动。
                                        val pan = if (panRebased) {
                                            panRebased = false
                                            Offset.Zero
                                        } else centroid - last
                                        if (pan != Offset.Zero || zoom != 1f) moved = true
                                        last = centroid
                                        lastSpan = span

                                        // 双指捏合聚焦：选中标记后，双指手势优先缩放该标记而非缩放页面。
                                        // 此前双指捏合始终走 PAGE 模式缩放整页，导致选中的签名无法用双指调整大小。
                                        // 【修复】扩展到 DRAG 模式：单指先按下签名（mode=DRAG）再加第二指时，
                                        // 若不切换，DRAG 分支要求 active.size==1，双指期间什么都不做 ——
                                        // 表现为「双指放大之后又收回去了」。现在 PAGE/DRAG 模式双指都切换到 SCALE。
                                        if (active.size >= 2 && span > 0f) {
                                            val focus = selectedId?.let { sid -> marks.firstOrNull { it.id == sid } }
                                            if (focus != null &&
                                                (mode == MarkGestureMode.PAGE || mode == MarkGestureMode.DRAG)) {
                                                mode = MarkGestureMode.SCALE
                                                targetId = focus.id
                                                startWidth = focus.widthPx
                                                startRotation = focus.rotation
                                                scaleStartSpan = 0f // 下一帧用当前跨度初始化
                                                scaleByPinch = true // 记下本次缩放来自双指，抬起一指时要切回拖动
                                            }
                                        }

                                        val id = targetId
                                        val idx = id?.let { i -> marks.indexOfFirst { it.id == i } } ?: -1
                                        when (mode) {
                                            MarkGestureMode.DRAG -> if (idx >= 0 && active.size == 1) {
                                                // 【即时预览修复】不要先就地改 m 的字段再 copy：
                                                // data class 的字段是 var，marks[idx] 返回同一对象引用，
                                                // 就地 += 已经把列表里的对象改了，随后 copy 出的新值与原对象
                                                // 结构相等，SnapshotStateList.set 用 equals 判定「值没变」而不
                                                // 通知重组 —— 于是拖动要等点空白（selectedId 变化触发重组）
                                                // 才刷新。这里直接构造新对象写入，保证新旧值不等、每帧触发重组。
                                                val m = marks[idx]
                                                var nx = m.centerX + pan.x / docScale
                                                var ny = m.centerY + pan.y / docScale
                                                // 【边界约束】手写签名移动不能超过 PDF 页面边界：用旋转后的
                                                // 包围盒半宽/半高钳制中心点，保证整个签名始终在页面内。
                                                // 印章不做此约束（可自由拖动定位）。
                                                if (m.source == MarkSource.SIGN && vw > 0f && vh > 0f) {
                                                    val w = m.widthPx
                                                    val h = m.heightPx
                                                    val rad = Math.toRadians(m.effectiveRotation.toDouble())
                                                    val cos = kotlin.math.cos(rad).toFloat()
                                                    val sin = kotlin.math.sin(rad).toFloat()
                                                    val halfW = (w * kotlin.math.abs(cos) + h * kotlin.math.abs(sin)) / 2f
                                                    val halfH = (w * kotlin.math.abs(sin) + h * kotlin.math.abs(cos)) / 2f
                                                    nx = MarkGesture.clampCenterInView(nx, halfW, vw)
                                                    ny = MarkGesture.clampCenterInView(ny, halfH, vh)
                                                }
                                                marks[idx] = m.copy(centerX = nx, centerY = ny)
                                            }
                                            MarkGestureMode.SCALE -> if (idx >= 0) {
                                                val m = marks[idx]
                                                val pxPerPt = if (pdfPageW > 0f) vw / pdfPageW else 1f
                                                val min = (if (m.source == MarkSource.SIGN) SizeUtils.MIN_SIGN_PT
                                                    else SizeUtils.MIN_SEAL_PT) * pxPerPt
                                                // 【边界约束】手写签名缩放不能超过 PDF 页面宽度的 1/3。
                                                // 此前上限是 vw*3f（页面宽的三倍），签名会被放到远大于页面，
                                                // 导出后严重溢出页面。这里改为 vw/3f；印章仍用 MAX_SEAL_PT。
                                                val max = if (m.source == MarkSource.SIGN) vw / 3f
                                                    else SizeUtils.MAX_SEAL_PT * pxPerPt
                                                if (scaleByPinch) {
                                                    // 双指捏合：始终按跨度比缩放，锚定标记中心（中心不变）。
                                                    // 【修复】不再因某一帧 active 降到 1 就掉进下面的单指距离比
                                                    // 分支（那会用放大前的 startWidth 重算，导致突然缩小）。
                                                    // 抬起一指的切回 DRAG 由循环顶部统一处理。
                                                    if (active.size >= 2 && span > 0f) {
                                                        if (scaleStartSpan <= 0f) scaleStartSpan = span
                                                        didScale = true
                                                        marks[idx] = m.copy(
                                                            widthPx = MarkGesture.pinchWidth(
                                                                startWidth, scaleStartSpan, span, min, max)
                                                        )
                                                    }
                                                } else {
                                                    // 单指拖手柄：按手指到中心的距离比缩放，锚定中心
                                                    val cur = centerScreenOf(m)
                                                    val d = MarkGesture.dist(centroid.x, centroid.y, cur.x, cur.y)
                                                    // 【即时预览修复】直接构造新对象写入，避免就地改字段后
                                                    // copy 值相等导致 SnapshotStateList 不通知重组。
                                                    didScale = true
                                                    marks[idx] = m.copy(
                                                        widthPx = MarkGesture.scaledWidth(startWidth, startDist, d, min, max)
                                                    )
                                                }
                                            }
                                            MarkGestureMode.ROTATE -> if (idx >= 0 && active.size == 1) {
                                                val m = marks[idx]
                                                // 【取消签名旋转】签名不应进入 ROTATE；这里再守一道，
                                                // 即使历史残留状态误入，也不写 rotation。仅印章可旋转。
                                                if (m.source == MarkSource.SIGN) {
                                                    mode = MarkGestureMode.DRAG
                                                } else {
                                                    val cur = centerScreenOf(m)
                                                    val ang = MarkGesture.angleDeg(cur.x, cur.y, centroid.x, centroid.y)
                                                    // 【即时预览修复】同上：直接构造新对象，保证每帧触发重组。
                                                    marks[idx] = m.copy(
                                                        rotation = MarkGesture.rotated(startRotation, startAngle, ang)
                                                    )
                                                }
                                            }
                                            MarkGestureMode.DELETE -> Unit // 抬起且未移动时删除
                                            MarkGestureMode.PAGE -> {
                                                docOffsetX = PdfCoordinateUtils.clampDocOffset(
                                                    docOffsetX + pan.x, vw, docScale)
                                                docOffsetY = PdfCoordinateUtils.clampDocOffset(
                                                    docOffsetY + pan.y, vh, docScale)
                                                val newScale = (docScale * zoom).coerceIn(0.5f, 8f)
                                                docOffsetX = PdfCoordinateUtils.clampDocOffset(docOffsetX, vw, newScale)
                                                docOffsetY = PdfCoordinateUtils.clampDocOffset(docOffsetY, vh, newScale)
                                                docScale = newScale
                                            }
                                        }
                                    }

                                    // --- 收尾：点击选中/删除，或点空白取消选中 ---
                                    if (!moved) {
                                        when (mode) {
                                            MarkGestureMode.DELETE -> targetId?.let { confirmDeleteId = it }
                                            MarkGestureMode.PAGE -> selectedId = null
                                            else -> selectedId = targetId
                                        }
                                    } else if (mode != MarkGestureMode.PAGE) {
                                        selectedId = targetId
                                    }
                                    // 【所见即所得】缩放结束后按最终宽度重绘位图：
                                    // 拖动中用旧位图拉伸保证流畅，抬起后重绘到目标清晰度，与导出一致。
                                    // 【修复】用 didScale 而非 mode==SCALE：双指抬起一指后已切回 DRAG，
                                    // 若按 mode 判断就不会重绘，放大的签名会永远停在旧分辨率。
                                    if (didScale) {
                                        val tid = targetId
                                        if (tid != null) {
                                            marks.firstOrNull { it.id == tid }?.let { refreshBitmapFit(it) }
                                        }
                                    }
                                } finally {
                                    onInteract(false)
                                }
                            }
                        }
                )
                // 文档 + 所有标记整体应用视图变换
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = docScale; scaleY = docScale
                            translationX = docOffsetX; translationY = docOffsetY
                        }
                ) {
                    // PDF 页面边界：紧贴页面位图的白底细框
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White)
                            .border(1.dp, BrandTokens.Hairline)
                    ) {
                        previewBmp?.let {
                            Image(bitmap = it, contentDescription = "PDF 页面预览", modifier = Modifier.fillMaxSize())
                        }
                    }
                    // 所有标记
                    marks.forEach { mark ->
                        val bmp = markBitmaps[mark.id] ?: return@forEach
                        val wPx = mark.widthPx
                        val hPx = mark.heightPx
                        val isSel = selectedId == mark.id
                        Box(
                            modifier = Modifier
                                .then(
                                    if (wPx > 0f) Modifier.requiredSize(
                                        with(density) { wPx.toDp() }, with(density) { hPx.toDp() }
                                    ) else Modifier
                                )
                                // 用浮点 graphicsLayer 平移定位，保留亚像素精度。
                                // 此前用 IntOffset(... roundToInt()) 每帧取整，慢速拖动时出现
                                // 像素级跳动、不跟手；graphicsLayer 的 translation 是浮点渲染平移，
                                // 不被父层 docScale 缩放影响（已由父 graphicsLayer 统一处理），
                                // 拖动平滑。命中测试走 m.hit 数学计算，不依赖布局位置，故不受影响。
                                .graphicsLayer {
                                    translationX = mark.centerX - wPx / 2f
                                    translationY = mark.centerY - hPx / 2f
                                }
                                .border(
                                    if (isSel) 1.dp else 0.dp,
                                    if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(2.dp)
                                )
                                // 旋转作用于整个 Box（含签名位图与手柄），使手柄视觉位置与
                                // 手势层的旋转命中区完全一致。签名已取消旋转（effectiveRotation=0），
                                // 仅印章按 rotation 整体旋转。
                                .rotate(mark.effectiveRotation),
                            // 标记 Box 不加任何手势修饰符，确保事件穿透到下层唯一手势层。
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp, contentDescription = mark.displayName,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (isSel) {
                              // 【修复】手柄整体随标记旋转：与手势层的旋转命中判定用同一角度，
                              // 否则签名旋转后手柄视觉位置与点击判定错位。
                              Box(Modifier.matchParentSize().rotate(mark.effectiveRotation)) {
                                // 左上删除（纯视觉，点击由唯一手势层的 DELETE 模式处理，不再各自监听）
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .offset(x = (-10).dp, y = (-10).dp)
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.error)
                                        .border(2.dp, Color.White, RoundedCornerShape(50)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null,
                                        tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                                // 缩放手柄（纯视觉，缩放由唯一手势层的 SCALE 模式处理）。
                                // 仅印章显示：签名选中后右下角不要任何图标，单指拖动签名本体即可，
                                // 签名缩放走设置面板宽度滑杆或双指捏合。
                                if (mark.source == MarkSource.SEAL) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 10.dp, y = (-10).dp)
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.primary)
                                            .border(2.dp, Color.White, RoundedCornerShape(50)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.OpenInFull, contentDescription = null,
                                            tint = Color.White, modifier = Modifier.size(13.dp))
                                    }
                                }
                                // 旋转手柄（纯视觉，旋转由唯一手势层的 ROTATE 模式处理）。仅印章显示，签名无需旋转。
                                if (mark.source != MarkSource.SIGN) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .offset(x = 10.dp, y = 10.dp)
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.primary)
                                            .border(2.dp, Color.White, RoundedCornerShape(50)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.RotateRight, contentDescription = null,
                                            tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                              }
                            }
                        }
                    }
                }
            }
        }

        if (marks.isNotEmpty() && !oneScreen) {
            Text("已放置 ${marks.size} 个标记（签名/印章可混排），点选后单指拖动；签名无需手柄（缩放用设置面板或双指捏合），印章缩放在右上、旋转在右下。签名移动不超出页面、宽度不超页面宽度的 1/3。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ===== 底部工具条 =====
        Column(verticalArrangement = Arrangement.spacedBy(if (oneScreen) 4.dp else 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(MarkSource.SIGN to "签名", MarkSource.SEAL to "印章").forEach { (src, label) ->
                    val isSel = source == src
                    Column(
                        modifier = Modifier.weight(1f).clickable { source = src },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(label, fontSize = 15.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp))
                        Box(Modifier.fillMaxWidth().height(2.dp).background(
                            if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent,
                            RoundedCornerShape(2.dp)))
                    }
                }
                IconButton(onClick = { settingsExpanded = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "设置", tint = MaterialTheme.colorScheme.primary)
                }
                FilledIconButton(
                    onClick = {
                        if (marks.isEmpty()) onError("请先添加签名或印章") else {
                            scope.launch { snackbar.showSnackbar("已放置 ${marks.size} 个标记，向下滚动导出") }
                        }
                    },
                    shape = RoundedCornerShape(50)
                ) { Icon(Icons.Default.Check, contentDescription = "确认") }
            }

            if (source == MarkSource.SIGN) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // +添加
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { showAddMenu = true }) {
                        Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, contentDescription = "添加签名", tint = Color.White)
                        }
                        Text("添加", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    // 已存签名：点选=追加一个标记
                    signatures.forEach { info ->
                        val inUse = marks.any { it.path == info.path }
                        Box {
                            Column(horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    val cm = signPreset?.cm ?: (customSignCm.toFloatOrNull() ?: SizeUtils.SIGN_DEFAULT_CM)
                                    addMark(info.path, SignatureStore.loadVector(info), info.name, MarkSource.SIGN, cm)
                                }) {
                                // 读缓存缩略图，不再每次重组都解码磁盘
                                val thumb = signatureThumbs[info.path]
                                    ?: SignatureStore.load(info.path)?.asImageBitmap().also {
                                        signatureThumbs[info.path] = it
                                    }
                                thumb?.let { bmp ->
                                    Image(
                                        bitmap = bmp, contentDescription = info.name,
                                        modifier = Modifier.height(52.dp).widthIn(min = 60.dp, max = 150.dp)
                                            .background(Color.White, RoundedCornerShape(8.dp))
                                            .border(
                                                if (inUse) 2.dp else 1.dp,
                                                if (inUse) MaterialTheme.colorScheme.primary else BrandTokens.Hairline,
                                                RoundedCornerShape(8.dp)
                                            ).padding(4.dp)
                                    )
                                }
                                Text(info.name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            // 删除已保存签名（静默）
                            Box(
                                modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp)
                                    .size(16.dp).clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.85f))
                                    .clickable {
                                        SignatureStore.delete(info)
                                        marks.removeAll { it.path == info.path }
                                        markBitmaps.keys.removeAll { k -> k !in marks.map { it.id } }
                                        signatures = SignatureStore.list(context)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "删除签名 ${info.name}",
                                    tint = Color.White, modifier = Modifier.size(9.dp))
                            }
                        }
                    }
                }
            } else {
                Button(onClick = { sealPicker.launch(arrayOf("image/png", "image/*")) },
                    modifier = Modifier.fillMaxWidth(), shape = UI_RADIUS_MD) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("添加印章 PNG（可叠加多个）")
                }
            }
        }

        // ===== 设置面板：半透明悬浮卡，浮在预览之上而不占布局、不遮挡预览 =====
        if (settingsExpanded) {
            Dialog(
                onDismissRequest = { settingsExpanded = false },
                properties = DialogProperties(
                    dismissOnBackPress = true, dismissOnClickOutside = true,
                    usePlatformDefaultWidth = false
                )
            ) {
                // 轻蒙层：仅 12% 黑，预览与签名保持清晰可见（所见即所得的前提）
                Box(
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.12f))
                        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null) { settingsExpanded = false },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(0.8f).padding(bottom = 24.dp)
                            // 【所见即所得】设置卡可拖动：按住标题栏拖到不遮挡签名的位置。
                            .offset {
                                IntOffset(settingsCardOffset.x.roundToInt(), settingsCardOffset.y.roundToInt())
                            },
                        shape = UI_RADIUS_LG,
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                        ),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 8.dp)
                    ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // 标题栏兼作拖动手柄：只在这里监听拖动，不干扰下方滑杆
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    settingsCardOffset = androidx.compose.ui.geometry.Offset(
                                        settingsCardOffset.x + dragAmount.x,
                                        settingsCardOffset.y + dragAmount.y
                                    )
                                }
                            }) {
                            Text("设置（当前选中的标记）", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                settingsExpanded = false
                                settingsCardOffset = androidx.compose.ui.geometry.Offset.Zero
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "关闭设置")
                            }
                        }
                    // 【关键修复】所有调整统一走 commitSel：按 selectedId 实时取最新对象再 copy 替换。
                    // 旧实现用 val sel = selectedMark() 捕获引用 + marks.indexOf(sel)（data class 值相等），
                    // 拖动滑杆时高频 onValueChange 中 sel 已被上一次 copy 替换出列表，indexOf 返回 -1，
                    // 更新被整体丢弃 —— 这就是「调整了滑杆没变化」的根因。
                    fun commitSel(transform: (PlacedMark) -> PlacedMark) {
                        val id = selectedId ?: return
                        val i = marks.indexOfFirst { it.id == id }
                        if (i >= 0) marks[i] = transform(marks[i])
                    }
                    val sel = selectedMark()
                    if (sel == null) {
                        Text("请先在预览里点选一个签名/印章，再调整它的设置。",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text("当前：${if (sel.source == MarkSource.SIGN) "签名" else "印章"} · ${sel.displayName}",
                            fontWeight = FontWeight.Medium)

                        // 宽度改为连续滑杆：直接调当前标记的 widthPx（文档像素），高度按比例自动算。
                        // 显示的 cm 由 widthPx 经「px→pt→cm」反算，滑杆改变时按 pt→px 写回。
                        val pxPerPt = if (pdfPageW > 0f && viewW > 0f) viewW / pdfPageW else 1f
                        val signWCm = SizeUtils.ptToCm(sel.widthPx / pxPerPt.coerceAtLeast(0.001f))
                        if (sel.source == MarkSource.SEAL) {
                            val minCm = SizeUtils.ptToCm(SizeUtils.MIN_SEAL_PT)
                            val maxCm = SizeUtils.ptToCm(SizeUtils.MAX_SEAL_PT)
                            Text("印章大小（直径/边长）：${"%.1f".format(signWCm)} cm", fontWeight = FontWeight.Medium)
                            Slider(value = signWCm.coerceIn(minCm, maxCm), onValueChange = { cm ->
                                commitSel { it.copy(widthPx = SizeUtils.cmToPt(cm) * pxPerPt) }
                                selectedPreset = null
                            }, valueRange = minCm..maxCm, modifier = Modifier.fillMaxWidth())
                        } else {
                            val minCm = SizeUtils.ptToCm(SizeUtils.MIN_SIGN_PT)
                            // 【边界约束】与手势缩放上限保持一致：签名宽度不超过 PDF 页面宽度的 1/3。
                            // 按 px→pt→cm 反算滑杆上限，避免滑杆允许到 12cm 而手势侧被 vw/3 截断。
                            // 用 viewW（预览区宽度，SealSection 级状态）而非 vw：vw 定义在 BoxWithConstraints
                            // 作用域内，设置面板 Dialog 在其外无法访问（曾是 CI 编译失败原因）。
                            val maxCm = SizeUtils.ptToCm(viewW / 3f / pxPerPt.coerceAtLeast(0.001f))
                            Text("签名宽度：${"%.1f".format(signWCm)} cm（高度按笔迹比例自动计算，上限为页面宽度的 1/3）", fontWeight = FontWeight.Medium)
                            Slider(value = signWCm.coerceIn(minCm, maxCm),
                                onValueChange = { cm ->
                                    commitSel { cur ->
                                        val rebuilt = cur.copy(widthPx = SizeUtils.cmToPt(cm) * pxPerPt)
                                        // 【所见即所得】宽度变化即按新尺寸重绘位图，放大也清晰
                                        refreshBitmapFit(rebuilt)
                                        rebuilt
                                    }
                                    signPreset = null
                                }, valueRange = minCm..maxCm, modifier = Modifier.fillMaxWidth())
                            if (sel.vector != null) {
                                Text("笔迹粗细：${"%.1f".format(sel.strokeMultiplier)}x", fontWeight = FontWeight.Medium)
                                Slider(
                                    value = sel.strokeMultiplier,
                                    // 【所见即所得】拖动中与松手用同一自适应分辨率重绘，避免低清→高清跳变。
                                    onValueChange = { v ->
                                        commitSel { cur ->
                                            val rebuilt = cur.copy(strokeMultiplier = v)
                                            refreshBitmapFit(rebuilt)
                                            rebuilt
                                        }
                                    },
                                    onValueChangeFinished = {
                                        commitSel { cur -> refreshBitmapFit(cur); cur }
                                    },
                                    valueRange = 0.8f..3f, modifier = Modifier.fillMaxWidth())
                            } else {
                                Text("该签名为旧版图片，仅支持整体缩放（右下角手柄），无矢量粗细倍率。",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (sel.source == MarkSource.SEAL) {
                            Text("旋转：${sel.rotation.toInt()}°", fontWeight = FontWeight.Medium)
                            Slider(value = sel.rotation, onValueChange = { v ->
                                commitSel { it.copy(rotation = v) }
                            }, valueRange = 0f..360f, modifier = Modifier.fillMaxWidth())
                        }
                        Text("透明度：${(sel.alpha * 100).toInt()}%", fontWeight = FontWeight.Medium)
                        Slider(value = sel.alpha, onValueChange = { v ->
                            commitSel { it.copy(alpha = v) }
                        }, valueRange = 0.2f..1f, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("层级：", fontWeight = FontWeight.Medium)
                            FilterChip(selected = !sel.underText, onClick = {
                                commitSel { it.copy(underText = false) }
                            }, label = { Text("覆盖（字上）") })
                            Spacer(Modifier.width(8.dp))
                            FilterChip(selected = sel.underText, onClick = {
                                commitSel { it.copy(underText = true) }
                            }, label = { Text("衬底（字下）") })
                        }
                        Text("图像型 PDF（扫描件）请选「覆盖」，否则标记被扫描图盖住看不到。",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable {
                                commitSel { it.copy(applyAllPages = !it.applyAllPages) }
                            }) {
                            Checkbox(checked = sel.applyAllPages, onCheckedChange = null)
                            Text("应用到全部页（仅此标记）")
                        }
                    }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

        // ===== +添加 来源弹窗 =====
        if (showAddMenu) {
            AlertDialog(
                onDismissRequest = { showAddMenu = false },
                title = { Text("添加签名") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            showPad = true; showAddMenu = false
                        }) { Text("添加手写签名", modifier = Modifier.fillMaxWidth()) }
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            signImagePicker.launch(arrayOf("image/*")); showAddMenu = false
                        }) { Text("相册导入签名", modifier = Modifier.fillMaxWidth()) }
                    }
                },
                confirmButton = { TextButton(onClick = { showAddMenu = false }) { Text("取消") } }
            )
        }

        if (showPad) {
            HandwritingPadDialog(
                defaultBrush = brushStrength,
                onDismiss = { showPad = false },
                onDone = { bmp, vec, name ->
                    val info = SignatureStore.save(context, bmp, vec, name)
                    signatures = SignatureStore.list(context)
                    showAddMenu = false
                    val cm = signPreset?.cm ?: (customSignCm.toFloatOrNull() ?: SizeUtils.SIGN_DEFAULT_CM)
                    addMark(info.path, vec, info.name, MarkSource.SIGN, cm)
                }
            )
        }

        // ===== 删除二次确认：避免误触左上删除手柄把签名删掉 =====
        if (confirmDeleteId != null) {
            val delMark = marks.firstOrNull { it.id == confirmDeleteId }
            AlertDialog(
                onDismissRequest = { confirmDeleteId = null },
                title = { Text("删除标记") },
                text = { Text("确定删除「${delMark?.displayName ?: "此标记"}」吗？") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDeleteId?.let { removeMark(it) }
                        confirmDeleteId = null
                    }) { Text("删除") }
                },
                dismissButton = { TextButton(onClick = { confirmDeleteId = null }) { Text("取消") } }
            )
        }

        // ===== 导出：一次加载 PDF，批量绘制所有标记 =====
        Button(
            onClick = {
                if (marks.isEmpty()) { onError("请先添加签名或印章"); return@Button }
                if (pageCount == 0) { onError("PDF 无页面"); return@Button }
                if (pdfPtW <= 0f || pdfPtH <= 0f) { onError("页面尺寸读取失败，请稍后重试"); return@Button }
                val hasSign = marks.any { it.source == MarkSource.SIGN }
                val srcFile = File(context.cacheDir, "seal_src_${System.currentTimeMillis()}.pdf").apply { writeBytes(pdfBytes) }
                val suffix = if (hasSign) "_签名.pdf" else "_盖章.pdf"
                val outName2 = (FileUtils.baseName(fileName).ifBlank { "文档" }) + suffix
                val snapshot = marks.toList()
                onBusy(true)
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val out = File(context.cacheDir, "seal_out_${System.currentTimeMillis()}.pdf")
                            try {
                                val allPages = (0 until pageCount).toList()
                                val items = snapshot.mapNotNull { mark ->
                                    // 重建导出位图（矢量按目标 pt 高分辨率重绘 + 透明度预乘 + 旋转裁剪）
                                    val wPt = PdfCoordinateUtils.screenSizeToPdfPt(mark.widthPx, viewW, pdfPtW)
                                    val raw: Bitmap? = if (mark.source == MarkSource.SIGN && mark.vector != null) {
                                        val targetPx = (wPt * SignatureRender.RASTER_SCALE).toInt().coerceAtLeast(120)
                                        SignatureRender.render(mark.vector, targetPx, mark.strokeMultiplier)
                                    } else BitmapFactory.decodeFile(mark.path)
                                    if (raw == null) return@mapNotNull null
                                    val hPt = if (mark.source == MarkSource.SIGN)
                                        wPt * raw.height.toFloat() / raw.width.coerceAtLeast(1)
                                    else wPt
                                    val alphaBmp = SignatureBitmap.withAlpha(raw, mark.alpha)
                                    // 【取消签名旋转】签名恒不旋转；仅印章按 rotation 旋转裁剪。
                                    val effRot = mark.effectiveRotation
                                    val rotated = if (effRot % 360f == 0f) alphaBmp
                                        else SignatureBitmap.rotateAndTrim(alphaBmp, effRot)
                                    val drawW = if (rotated === alphaBmp) wPt
                                        else wPt * rotated.width.toFloat() / alphaBmp.width.coerceAtLeast(1)
                                    val drawH = if (rotated === alphaBmp) hPt
                                        else hPt * rotated.height.toFloat() / alphaBmp.height.coerceAtLeast(1)
                                    val (cxPt, cyPt) = PdfCoordinateUtils.screenToPdfPointNormalized(
                                        mark.centerX, mark.centerY, viewW, viewH, pdfPtW, pdfPtH
                                    )
                                    PdfSeal.MultiMarkItem(
                                        bitmap = rotated,
                                        pages = if (mark.applyAllPages) allPages else listOf(currentPage),
                                        centerXPt = cxPt, centerYPt = cyPt,
                                        widthPt = drawW, heightPt = drawH,
                                        alpha = 1f, underText = mark.underText
                                    )
                                }
                                PdfSeal.sealPdfWithMultiMarks(srcFile, out, items)
                                val sf = FileUtils.saveToDownloads(context, outName2, out, FileUtils.PDF_MIME)
                                sf to outName2
                            } finally {
                                runCatching { srcFile.delete() }
                                runCatching { out.delete() }
                            }
                        }
                    }
                    if (result.isSuccess) {
                        onBusy(false)
                        snackbar.showSnackbar("✓ 已保存：${result.getOrThrow().second}")
                    } else {
                        onBusy(false)
                        onError(friendlyError(result.exceptionOrNull()!!))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(if (oneScreen) 44.dp else UI_PRIMARY_BUTTON_HEIGHT),
            shape = UI_BTN_RADIUS
        ) {
            Icon(Icons.Default.GppGood, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("签名/盖章并导出（${marks.size} 个标记）", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}


@Composable
private fun PagePreview(
    position: PdfPageNum.Position,
    colorPreset: PdfPageNum.ColorPreset,
    prefix: String
) {
    val dotColor = Color(colorPreset.r, colorPreset.g, colorPreset.b)
    val align = when (position) {
        PdfPageNum.Position.TOP_LEFT -> Alignment.TopStart
        PdfPageNum.Position.TOP_CENTER -> Alignment.TopCenter
        PdfPageNum.Position.TOP_RIGHT -> Alignment.TopEnd
        PdfPageNum.Position.BOTTOM_LEFT -> Alignment.BottomStart
        PdfPageNum.Position.BOTTOM_CENTER -> Alignment.BottomCenter
        PdfPageNum.Position.BOTTOM_RIGHT -> Alignment.BottomEnd
    }
    Box(
        Modifier
            .width(96.dp)
            .height(132.dp)
            .background(Color.White, UI_RADIUS_SM)
            .border(1.dp, BrandTokens.Hairline, UI_RADIUS_SM)
            .padding(8.dp)
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(5) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction = if (it == 4) 0.6f else 0.85f)
                        .height(4.dp)
                        .background(BrandTokens.SubtleGray, UI_RADIUS_SM)
                )
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = align) {
            Surface(color = dotColor, shape = UI_RADIUS_SM) {
                Text(
                    "${prefix.ifBlank { "" }}1",
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/** 签名库：选择已保存的签名，或删除不再用的签名。 */
@Composable
private fun SignatureLibraryDialog(
    items: List<SignatureStore.Info>,
    onSelect: (SignatureStore.Info) -> Unit,
    onDelete: (SignatureStore.Info) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = UI_RADIUS_LG, color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.92f)) {
            Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("签名库", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                if (items.isEmpty()) {
                    Text("还没有保存的签名。先点「手写新签名」写一笔，会自动保存到签名库。",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items.forEach { info ->
                            ElevatedCard(shape = UI_RADIUS_MD) {
                                Row(
                                    Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SignatureStore.load(info.path)?.asImageBitmap()?.let { bmp ->
                                        Image(
                                            bitmap = bmp, contentDescription = "签名缩略图",
                                            modifier = Modifier
                                                .widthIn(max = 120.dp)
                                                .height(44.dp)
                                                .background(Color.White, UI_RADIUS_SM)
                                                .border(1.dp, BrandTokens.Hairline, UI_RADIUS_SM)
                                                .padding(4.dp)
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(info.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text("${info.width}×${info.height}px", fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick = { onSelect(info) }) { Text("选用") }
                                    IconButton(onClick = { onDelete(info) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除签名")
                                    }
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun StepTitle(step: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(50), modifier = Modifier.size(20.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("$step", color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
    }
}
