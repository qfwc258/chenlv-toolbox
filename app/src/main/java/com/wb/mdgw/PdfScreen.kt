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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
private enum class MarkSource { SEAL, SIGN }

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
    var splitRule by remember { mutableStateOf("") }
    val splitNames = remember { mutableStateListOf<String>() }
    var splitSuffix by remember { mutableStateOf("") } // 统一后缀：追加到每份产物文件名末尾，切换文件不清空
    var splitResults by remember { mutableStateOf<List<Pair<String, FileUtils.SavedFile>>>(emptyList()) }
    var splitTotalPages by remember { mutableStateOf(0) }

    // 拆分后对每份输出加页码
    var splitAddPageNum by remember { mutableStateOf(false) }
    var splitNumStartAt by remember { mutableStateOf(1) } // 编号方式：每份从1开始 / 全局连续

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

    /** 提取证据：按片段拆分并逐份保存为「证据N-名称[-后缀].pdf」。 */
    fun executeSplit(segments: List<PdfEvidenceExtract.Segment>, names: List<String>, suffix: String) {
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
                        val name = PdfEvidenceExtract.outputName(i, names.getOrElse(i) { "" }, suffix)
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
                            PdfTab.SEAL -> "正在处理签名/盖章…"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)
    ) {
        // ---------- 功能页签 ----------
        SegmentedTabs(
            items = listOf(
                "拆分" to Icons.Default.ContentCut,
                "合并" to Icons.Default.MergeType,
                "加页码" to Icons.Default.Subject,
                "签名/盖章" to Icons.Default.GppGood
            ),
            selectedIndex = tab.ordinal,
            onSelect = { tab = PdfTab.values()[it] },
            modifier = Modifier.fillMaxWidth()
        )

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
                    onBusy = { busy = it }, onError = {
                        errorMessage = it
                        showErrorDialog = true
                    }
                )
                PdfTab.SPLIT -> SplitSection(
                    rule = splitRule, onRule = { splitRule = it },
                    names = splitNames,
                    suffix = splitSuffix, onSuffix = { splitSuffix = it },
                    totalPages = splitTotalPages,
                    onTotalPages = { splitTotalPages = it },
                    pdfBytes = pdfBytes!!,
                    busy = busy,
                    addPageNum = splitAddPageNum, onAddPageNum = { splitAddPageNum = it },
                    numStartAt = splitNumStartAt, onNumStartAt = { splitNumStartAt = it },
                    onExtract = { segments -> executeSplit(segments, splitNames.toList(), splitSuffix) },
                    onError = { errorMessage = it; showErrorDialog = true }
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
                    Text("• 拆分：按页号一次拆成多份独立 PDF，命名为「证据1-名称[-后缀]」等\n• 合并：多份 PDF 按顺序合成一份，可选加页码", fontSize = 14.sp)
                    Text("• 纯本地处理，文件不上传任何服务器", fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("暂不支持已加密（设密码）的 PDF。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    names: MutableList<String>,
    suffix: String, onSuffix: (String) -> Unit,
    totalPages: Int, onTotalPages: (Int) -> Unit,
    pdfBytes: ByteArray,
    busy: Boolean,
    addPageNum: Boolean, onAddPageNum: (Boolean) -> Unit,
    numStartAt: Int, onNumStartAt: (Int) -> Unit,
    onExtract: (List<PdfEvidenceExtract.Segment>) -> Unit,
    onError: (String) -> Unit
) {
    // 读取原 PDF 页数（仅一次；失败时保持 0，校验时会提示）。大文件解析较重，放 IO 线程。
    LaunchedEffect(pdfBytes) {
        val n = withContext(Dispatchers.IO) {
            runCatching { PdfEvidenceExtract.pageCount(pdfBytes) }.getOrDefault(0)
        }
        onTotalPages(n)
    }

    val parsed = remember(rule) { PdfEvidenceExtract.parse(rule) }
    val segments = parsed.segments

    // 名称列表随片段数量自动增减：保留已输入前缀，避免改规则时全部清空
    LaunchedEffect(segments.size) {
        while (names.size > segments.size) names.removeAt(names.size - 1)
        while (names.size < segments.size) names.add("")
    }

    // 规则为空时不提前报错，避免用户还没输入就看到红字
    val rangeError = if (rule.isBlank()) null else parsed.error
    val boundsError = remember(segments, totalPages) {
        if (totalPages > 0 && segments.isNotEmpty()) PdfEvidenceExtract.validate(segments, totalPages) else null
    }

    ElevatedCard(shape = UI_RADIUS_LG) {
        Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
            StepTitle(2, "页号规则")
            Text(
                "用英文逗号分隔多段：单页写「1」，区间写「2-3」。例如 1,2-3,4-15,16-18,19",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = rule,
                onValueChange = { onRule(it) },
                label = { Text("页号（如 1,2-3,4-15）") },
                placeholder = { Text("1,2-3,4-15,16-18,19") },
                singleLine = true,
                isError = rangeError != null || boundsError != null,
                modifier = Modifier.fillMaxWidth()
            )
            if (totalPages > 0) {
                Text("本 PDF 共 $totalPages 页", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                rangeError != null -> Text(rangeError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                boundsError != null -> Text(boundsError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                segments.isNotEmpty() -> Text(
                    "共 ${segments.size} 段：${segments.joinToString("，") { it.toString() }}",
                    fontSize = 12.sp, color = BrandTokens.StatusSuccess
                )
            }
        }
    }

    if (segments.isNotEmpty()) {
        ElevatedCard(shape = UI_RADIUS_LG) {
            Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                StepTitle(3, "自定义名称")
                Text(
                    "每段对应一份产物，文件名自动加「证据N-」前缀；留空则仅用「证据N」。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = suffix,
                    onValueChange = onSuffix,
                    label = { Text("统一后缀（可选）") },
                    placeholder = { Text("如 张三，追加到所有文件名末尾") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "填写后追加「-后缀」，如 证据1-合同首页-张三.pdf；留空则不追加。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                segments.forEachIndexed { i, seg ->
                    OutlinedTextField(
                        value = names.getOrElse(i) { "" },
                        onValueChange = { v -> if (i < names.size) names[i] = v },
                        label = { Text("证据 ${i + 1}（第 $seg 页）") },
                        placeholder = { Text("名称，如 合同首页") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 可选：拆分后为每份产物加页码
        ElevatedCard(shape = UI_RADIUS_LG) {
            Column(Modifier.padding(UI_SPACE_MD), verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                StepTitle(4, "加页码（可选）")
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onAddPageNum(!addPageNum) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = addPageNum, onCheckedChange = { onAddPageNum(it) })
                    Text("为每份拆分产物添加页码")
                }
                if (addPageNum) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = numStartAt == 1,
                            onClick = { onNumStartAt(1) },
                            label = { Text("全局连续编号") }
                        )
                        FilterChip(
                            selected = numStartAt == 0,
                            onClick = { onNumStartAt(0) },
                            label = { Text("每份从第 1 页重新编号") }
                        )
                    }
                    Text(
                        if (numStartAt == 1) "按整份原 PDF 顺序编号（如证据2 首页延续证据1 末页页码）"
                        else "每份产物页码独立从 1 开始",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    Button(
        onClick = {
            when {
                rangeError != null -> onError(rangeError)
                boundsError != null -> onError(boundsError)
                segments.isEmpty() -> onError("请先输入页号规则")
                else -> onExtract(segments)
            }
        },
        enabled = !busy && segments.isNotEmpty() && rangeError == null && boundsError == null,
        modifier = Modifier.fillMaxWidth().height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(UI_SPACE_CARD))
            Text("拆分中…")
        } else {
            Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("拆分并保存 ${segments.size} 份", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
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
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SealSection(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    density: androidx.compose.ui.unit.Density,
    pdfBytes: ByteArray,
    fileName: String,
    snackbar: SnackbarHostState,
    onBusy: (Boolean) -> Unit,
    onError: (String) -> Unit
) {
    // 预览 PDF 渲染器：把 pdfBytes 落盘后用原生 PdfRenderer 打开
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
    // PDFBox 文档句柄：整段盖章流程复用同一份（此前每翻一页都 PDDocument.load(全量 bytes)，
    // 大文件上等同于反复整包解析，既慢又推高峰值内存）。离开页面时统一关闭。
    val pdDocument = remember(pdfBytes) {
        runCatching { PDDocument.load(pdfBytes) }.getOrNull()
    }
    DisposableEffect(pdDocument) {
        onDispose { runCatching { pdDocument?.close() } }
    }
    val renderer = rendererPair.first
    val pageCount = renderer.pageCount

    var currentPage by remember { mutableStateOf(0) }
    if (currentPage >= pageCount && pageCount > 0) currentPage = pageCount - 1

    // 预览定位是否已完成；换图/换签名后要重新按新宽高比初始化
    var initialized by remember { mutableStateOf(false) }

    // 印章图片：选择 PNG → 复制私有目录 → 解码预览
    var sealPath by remember { mutableStateOf<String?>(null) }
    var sealBitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val sealPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            runCatching {
                context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val name = FileUtils.displayName(context, it)
                val dir = File(context.filesDir, "seals").apply { mkdirs() }
                val safe = (name.ifBlank { "seal" }).replace(Regex("[^\\w.\\-]"), "_")
                val dst = File(dir, "seal_${System.currentTimeMillis()}_$safe")
                dst.writeBytes(FileUtils.readBytes(context, it))
                val bmp = BitmapFactory.decodeFile(dst.absolutePath)
                if (bmp == null) throw IllegalStateException("无法解码该图片，请选择透明 PNG 印章")
                sealPath = dst.absolutePath
                sealBitmap = bmp.asImageBitmap()
                initialized = false
            }.onFailure {
                onError(friendlyError(it))
            }
        }
    }

    // 预设 / 自定义尺寸（厘米）
    var selectedPreset by remember { mutableStateOf<SizeUtils.Preset?>(SizeUtils.Preset.COMPANY) }
    var customCm by remember { mutableStateOf("4") }

    // 透明度
    var alpha by remember { mutableStateOf(0.8f) }

    // 旋转角度（度，0~360，顺时针）
    var sealRotation by remember { mutableStateOf(0f) }

    // 印章层级：false=覆盖(最上层，图像型/扫描件PDF必须，否则章被扫描图盖住看不到)
    //          true=衬底(文字下方，仅文字型PDF有效，让字透出)
    var sealUnderText by remember { mutableStateOf(false) }

    // 印章/签名在预览视图内的位置（文档坐标px）与边长（px）
    var sealCenterX by remember { mutableStateOf(0f) }
    var sealCenterY by remember { mutableStateOf(0f) }
    var sealScreenSize by remember { mutableStateOf(0f) }
    var selected by remember { mutableStateOf(false) } // 签名是否被选中（显示控制点/旋转手柄）

    // ---------- 手写签名专有状态 ----------
    var source by remember { mutableStateOf(MarkSource.SEAL) }
    var showPad by remember { mutableStateOf(false) }
    var signatures by remember { mutableStateOf(SignatureStore.list(context)) }
    var applyAllPages by remember { mutableStateOf(false) }
    var strokeMultiplier by remember { mutableStateOf(1.8f) } // 笔画粗细倍率：默认 1.8，明显加粗
    var currentVector by remember { mutableStateOf<SignatureVector?>(null) } // 当前选中的矢量签名
    var currentInfo by remember { mutableStateOf<SignatureStore.Info?>(null) }
    var settingsExpanded by remember { mutableStateOf(false) } // 设置面板折叠
    var showAddMenu by remember { mutableStateOf(false) } // +添加 来源弹窗
    var scanSignPath by remember { mutableStateOf<String?>(null) } // 相机拍照临时文件

    /** 依据当前来源与倍率，重建用于预览的签名位图（矢量走重绘，旧PNG走缩放） */
    fun rebuildMarkBitmap(resetPosition: Boolean = false) {
        val vec = currentVector
        val base: Bitmap? = when {
            source == MarkSource.SIGN && vec != null -> {
                // 矢量渲染分辨率固定（显示大小由 sealScreenSize 控制），与 PDF 页宽无关
                SignatureRender.render(vec, 800, strokeMultiplier)
            }
            else -> sealPath?.let { BitmapFactory.decodeFile(it) }
        }
        if (base != null) {
            sealBitmap = base.asImageBitmap()
            if (resetPosition) initialized = false
        }
    }

    fun loadSignature(info: SignatureStore.Info) {
        val vec = SignatureStore.loadVector(info)
        currentVector = vec
        currentInfo = info
        sealPath = info.path
        source = MarkSource.SIGN
        selected = true
        rebuildMarkBitmap(resetPosition = true)
    }

    /** 移除预览中的签名/印章（只清当前预览状态，不动签名库里的记录） */
    fun clearMark() {
        sealPath = null
        sealBitmap = null
        currentVector = null
        currentInfo = null
        selected = false
        initialized = false
        sealRotation = 0f
    }

    // 相册导入签名：选图 → 去白底 → 存为签名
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
                loadSignature(info)
            }.onFailure { e -> onError(friendlyError(e)) }
        }
    }

    // 扫描（拍照）导入签名：相机拍白底签名 → 去白底 → 存为签名
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = scanSignPath
        if (ok && path != null) {
            runCatching {
                val raw = BitmapFactory.decodeFile(path)
                    ?: throw IllegalStateException("拍照失败，请重试")
                val clean = SignatureImport.fromBitmap(raw)
                    ?: throw IllegalStateException("没识别出笔迹，请在白纸上签名后再拍")
                val info = SignatureStore.save(context, clean, "扫描签名")
                signatures = SignatureStore.list(context)
                showAddMenu = false
                loadSignature(info)
            }.onFailure { e -> onError(friendlyError(e)) }
        }
        runCatching { path?.let { File(it).delete() } }
        scanSignPath = null
    }

    // 文档视图缩放/平移（仅影响查看，不改变签名 PDF 坐标）
    var docScale by remember { mutableStateOf(1f) }
    var docOffsetX by remember { mutableStateOf(0f) }
    var docOffsetY by remember { mutableStateOf(0f) }

    // 当前预览页位图
    var previewBmp by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var pdfPageW by remember { mutableStateOf(0f) }
    var pdfPageH by remember { mutableStateOf(0f) }
    // 当前页真实 PDF pt 尺寸（MediaBox），用于导出坐标换算与实时坐标反馈。
    // 注意：上面的 pdfPageW/H 来自 PdfRenderer 渲染像素（随设备 density 放大、≠ PDF pt），
    // 不能直接当作 PDF 用户空间坐标传给底层盖章，否则 density≠1 时印章会被推到页面外。
    var pdfPtW by remember { mutableStateOf(0f) }
    var pdfPtH by remember { mutableStateOf(0f) }
    // 预览视图实际像素尺寸（供导出时屏幕坐标→PDF坐标换算，跨 BoxWithConstraints 作用域）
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
        // 读取当前页真实 PDF pt 尺寸（MediaBox）供导出坐标换算与实时反馈。
        // pdfPageW/H 来自 PdfRenderer 渲染像素（与设备 density 相关、不等于 PDF pt），
        // 不能直接作为 PDF 用户空间坐标传给底层盖章，否则 density≠1 时印章会被推到页面外。
        pdDocument?.let { doc ->
            runCatching {
                val mb = doc.getPage(currentPage).mediaBox
                pdfPtW = mb.width
                pdfPtH = mb.height
            }
        }
    }

    // 由尺寸来源计算厘米值
    val sealCm: Float = selectedPreset?.cm ?: (customCm.toFloatOrNull() ?: 4f)
    // 签名是长方形，按宽度设定；高度由 PNG 宽高比自动推导。
    var signPreset by remember { mutableStateOf<SizeUtils.SignaturePreset?>(SizeUtils.SignaturePreset.MEDIUM) }
    var customSignCm by remember { mutableStateOf("4.5") }
    val signWidthCm: Float = signPreset?.cm ?: (customSignCm.toFloatOrNull() ?: 4.5f)
    val markCm: Float = if (source == MarkSource.SIGN) signWidthCm else sealCm

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ===== 页码条 =====
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("第", fontSize = 14.sp)
            IconButton(onClick = { if (currentPage > 0) currentPage-- }, enabled = currentPage > 0) {
                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "上一页")
            }
            Text("${currentPage + 1}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("/ 共 $pageCount 页", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { if (currentPage < pageCount - 1) currentPage++ }, enabled = currentPage < pageCount - 1) {
                Icon(Icons.Default.KeyboardArrowRight, contentDescription = "下一页")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { docScale = 1f; docOffsetX = 0f; docOffsetY = 0f }) { Text("重置视图") }
        }

        // ===== 预览区：文档可缩放，签名可拖动/缩放/旋转（命中区分手势）=====
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val vw = constraints.maxWidth.toFloat()
            val ratio = if (pdfPageW > 0f) pdfPageH / pdfPageW else 1.414f
            val vh = vw * ratio
            viewW = vw
            viewH = vh

            val bitmapAspect = (sealBitmap?.width?.toFloat() ?: 1f) /
                (sealBitmap?.height?.toFloat() ?: 1f).coerceAtLeast(1f)

            LaunchedEffect(viewW, viewH, sealBitmap, pdfPageW) {
                if (!initialized && viewW > 0 && sealBitmap != null && pdfPageW > 0f) {
                    sealCenterX = viewW / 2f
                    sealCenterY = viewH / 2f
                    sealScreenSize = SizeUtils.cmToPt(markCm) * (vw / pdfPageW)
                    initialized = true
                }
            }
            val targetPx = if (pdfPageW > 0f) SizeUtils.cmToPt(markCm) * (vw / pdfPageW) else 0f
            LaunchedEffect(targetPx) { if (initialized && targetPx > 0f) sealScreenSize = targetPx }

            val widthPx = sealScreenSize
            val heightPx = if (source == MarkSource.SIGN) widthPx / bitmapAspect else widthPx
            val minPt = if (source == MarkSource.SIGN) SizeUtils.MIN_SIGN_PT else SizeUtils.MIN_SEAL_PT
            val maxPt = if (source == MarkSource.SIGN) SizeUtils.MAX_SIGN_PT else SizeUtils.MAX_SEAL_PT
            val scaleMin = minPt * (vw / pdfPageW.coerceAtLeast(1f))
            val scaleMax = maxPt * (vw / pdfPageW.coerceAtLeast(1f))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { vh.toDp() })
                    .background(Color.White, UI_RADIUS_SM)
                    .border(1.dp, BrandTokens.Hairline, UI_RADIUS_SM)
                    .clip(UI_RADIUS_SM)
            ) {
                // 统一手势层：命中签名则操作签名，否则操作文档视图
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(sealBitmap, selected, docScale) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val docX = (centroid.x - vw / 2f - docOffsetX) / docScale + vw / 2f
                                val docY = (centroid.y - vh / 2f - docOffsetY) / docScale + vh / 2f
                                val hitSeal = sealBitmap != null && initialized &&
                                    kotlin.math.abs(docX - sealCenterX) <= widthPx / 2f + 12f &&
                                    kotlin.math.abs(docY - sealCenterY) <= heightPx / 2f + 12f
                                if (hitSeal) {
                                    selected = true
                                    sealCenterX += pan.x / docScale
                                    sealCenterY += pan.y / docScale
                                    val next = (sealScreenSize * zoom).coerceIn(scaleMin, scaleMax)
                                    sealScreenSize = next
                                } else {
                                    selected = false
                                    docOffsetX += pan.x
                                    docOffsetY += pan.y
                                    docScale = (docScale * zoom).coerceIn(0.5f, 5f)
                                }
                            }
                        }
                )
                // 文档 + 签名整体应用视图缩放/平移
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = docScale
                            scaleY = docScale
                            translationX = docOffsetX
                            translationY = docOffsetY
                        }
                ) {
                    previewBmp?.let {
                        Image(bitmap = it, contentDescription = "PDF 页面预览", modifier = Modifier.fillMaxSize())
                    }
                    if (sealBitmap != null && initialized) {
                        // 签名/印章本体：单指拖动 + 双指缩放（命中判断后在手势里区分）
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (sealCenterX - widthPx / 2f).roundToInt(),
                                        (sealCenterY - heightPx / 2f).roundToInt()
                                    )
                                }
                                .then(
                                    if (widthPx > 0f) Modifier.requiredSize(
                                        with(density) { widthPx.toDp() },
                                        with(density) { heightPx.toDp() }
                                    ) else Modifier
                                )
                                .border(
                                    if (selected) 1.dp else 0.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(2.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = sealBitmap!!,
                                contentDescription = "标记位置预览",
                                modifier = Modifier.fillMaxSize().rotate(sealRotation)
                            )
                            if (selected) {
                                // 删除按钮：左上角圆形❌，点一下移除预览中的签名/印章
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .offset(x = (-10).dp, y = (-10).dp)
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.error)
                                        .border(2.dp, Color.White, RoundedCornerShape(50))
                                        .clickable {
                                            clearMark()
                                            scope.launch { snackbar.showSnackbar("已移除预览中的签名/印章") }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "移除预览中的签名",
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                // 旋转手柄：右下角小圆点，拖动旋转（不随本体旋转）
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .offset(x = 10.dp, y = 10.dp)
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(2.dp, Color.White, RoundedCornerShape(50))
                                        .pointerInput(sealCenterX, sealCenterY) {
                                            var startAngle = 0f
                                            var startRotation = 0f
                                            detectDragGestures(
                                                onDragStart = { pos ->
                                                    startAngle = SignatureRender.angleDeg(
                                                        widthPx / 2f, heightPx / 2f, pos.x, pos.y
                                                    )
                                                    startRotation = sealRotation
                                                },
                                                onDrag = { change, _ ->
                                                    val ang = SignatureRender.angleDeg(
                                                        widthPx / 2f, heightPx / 2f,
                                                        change.position.x, change.position.y
                                                    )
                                                    sealRotation = (startRotation + ang - startAngle)
                                                        .coerceIn(0f, 360f)
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.RotateRight,
                                        contentDescription = "旋转签名",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

            }

            if (initialized && pdfPtW > 0f && pdfPtH > 0f) {
                val (pdfCx, pdfCy) = PdfCoordinateUtils.screenToPdfPointNormalized(
                    sealCenterX, sealCenterY, vw, vh, pdfPtW, pdfPtH
                )
                val pdfW = PdfCoordinateUtils.screenSizeToPdfPt(widthPx, vw, pdfPtW)
                val kind = if (source == MarkSource.SIGN) "签名" else "印章"
                Text(
                    "$kind 中心：(${"%.1f".format(pdfCx)}, ${"%.1f".format(pdfCy)}) pt · 宽 ${"%.1f".format(pdfW)} pt · 文档 ${"%.0f".format(docScale * 100)}%",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ===== 底部工具条（扁平化，参照汉王扫描仪）=====
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 第一行：签名/印章 tab + 齿轮设置 + 圆形对勾确认
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(MarkSource.SIGN to "签名", MarkSource.SEAL to "印章").forEach { (src, label) ->
                    val isSel = source == src
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                source = src
                                currentVector = null
                                currentInfo = null
                                sealPath = null
                                sealBitmap = null
                                selected = false
                                initialized = false
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            label, fontSize = 15.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                        Box(
                            Modifier.fillMaxWidth().height(2.dp).background(
                                if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                RoundedCornerShape(2.dp)
                            )
                        )
                    }
                }
                IconButton(onClick = { settingsExpanded = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "设置", tint = MaterialTheme.colorScheme.primary)
                }
                FilledIconButton(
                    onClick = {
                        if (sealBitmap == null) {
                            onError(if (source == MarkSource.SIGN) "请先添加或选择签名" else "请先选择印章图片")
                        } else {
                            rebuildMarkBitmap(); selected = true
                            scope.launch { snackbar.showSnackbar("已确认，向下滚动导出") }
                        }
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Default.Check, contentDescription = "确认签名/印章")
                }
            }

            // 第二行：+添加 + 横排签名笔迹（右上角小❌删除）
            if (source == MarkSource.SIGN) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { showAddMenu = true }) {
                        Box(
                            Modifier.size(52.dp)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.Add, contentDescription = "添加签名", tint = Color.White) }
                        Text("添加", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    signatures.forEach { info ->
                        val isSel = currentInfo?.path == info.path
                        Box {
                            Column(horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable { loadSignature(info) }) {
                                SignatureStore.load(info.path)?.asImageBitmap()?.let { bmp ->
                                    Image(
                                        bitmap = bmp, contentDescription = info.name,
                                        modifier = Modifier.height(52.dp).widthIn(min = 60.dp, max = 150.dp)
                                            .background(Color.White, RoundedCornerShape(8.dp))
                                            .border(
                                                if (isSel) 2.dp else 1.dp,
                                                if (isSel) MaterialTheme.colorScheme.primary else BrandTokens.Hairline,
                                                RoundedCornerShape(8.dp)
                                            ).padding(4.dp)
                                    )
                                }
                                Text(info.name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            // 右上角小❌：删除已保存的签名
                            IconButton(
                                onClick = {
                                    SignatureStore.delete(info)
                                    if (sealPath == info.path) clearMark()
                                    signatures = SignatureStore.list(context)
                                    scope.launch { snackbar.showSnackbar("已删除签名：${info.name}") }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(24.dp)
                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.85f), RoundedCornerShape(50))
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "删除签名 ${info.name}",
                                    tint = Color.White, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            } else {
                Button(
                    onClick = { sealPicker.launch(arrayOf("image/png", "image/*")) },
                    modifier = Modifier.fillMaxWidth(), shape = UI_RADIUS_MD
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (sealPath == null) "选择印章 PNG" else "重新选择印章")
                }
            }
        }

        // ===== 设置面板（齿轮弹出的 ModalBottomSheet）=====
        if (settingsExpanded) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { settingsExpanded = false },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("设置", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { settingsExpanded = false }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭设置")
                        }
                    }
                    if (source == MarkSource.SEAL) {
                        Text("印章规格（直径/边长）", fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SizeUtils.Preset.values().forEach { p ->
                                FilterChip(
                                    selected = selectedPreset == p,
                                    onClick = { selectedPreset = p },
                                    label = { Text("${p.label} ${p.cm}cm") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = customCm,
                            onValueChange = { v -> customCm = v.filter { c -> c.isDigit() || c == '.' }; selectedPreset = null },
                            label = { Text("自定义边长（厘米）") }, singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("签名宽度（高度按笔迹比例自动计算）", fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SizeUtils.SignaturePreset.values().forEach { p ->
                                FilterChip(
                                    selected = signPreset == p,
                                    onClick = { signPreset = p },
                                    label = { Text("${p.label} ${p.cm}cm") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = customSignCm,
                            onValueChange = { v -> customSignCm = v.filter { c -> c.isDigit() || c == '.' }; signPreset = null },
                            label = { Text("自定义宽度（厘米）") }, singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("笔迹粗细：${"%.1f".format(strokeMultiplier)}x", fontWeight = FontWeight.Medium)
                        Slider(
                            value = strokeMultiplier,
                            onValueChange = { strokeMultiplier = it; rebuildMarkBitmap() },
                            valueRange = 0.8f..3f,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (currentVector == null) {
                            Text("当前为旧签名，重绘时才支持粗细倍率；手写新签名即可使用。",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("旋转：${sealRotation.toInt()}°", fontWeight = FontWeight.Medium)
                    Slider(value = sealRotation, onValueChange = { sealRotation = it }, valueRange = 0f..360f, modifier = Modifier.fillMaxWidth())
                    Text("透明度：${(alpha * 100).toInt()}%", fontWeight = FontWeight.Medium)
                    Slider(value = alpha, onValueChange = { alpha = it }, valueRange = 0.2f..1f, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("层级：", fontWeight = FontWeight.Medium)
                        FilterChip(selected = !sealUnderText, onClick = { sealUnderText = false }, label = { Text("覆盖（字上）") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(selected = sealUnderText, onClick = { sealUnderText = true }, label = { Text("衬底（字下）") })
                    }
                    Text("图像型 PDF（扫描件）请选「覆盖」，否则签名/印章被扫描图盖住看不到。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { applyAllPages = !applyAllPages }) {
                        Checkbox(checked = applyAllPages, onCheckedChange = { applyAllPages = it })
                        Text("应用到全部页")
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        // ===== +添加 来源弹窗 =====
        if (showAddMenu) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showAddMenu = false },
                title = { Text("添加签名") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            showPad = true; showAddMenu = false
                        }) { Text("添加手写签名", modifier = Modifier.fillMaxWidth()) }
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            // FileProvider 仅授权 cacheDir/shared/（见 res/xml/file_paths.xml）
                            val scanDir = File(context.cacheDir, "shared").apply { mkdirs() }
                            val photo = File(scanDir, "sign_scan_${System.currentTimeMillis()}.jpg")
                            runCatching {
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context, "${context.packageName}.fileprovider", photo
                                )
                                scanSignPath = photo.absolutePath
                                scanLauncher.launch(uri)
                                showAddMenu = false
                            }.onFailure { e -> onError(friendlyError(e)) }
                        }) { Text("扫描手写签名", modifier = Modifier.fillMaxWidth()) }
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
                onDismiss = { showPad = false },
                onDone = { bmp, vec, name ->
                    val info = SignatureStore.save(context, bmp, vec, name)
                    signatures = SignatureStore.list(context)
                    currentVector = vec
                    currentInfo = info
                    sealPath = info.path
                    source = MarkSource.SIGN
                    selected = true
                    rebuildMarkBitmap(resetPosition = true)
                }
            )
        }
        // ===== 导出 =====
        Button(
            onClick = {
                val isSign = source == MarkSource.SIGN
                if (sealPath == null) {
                    onError(if (isSign) "请先手写或从签名库选择签名" else "请先选择印章图片")
                    return@Button
                }
                if (pageCount == 0) { onError("PDF 无页面"); return@Button }
                if (pdfPtW <= 0f || pdfPtH <= 0f) { onError("页面尺寸读取失败，请稍后重试"); return@Button }
                val (pdfCx, pdfCy) = PdfCoordinateUtils.screenToPdfPointNormalized(
                    sealCenterX, sealCenterY, viewW, viewH, pdfPtW, pdfPtH
                )
                val pdfSize = SizeUtils.cmToPt(markCm)
                val pages = if (isSign && applyAllPages) (0 until pageCount).toList() else listOf(currentPage)
                val srcFile = File(context.cacheDir, "seal_src_${System.currentTimeMillis()}.pdf").apply { writeBytes(pdfBytes) }
                val suffix = if (isSign) "_签名.pdf" else "_盖章.pdf"
                val outName2 = (FileUtils.baseName(fileName).ifBlank { "文档" }) + suffix
                onBusy(true)
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val out = File(context.cacheDir, "seal_out_${System.currentTimeMillis()}.pdf")
                            try {
                                val vec = currentVector
                                val raw: Bitmap
                                val wPt: Float
                                val hPt: Float
                                if (isSign && vec != null) {
                                    // 矢量签名：按目标 pt 高分辨率重绘，笔宽随倍率放大
                                    val targetPx = (pdfSize * SignatureRender.RASTER_SCALE).toInt().coerceAtLeast(120)
                                    val rendered = SignatureRender.render(vec, targetPx, strokeMultiplier)
                                        ?: throw IllegalStateException("签名渲染失败")
                                    raw = rendered
                                    wPt = pdfSize
                                    hPt = pdfSize * rendered.height.toFloat() / rendered.width
                                } else {
                                    val decoded = BitmapFactory.decodeFile(sealPath!!)
                                        ?: throw IllegalStateException("图片丢失，请重新选择")
                                    raw = decoded
                                    wPt = pdfSize
                                    hPt = if (isSign) pdfSize * decoded.height.toFloat() / decoded.width else pdfSize
                                }
                                val alphaBmp = SignatureBitmap.withAlpha(raw, alpha)
                                val finalBmp = if (sealRotation % 360f == 0f) alphaBmp
                                    else SignatureBitmap.rotateAndTrim(alphaBmp, sealRotation)
                                val drawW = if (sealRotation % 360f == 0f) wPt else
                                    wPt * finalBmp.width.toFloat() / alphaBmp.width
                                val drawH = if (sealRotation % 360f == 0f) hPt else
                                    hPt * finalBmp.height.toFloat() / alphaBmp.height
                                PdfSeal.sealPdfWithMarks(
                                    srcPdf = srcFile, outPdf = out, pages = pages,
                                    pdfCenterX = pdfCx, pdfCenterY = pdfCy,
                                    widthPt = drawW, heightPt = drawH,
                                    alpha = 1f, bitmap = finalBmp,
                                    prepend = sealUnderText
                                )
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
                        snackbar.showSnackbar("✓ 已${if (isSign) "签名" else "盖章"}并保存：${result.getOrThrow().second}")
                    } else {
                        onBusy(false)
                        onError(friendlyError(result.exceptionOrNull()!!))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS
        ) {
            Icon(Icons.Default.GppGood, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("${if (source == MarkSource.SIGN) "签名" else "盖章"}并导出", fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
        Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(50), modifier = Modifier.size(22.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("$step", color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}
