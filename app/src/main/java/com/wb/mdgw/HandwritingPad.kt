package com.wb.mdgw

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private data class InkColor(val label: String, val color: Color)

private val INK_COLORS = listOf(
    InkColor("黑", Color(0xFF111111)),
    InkColor("蓝", Color(0xFF1A56C4)),
    InkColor("红", Color(0xFFB3261E))
)

/** 笔宽快捷档位：与滑杆共用同一 strokeWidth 状态。 */
private val WIDTH_PRESETS = listOf(
    "细" to 4f,
    "中" to 9f,
    "粗" to 16f
)

private class SignatureStroke(val color: Color, val width: Float) {
    val path = Path()
    val points = mutableListOf<Offset>() // 原始触点，用于构造矢量签名
    private var last: Offset? = null

    fun add(point: Offset) {
        points.add(point)
        val previous = last
        if (previous == null) {
            path.moveTo(point.x, point.y)
            last = point
            return
        }
        val mid = Offset((previous.x + point.x) / 2f, (previous.y + point.y) / 2f)
        path.quadraticBezierTo(previous.x, previous.y, mid.x, mid.y)
        last = point
    }

    fun finish() {
        last?.let { path.lineTo(it.x, it.y) }
        last = null
    }
}

/**
 * 全屏手写签名板。输出透明 PNG，自动裁掉四周空白。
 * 只在 Dialog 内部保存笔迹，点「完成」才交给调用方落盘。
 */
@Composable
fun HandwritingPadDialog(
    onDismiss: () -> Unit,
    onDone: (Bitmap, SignatureVector, String) -> Unit
) {
    var name by remember { mutableStateOf("我的签名") }
    var inkIndex by remember { mutableIntStateOf(0) }
    var strokeWidth by remember { mutableFloatStateOf(7f) }
    val strokes = remember { mutableStateListOf<SignatureStroke>() }
    // Path 是可变对象，修改它不会触发重组；用版本号强制 Canvas 重绘。
    var version by remember { mutableIntStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("手写签名", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("笔色", fontSize = 13.sp)
                    INK_COLORS.forEachIndexed { i, ink ->
                        FilterChip(
                            selected = inkIndex == i,
                            onClick = { inkIndex = i },
                            label = { Text(ink.label) }
                        )
                    }
                }
                // 笔宽：快捷档位 + 滑杆精细调节 + 实时预览线
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("粗细", fontSize = 13.sp)
                    WIDTH_PRESETS.forEach { (label, w) ->
                        FilterChip(
                            selected = (strokeWidth - w).let { kotlin.math.abs(it) < 0.5f },
                            onClick = { strokeWidth = w },
                            label = { Text(label) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("${strokeWidth.toInt()} px", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Slider(
                        value = strokeWidth,
                        onValueChange = { strokeWidth = it },
                        valueRange = 3f..18f,
                        modifier = Modifier.weight(1f)
                    )
                    // 实时笔迹粗细预览线
                    Canvas(modifier = Modifier.size(width = 56.dp, height = 28.dp)) {
                        drawLine(
                            color = INK_COLORS[inkIndex].color,
                            start = Offset(4f, size.height / 2f),
                            end = Offset(size.width - 4f, size.height / 2f),
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round
                        )
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(inkIndex, strokeWidth) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    strokes.add(SignatureStroke(INK_COLORS[inkIndex].color, strokeWidth))
                                    strokes.last().add(offset)
                                    version++
                                },
                                onDrag = { change, _ ->
                                    strokes.lastOrNull()?.add(change.position)
                                    version++
                                },
                                onDragEnd = { strokes.lastOrNull()?.finish(); version++ },
                                onDragCancel = { strokes.lastOrNull()?.finish(); version++ }
                            )
                        }
                        .onSizeChanged { canvasSize = it }
                ) {
                    val w = constraints.maxWidth.toFloat()
                    val h = constraints.maxHeight.toFloat()
                    key(version) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // 辅助线只在屏幕上显示，不写进导出的 PNG。
                            val guide = Color(0xFFE8E2D5)
                            drawLine(guide, Offset(0f, h * 0.72f), Offset(w, h * 0.72f), strokeWidth = 1f)
                            drawLine(guide, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = 1f)
                            strokes.forEach { s ->
                                drawPath(
                                    path = s.path,
                                    color = s.color,
                                    style = Stroke(width = s.width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                        }
                    }
                    if (strokes.isEmpty()) {
                        Text(
                            "在此处手写签名",
                            color = Color(0xFFB0A99B),
                            fontSize = 16.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { if (strokes.isNotEmpty()) { strokes.removeAt(strokes.lastIndex); version++ } },
                        modifier = Modifier.weight(1f)
                    ) { Text("撤销一笔") }
                    OutlinedButton(
                        onClick = { strokes.clear(); version++ },
                        modifier = Modifier.weight(1f)
                    ) { Text("清空") }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("签名名称（用于签名库）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            if (strokes.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) {
                                onDismiss()
                                return@Button
                            }
                            val bmp = Bitmap.createBitmap(
                                canvasSize.width, canvasSize.height, Bitmap.Config.ARGB_8888
                            )
                            val cv = android.graphics.Canvas(bmp)
                            strokes.forEach { s ->
                                val paint = android.graphics.Paint().apply {
                                    isAntiAlias = true
                                    style = android.graphics.Paint.Style.STROKE
                                    color = s.color.toArgb()
                                    strokeWidth = s.width
                                    strokeCap = android.graphics.Paint.Cap.ROUND
                                    strokeJoin = android.graphics.Paint.Join.ROUND
                                }
                                cv.drawPath(s.path.asAndroidPath(), paint)
                            }
                            // 计算紧包围盒（用于矢量归一化）
                            val pixels = IntArray(bmp.width * bmp.height)
                            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                            val bounds = SignatureGeometry.trimBounds(pixels, bmp.width, bmp.height)
                            if (bounds != null) {
                                val raw = strokes.map { s ->
                                    SignatureVector.Companion.RawStroke(
                                        s.color.toArgb(), s.width,
                                        s.points.map { it.x to it.y }
                                    )
                                }
                                val vector = SignatureVector.fromStrokes(raw, bounds)
                                if (vector != null) {
                                    // 兜底 PNG：用矢量按默认倍率渲染，保证缩略图/旧路径与矢量一致
                                    val previewW = bounds.width.coerceAtMost(600)
                                    val preview = SignatureRender.render(vector, previewW, 1.8f)
                                        ?: SignatureBitmap.trim(bmp)
                                    if (preview != null) onDone(preview, vector, name)
                                }
                            }
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("完成并保存")
                    }
                }
            }
        }
    }
}
