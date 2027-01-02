package com.oitx.tableconverter.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.table.EditOps
import com.oitx.tableconverter.core.table.ReviewOps
import com.oitx.tableconverter.desktop.AppState
import com.oitx.tableconverter.desktop.BuildInfo
import com.oitx.tableconverter.desktop.SourceItem

/** 应用根布局：顶栏（导入 / 粘贴 / 重新识别 / 导出 / 历史 / 设置）+ 三栏（图片列表 / 表格 / 提示与复核）+ 状态栏 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(state: AppState, actions: Actions) {
    MaterialExpressiveTheme {
        var current by remember { mutableStateOf(0) }
        val sheetIndex = current.coerceIn(0, (state.sources.size - 1).coerceAtLeast(0))
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("离线表格转换器 ${BuildInfo.VERSION}") },
                    actions = {
                        TextButton(onClick = actions.pickFiles, enabled = !state.busy) { Text("导入图片") }
                        TextButton(onClick = actions.pasteClipboard, enabled = !state.busy) { Text("粘贴剪贴板") }
                        TextButton(
                            onClick = { state.reRecognizeAll() },
                            enabled = !state.busy && state.sources.isNotEmpty()
                        ) { Text("重新识别") }
                        TextButton(
                            onClick = actions.export,
                            enabled = !state.busy && state.grids().isNotEmpty()
                        ) { Text("导出…") }
                        TextButton(onClick = actions.history, enabled = !state.busy) { Text("历史") }
                        TextButton(onClick = actions.settings) { Text("设置") }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 2.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            state.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            state.reviewSummary() + if (state.modelLoaded) "" else " ｜ 结构模型未加载（几何算法）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        ) { padding: PaddingValues ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                SourcePanel(state, sheetIndex, Modifier.width(260.dp).fillMaxHeight()) { current = it }
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (state.sources.isEmpty()) {
                        EmptyHint(Modifier.align(Alignment.Center))
                    } else {
                        val item = state.sources.getOrNull(sheetIndex)
                        if (item != null && item.grid != null) {
                            TablePanel(item.grid!!, sheetIndex, item.mode, Modifier.fillMaxSize(), onEdit = actions.editCell)
                        } else {
                            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (item?.failed == true) {
                                    Text("该图片识别失败", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                                    Spacer(Modifier.height(8.dp))
                                    Text(item.status, style = MaterialTheme.typography.bodyMedium)
                                } else {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("正在识别…", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                VerticalDivider()
                SidePanel(state, sheetIndex, Modifier.width(320.dp).fillMaxHeight())
            }
        }
    }
}

/** 顶栏 / 单元格编辑等界面动作（由 Main 注入：文件选择、剪贴板、对话框） */
class Actions(
    val pickFiles: () -> Unit,
    val pasteClipboard: () -> Unit,
    val export: () -> Unit,
    val history: () -> Unit,
    val settings: () -> Unit,
    val editCell: (sheet: Int, row: Int, col: Int) -> Unit
)

@Composable
private fun EmptyHint(modifier: Modifier) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("把表格截图拖到这里", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "支持 PNG / JPEG / GIF / BMP；也可点击「导入图片」或直接 Ctrl+V 粘贴剪贴板中的截图。\n全部识别在本机完成，应用不访问网络。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 左栏：图片列表（缩略图 + 文件名 + 状态），点击切换当前表格 */
@Composable
private fun SourcePanel(state: AppState, current: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    Column(modifier) {
        Text(
            "图片（${state.sources.size}）",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(12.dp)
        )
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(state.sources) { index, item ->
                val selected = index == current
                val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                Row(
                    Modifier.fillMaxWidth().background(bg).clickable { onSelect(index) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val thumbPng = item.thumbPng
                    val thumb = remember(thumbPng) { thumbPng?.decodeToImageBitmap() }
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = item.name,
                            modifier = Modifier.size(48.dp)
                        )
                    } else {
                        Box(
                            Modifier.size(48.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            item.status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = { state.remove(item) }, enabled = !state.busy) { Text("移除") }
                }
            }
        }
    }
}

/** 中栏：可编辑表格（表头行加底色；复核状态着色；点击单元格编辑） */
@Composable
private fun TablePanel(grid: TableGrid, sheetIndex: Int, mode: String, modifier: Modifier, onEdit: (Int, Int, Int) -> Unit) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    val headerBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val widths = remember(grid) { columnWidths(grid) }
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        Text(
            when (grid.mode) {
                TableMode.TEMPLATE -> "券商成交模板识别结果（六列规范输出；带符号数量表示买卖方向）"
                else -> "识别结果（点击单元格可修改）"
            } + if (mode == "model") " · 结构由 SLANet 模型还原" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Column(modifier.verticalScroll(vScroll).horizontalScroll(hScroll)) {
            for (r in 0 until grid.rowCount) {
                Row {
                    for (c in 0 until grid.colCount) {
                        val cell = cellAt(grid, r, c)
                        val isHeader = grid.hasHeader && r == 0
                        val rowState = if (isHeader) "" else ReviewOps.rowState(grid, r)
                        val bg = when {
                            isHeader -> headerBg
                            rowState == "mismatch" -> MaterialTheme.colorScheme.errorContainer
                            rowState == "duplicate" -> MaterialTheme.colorScheme.surfaceVariant
                            rowState == "pending" || rowState == "inferred" -> MaterialTheme.colorScheme.secondaryContainer
                            else -> Color.Transparent
                        }
                        Box(
                            Modifier.width(widths[c]).heightIn(min = 30.dp)
                                .border(1.dp, outline)
                                .background(bg)
                                .clickable { onEdit(sheetIndex, r, c) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                displayText(cell),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (isHeader) FontWeight.SemiBold else null,
                                color = if (rowState == "duplicate") MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        val note = reviewNote(grid)
        if (note.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** 右栏：本图提示、列冲突处理、全局提示 */
@Composable
private fun SidePanel(state: AppState, sheetIndex: Int, modifier: Modifier) {
    val scroll = rememberScrollState()
    Column(modifier.padding(12.dp).verticalScroll(scroll)) {
        val item = state.sources.getOrNull(sheetIndex)
        Text("复核与提示", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        val counts = item?.grid?.let { ReviewOps.counts(it) }
        if (counts != null && counts.rows > 0) {
            Text(
                "本图 ${counts.rows} 行：通过 ${counts.ok} · 待确认 ${counts.pending} · 不符 ${counts.mismatch} · 重复 ${counts.duplicate} · 推断 ${counts.inferred}",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
        }
        val blockers = state.grids().let { ReviewOps.exportBlockers(it) }
        if (blockers.isNotEmpty()) {
            Text("导出前必须处理：", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            for (b in blockers) {
                Text("• $b", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(8.dp))
        }
        val grid = item?.grid
        if (grid != null && grid.conflicts.isNotEmpty()) {
            for (conflict in grid.conflicts) {
                Text(
                    "「${ReviewOps.fieldLabel(conflict.field)}」命中多列，请选择用作该字段的列：",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (cand in conflict.candidates) {
                        OutlinedButton(onClick = { state.resolveConflict(sheetIndex, conflict.field, cand) }) { Text(cand) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (item != null && item.warnings.isNotEmpty()) {
            Text("本图提示", style = MaterialTheme.typography.titleSmall)
            for (w in item.warnings) {
                Text("• $w", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
        }
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Text("任务提示", style = MaterialTheme.typography.titleSmall)
        if (state.taskWarnings.isEmpty()) {
            Text("无", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        for (w in state.taskWarnings) {
            Text("• $w", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "图例：红底 = 不符（对账不符 / 非法数值）· 灰底 = 重复行（默认不导出）· 浅色底 = 待确认 / 推断",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 单元格编辑对话框 */
@Composable
fun EditCellDialog(initial: String, onCancel: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("编辑单元格") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.widthIn(min = 320.dp),
                singleLine = true,
                label = { Text("单元格内容") }
            )
        },
        confirmButton = { Button(onClick = { onConfirm(text) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } }
    )
}

/** 确认对话框（清除数据等不可撤销操作） */
@Composable
fun ConfirmDialog(title: String, message: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { Button(onClick = onConfirm) { Text("确认") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } }
    )
}

private fun cellAt(grid: TableGrid, row: Int, col: Int): TableCell? =
    grid.cells.firstOrNull { it.row == row && it.col == col }

private fun displayText(cell: TableCell?): String = cell?.text ?: ""

private fun reviewNote(grid: TableGrid): String {
    // 任一数据行首列的复核原因（逐行展示会过长，这里只提示前 3 条）
    val notes = mutableListOf<String>()
    for (r in 0 until grid.rowCount) {
        val first = grid.cells.firstOrNull { it.row == r && it.col == 0 } ?: continue
        if (first.reviewNote.isNotEmpty() && notes.indexOf(first.reviewNote) < 0) notes.add(first.reviewNote)
        if (notes.size >= 3) break
    }
    return if (notes.isEmpty()) "" else "复核原因：" + notes.joinToString("；")
}

/** 列宽（按内容可视长度估算，CJK 计 2） */
private fun columnWidths(grid: TableGrid): List<androidx.compose.ui.unit.Dp> {
    val out = ArrayList<androidx.compose.ui.unit.Dp>()
    for (c in 0 until grid.colCount) {
        var len = 4
        for (cell in grid.cells) {
            if (cell.col == c) len = maxOf(len, minOf(EditOps.visualLen(cell.text), 40))
        }
        out.add(((len * 7) + 16).coerceIn(64, 300).dp)
    }
    return out
}
