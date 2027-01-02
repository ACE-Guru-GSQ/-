package com.oitx.tableconverter.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.desktop.AppState
import com.oitx.tableconverter.desktop.export.ExportFormat
import com.oitx.tableconverter.desktop.export.Exporter
import com.oitx.tableconverter.desktop.settings.DesktopSettings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/** 复制并修改设置后立即保存（避免与已加载状态共享可变列表） */
fun AppState.patchSettings(block: (DesktopSettings) -> Unit) {
    val cur = settings
    val next = DesktopSettings(
        codeLength = cur.codeLength,
        directionColumn = cur.directionColumn,
        chosen = cur.chosen.map { com.oitx.tableconverter.core.template.TemplateChoice(it.field, it.header) }.toMutableList(),
        ignoreTopPct = cur.ignoreTopPct,
        ignoreBottomPct = cur.ignoreBottomPct,
        includeDuplicateRows = cur.includeDuplicateRows
    )
    block(next)
    updateSettings(next)
}

/** 导出对话框：导出方式（每图一表 / 合并一张 / 分文件）+ 格式（xlsx / csv）+ 目标目录 */
@Composable
fun ExportDialog(state: AppState, pickDirectory: (File?) -> File?, onClose: () -> Unit) {
    var mode by remember { mutableStateOf(ExportMode.MERGED_SHEET) }
    var format by remember { mutableStateOf(ExportFormat.XLSX) }
    var dir by remember { mutableStateOf(File(System.getProperty("user.home"), "Desktop").absolutePath) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("导出") },
        text = {
            Column {
                Text("导出方式", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((m, label) in listOf(ExportMode.MERGED_SHEET to "合并为一张表", ExportMode.PER_IMAGE_SHEETS to "每图一张工作表", ExportMode.SEPARATE_FILES to "每图一个文件")) {
                        val on = mode == m
                        if (on) Button(onClick = { mode = m }) { Text(label) } else OutlinedButton(onClick = { mode = m }) { Text(label) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("格式", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (format == ExportFormat.XLSX) Button(onClick = { format = ExportFormat.XLSX }) { Text("Excel (.xlsx)") } else OutlinedButton(onClick = { format = ExportFormat.XLSX }) { Text("Excel (.xlsx)") }
                    if (format == ExportFormat.CSV) Button(onClick = { format = ExportFormat.CSV }) { Text("CSV (Excel 可打开)") } else OutlinedButton(onClick = { format = ExportFormat.CSV }) { Text("CSV (Excel 可打开)") }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = dir,
                    onValueChange = { dir = it },
                    label = { Text("目标目录") },
                    singleLine = true,
                    modifier = Modifier.widthIn(min = 360.dp)
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { pickDirectory(File(dir))?.let { dir = it.absolutePath } }) { Text("选择目录…") }
                if (state.settings.includeDuplicateRows) {
                    Text("已包含被判为重复的行（可在设置中关闭）", style = MaterialTheme.typography.bodySmall)
                }
                val blockers = Exporter.blockers(state.grids())
                if (blockers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    for (b in blockers) Text(b, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = Exporter.blockers(state.grids()).isEmpty(),
                onClick = {
                try {
                    state.export(mode, format, File(dir))
                    onClose()
                } catch (e: Exception) {
                    error = e.message ?: e.javaClass.simpleName
                }
            }) { Text("导出") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

/** 设置对话框：证券编码口径 / 方向列 / 忽略区域 / 重复行导出 / 清除数据 */
@Composable
fun SettingsDialog(state: AppState, onClose: () -> Unit, onClearData: () -> Unit) {
    val s = state.settings
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("设置") },
        text = {
            Column {
                Text("证券编码口径（位数）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in listOf(6, 5, 4, 3)) {
                        if (s.codeLength == n) Button(onClick = { state.patchSettings { it.codeLength = n } }) { Text("$n 位") }
                        else OutlinedButton(onClick = { state.patchSettings { it.codeLength = n } }) { Text("$n 位") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SettingSwitch("输出方向列", "关闭时以带符号数量表示买卖（卖出为负数）", s.directionColumn) { v ->
                    state.patchSettings { it.directionColumn = v }
                }
                SettingSwitch("导出重复行", "默认跳过被判为重复（跨截图重叠）的数据行", s.includeDuplicateRows) { v ->
                    state.patchSettings { it.includeDuplicateRows = v }
                }
                Spacer(Modifier.height(10.dp))
                Text("忽略区域（占页面高度百分比，用于排除状态栏 / 水印 / 页脚）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PctField("顶部", s.ignoreTopPct) { v -> state.patchSettings { it.ignoreTopPct = v } }
                    PctField("底部", s.ignoreBottomPct) { v -> state.patchSettings { it.ignoreBottomPct = v } }
                    if (s.chosen.isNotEmpty()) {
                        TextButton(onClick = { state.patchSettings { it.chosen.clear() } }) { Text("清除列冲突记忆（${s.chosen.size}）") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "设置在下次识别时生效；对已导入的图片请点击「重新识别」。数据目录：" + state.dataDir.absolutePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onClearData) { Text("清除全部数据（历史记录与本机设置）", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("完成") } }
    )
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PctField(label: String, value: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(if (value == 0) "" else value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter { it.isDigit() }.take(2)
            text = digits
            onChange((digits.toIntOrNull() ?: 0).coerceIn(0, 60))
        },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.width(96.dp)
    )
}

/** 历史任务对话框 */
@Composable
fun HistoryDialog(state: AppState, onClose: () -> Unit) {
    val version = state.historyVersion
    val tasks = remember(version) { state.history.list() }
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm")
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("历史任务（${tasks.size}）") },
        text = {
            if (tasks.isEmpty()) {
                Text("暂无历史任务", style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(Modifier.widthIn(min = 420.dp)) {
                    items(tasks) { t -> HistoryRow(t, fmt, onOpen = { state.loadHistory(t.id); onClose() }, onDelete = { state.deleteHistory(t.id) }) }
                }
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("关闭") } }
    )
}

@Composable
private fun HistoryRow(t: HistoryTaskMeta, fmt: SimpleDateFormat, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(
                fmt.format(Date(t.createdAt)) + " · " + t.imageCount + " 张图片" + if (t.hasXlsx) " · 已导出过" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onOpen) { Text("打开") }
        TextButton(onClick = onDelete) { Text("删除") }
    }
}
