package com.wb.mdgw.notes

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_SPACE_CARD
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val scheduleFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

/** 加入系统日历：由系统日历负责到点提醒，App 不申请日历权限、不起后台服务。 */
fun addScheduleToCalendar(context: Context, item: Schedule) {
    val start = if (item.dueAt > 0) item.dueAt else System.currentTimeMillis()
    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, item.title.ifBlank { "日程" })
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000L)
        if (item.note.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, item.note)
    }
    val ok = runCatching { context.startActivity(intent) }.isSuccess
    Toast.makeText(context, if (ok) "已交给系统日历，请确认保存" else "未找到系统日历应用", Toast.LENGTH_SHORT).show()
}

@Composable
fun ScheduleList(
    items: List<Schedule>,
    onToggleDone: (Schedule) -> Unit,
    onEdit: (Schedule) -> Unit,
    onDelete: (Schedule) -> Unit
) {
    val context = LocalContext.current
    val sections = remember(items) { items.groupByStatus() }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        sections.forEach { section ->
            item(key = "h_${section.group.name}") {
                Text(
                    "${section.group.label} · ${section.items.size}",
                    fontSize = BrandTokens.TYPE_SECTION_SP.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                )
            }
            section.items.forEach { s ->
                item(key = s.id) {
                    ScheduleCard(
                        item = s,
                        onToggleDone = { onToggleDone(s) },
                        onEdit = { onEdit(s) },
                        onDelete = { onDelete(s) },
                        onCalendar = { addScheduleToCalendar(context, s) }
                    )
                }
            }
        }
        item { Spacer(Modifier.heightIn(min = 72.dp)) }
    }
}

@Composable
private fun ScheduleCard(
    item: Schedule,
    onToggleDone: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCalendar: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), UI_RADIUS_MD)
            .clickable(onClick = onEdit)
            .padding(UI_SPACE_CARD)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = item.done, onCheckedChange = { onToggleDone() }, modifier = Modifier.size(28.dp))
            Text(
                item.title.ifBlank { "未命名日程" },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f)
            )
            Text(item.countdown(), fontSize = BrandTokens.TYPE_BADGE_SP.sp,
                color = MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.padding(start = 34.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (item.dueAt > 0) scheduleFormat.format(Date(item.dueAt)) else "未设时间",
                fontSize = BrandTokens.TYPE_BADGE_SP.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCalendar, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.CalendarMonth, contentDescription = "加入日历", modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp))
            }
        }
        if (item.note.isNotBlank()) {
            Text(item.note, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 34.dp, top = 2.dp))
        }
    }
}

/** 轻量编辑弹窗：标题 + 日期时间 + 备注 + 完成标记；不复用便签的富文本编辑器。 */
@Composable
fun ScheduleEditorDialog(
    initial: Schedule,
    onDismiss: () -> Unit,
    onSave: (Schedule) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(initial.title) }
    var note by remember { mutableStateOf(initial.note) }
    var dueAt by remember { mutableLongStateOf(initial.dueAt) }
    var done by remember { mutableStateOf(initial.done) }

    fun pickDateTime() {
        val cal = Calendar.getInstance().apply {
            timeInMillis = if (dueAt > 0) dueAt else System.currentTimeMillis()
        }
        DatePickerDialog(
            context,
            { _, y, m, d ->
                TimePickerDialog(
                    context,
                    { _, h, min ->
                        cal.set(y, m, d, h, min, 0)
                        dueAt = cal.timeInMillis
                    },
                    cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true
                ).show()
            },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.title.isBlank()) "新建日程" else "编辑日程") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    label = { Text("标题") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = ::pickDateTime, modifier = Modifier.fillMaxWidth()) {
                    Text(if (dueAt > 0) scheduleFormat.format(Date(dueAt)) else "选择日期时间")
                }
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text("备注") }, minLines = 3, maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = done, onCheckedChange = { done = it })
                    Text("标记为已完成", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    initial.copy(
                        title = title.trim().ifBlank { "未命名日程" },
                        note = note.trim(),
                        dueAt = dueAt,
                        done = done,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
