package com.wb.mdgw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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

/** 笔宽快捷档位：与滑杆共用同一 strokeWidth 状态。默认「中」。 */
private val WIDTH_PRESETS = listOf(
    "细" to 4f,
    "中" to 9f,
    "粗" to 16f
)

/** 一条正在书写的笔画：原始点 + 时间戳 + 计算出的笔锋系数 */
private class SignatureStroke(val color: Color, val width: Float) {
    val points = mutableListOf<Offset>()
    val times = mutableListOf<Long>()
    var widths: List<Float> = emptyList()

    fun add(point: Offset, timeMs: Long) {
        points.add(point)
        times.add(timeMs)
    }

    /**
     * 按笔锋档实时重算每点宽度系数。书写过程中每次加点都调用，
     * 这样边写边能看到变细效果，而不是等抬笔后才「保持原样」。
     */
    fun finish(strength: BrushDynamics.Strength) {
        val samples = points.zip(times) { p, t -> BrushDynamics.Sample(p.x, p.y, t) }
        widths = BrushDynamics.widths(samples, strength)
    }

    fun widthAt(i: Int): Float = widths.getOrNull(i) ?: 1f
}

/**
 * 全屏手写签名板。输出透明 PNG + 矢量（含笔锋系数），自动裁掉四周空白。
 * 只在 Dialog 内部保存笔迹，点「完成」才交给调用方落盘。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HandwritingPadDialog(
    defaultBrush: BrushDynamics.Strength = BrushDynamics.Strength.NORMAL,
    onDismiss: () -> Unit,
    onDone: (Bitmap, SignatureVector, String) -> Unit
) {
    var name by remember { mutableStateOf("我的签名") }
    var inkIndex by remember { mutableIntStateOf(0) }
    var strokeWidth by remember { mutableFloatStateOf(9f) } // 默认「中」
    var brushStrength by remember { mutableStateOf(defaultBrush) }
    // 手势回调 lambda 不随重组更新：用 rememberUpdatedState 保证切换笔锋/笔宽/笔色档位后
    // 当前这一笔立刻用新值（pointerInput 用稳定 Unit key，避免换档位时中断正在书写的笔画）
    val brushStrengthState = rememberUpdatedState(brushStrength)
    val strokeWidthState = rememberUpdatedState(strokeWidth)
    val inkIndexState = rememberUpdatedState(inkIndex)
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
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("手写签名", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("笔色", fontSize = 13.sp)
                    INK_COLORS.forEachIndexed { i, ink ->
                        FilterChip(selected = inkIndex == i, onClick = { inkIndex = i }, label = { Text(ink.label) })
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
                    Slider(value = strokeWidth, onValueChange = { strokeWidth = it }, valueRange = 3f..24f,
                        modifier = Modifier.weight(1f))
                    Canvas(modifier = Modifier.size(width = 56.dp, height = 28.dp)) {
                        drawLine(
                            color = INK_COLORS[inkIndex].color,
                            start = Offset(4f, size.height / 2f),
                            end = Offset(size.width - 4f, size.height / 2f),
                            strokeWidth = strokeWidth, cap = StrokeCap.Round
                        )
                    }
                }
                // 笔锋档位：速度模拟粗细变化
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("笔锋", fontSize = 13.sp)
                    BrushDynamics.Strength.entries.forEach { st ->
                        FilterChip(
                            selected = brushStrength == st,
                            onClick = { brushStrength = st },
                            label = { Text(st.label) }
                        )
                    }
                    Text("(快慢/起收笔变粗细)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val s = SignatureStroke(INK_COLORS[inkIndexState.value].color, strokeWidthState.value)
                                    s.add(offset, System.currentTimeMillis())
                                    strokes.add(s)
                                    version++
                                },
                                onDrag = { change, _ ->
                                    strokes.lastOrNull()?.let { s ->
                                        s.add(change.position, System.currentTimeMillis())
                                        // 实时重算：边写边显示笔锋，抬笔后不再「保持原样」
                                        s.finish(brushStrengthState.value)
                                    }
                                    version++
                                },
                                onDragEnd = { strokes.lastOrNull()?.finish(brushStrengthState.value); version++ },
                                onDragCancel = { strokes.lastOrNull()?.finish(brushStrengthState.value); version++ }
                            )
                        }
                        .onSizeChanged { canvasSize = it }
                ) {
                    val w = constraints.maxWidth.toFloat()
                    val h = constraints.maxHeight.toFloat()
                    key(version) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val guide = Color(0xFFE8E2D5)
                            drawLine(guide, Offset(0f, h * 0.72f), Offset(w, h * 0.72f), strokeWidth = 1f)
                            drawLine(guide, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = 1f)
                            strokes.forEach { s ->
                                val pts = s.points
                                if (pts.size >= 2) {
                                    for (i in 1 until pts.size) {
                                        val sw = (s.width * (s.widthAt(i - 1) + s.widthAt(i)) / 2f)
                                            .coerceAtLeast(0.6f)
                                        drawLine(
                                            color = s.color, start = pts[i - 1], end = pts[i],
                                            strokeWidth = sw, cap = StrokeCap.Round
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (strokes.isEmpty()) {
                        Text("在此处手写签名", color = Color(0xFFB0A99B), fontSize = 16.sp,
                            modifier = Modifier.align(Alignment.Center))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { if (strokes.isNotEmpty()) { strokes.removeAt(strokes.lastIndex); version++ } },
                        modifier = Modifier.weight(1f)
                    ) { Text("撤销一笔") }
                    OutlinedButton(onClick = { strokes.clear(); version++ }, modifier = Modifier.weight(1f)) { Text("清空") }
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
                                onDismiss(); return@Button
                            }
                            val bmp = Bitmap.createBitmap(canvasSize.width, canvasSize.height, Bitmap.Config.ARGB_8888)
                            val cv = Canvas(bmp)
                            strokes.forEach { s ->
                                val pts = s.points
                                for (i in 1 until pts.size) {
                                    val sw = (s.width * (s.widthAt(i - 1) + s.widthAt(i)) / 2f).coerceAtLeast(0.6f)
                                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                        style = Paint.Style.STROKE
                                        color = s.color.toArgb()
                                        strokeWidth = sw
                                        strokeCap = Paint.Cap.ROUND
                                        strokeJoin = Paint.Join.ROUND
                                    }
                                    cv.drawLine(pts[i - 1].x, pts[i - 1].y, pts[i].x, pts[i].y, paint)
                                }
                            }
                            val pixels = IntArray(bmp.width * bmp.height)
                            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                            val bounds = SignatureGeometry.trimBounds(pixels, bmp.width, bmp.height)
                            if (bounds != null) {
                                val raw = strokes.map { s ->
                                    SignatureVector.Companion.RawStroke(
                                        s.color.toArgb(), s.width,
                                        s.points.map { it.x to it.y },
                                        s.widths
                                    )
                                }
                                val vector = SignatureVector.fromStrokes(raw, bounds)
                                if (vector != null) {
                                    val previewW = bounds.width.coerceAtMost(600)
                                    val preview = SignatureRender.render(vector, previewW, 1.8f)
                                        ?: SignatureBitmap.trim(bmp)
                                    if (preview != null) onDone(preview, vector, name)
                                }
                            }
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("完成并保存") }
                }
            }
        }
    }
}
