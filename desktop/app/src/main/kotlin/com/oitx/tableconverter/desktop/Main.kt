package com.oitx.tableconverter.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.application
import com.oitx.tableconverter.desktop.ui.Actions
import com.oitx.tableconverter.desktop.ui.App
import com.oitx.tableconverter.desktop.ui.ConfirmDialog
import com.oitx.tableconverter.desktop.ui.EditCellDialog
import com.oitx.tableconverter.desktop.ui.ExportDialog
import com.oitx.tableconverter.desktop.ui.HistoryDialog
import com.oitx.tableconverter.desktop.ui.SettingsDialog
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.JFrame
import javax.swing.SwingUtilities

/** 构建信息（与 HarmonyOS AppScope/app.json5、Android versionName 保持一致） */
object BuildInfo {
    const val VERSION: String = "2.0.0"
}

private sealed class DialogState {
    object None : DialogState()
    object Export : DialogState()
    object Settings : DialogState()
    object History : DialogState()
}

private class EditTarget(val sheet: Int, val row: Int, val col: Int, val initial: String)

/**
 * 入口：创建窗口（支持拖拽文件）、命令行参数文件导入、剪贴板导入与各对话框。
 * 应用不包含任何网络代码；全部识别在本机完成。
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    application {
        val state = AppState(dataDir())
        val exitApp: () -> Unit = { exitApplication() }
        val window = ComposeWindow()
        window.title = "离线表格转换器 ${BuildInfo.VERSION}"
        window.defaultCloseOperation = JFrame.DISPOSE_ON_CLOSE
        window.setSize(1320, 880)
        window.setLocationRelativeTo(null)
        window.dropTarget = DropTarget(window, DnDConstants.ACTION_COPY, FileDropListener { files ->
            SwingUtilities.invokeLater { state.addFiles(files) }
        })
        window.addWindowListener(object : WindowAdapter() {
            override fun windowClosed(e: WindowEvent) {
                exitApp()
            }
        })
        window.setContent {
            Root(state, window)
        }
        window.isVisible = true
        val argFiles = args.map { File(it) }.filter { it.isFile }
        if (argFiles.isNotEmpty()) SwingUtilities.invokeLater { state.addFiles(argFiles) }
    }
}

@Composable
private fun Root(state: AppState, window: JFrame) {
    var dialog by remember { mutableStateOf<DialogState>(DialogState.None) }
    var edit by remember { mutableStateOf<EditTarget?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    App(
        state,
        Actions(
            pickFiles = {
                val files = pickImages(window)
                if (files.isNotEmpty()) state.addFiles(files)
            },
            pasteClipboard = { pasteFromClipboard(state) },
            export = { dialog = DialogState.Export },
            history = { dialog = DialogState.History },
            settings = { dialog = DialogState.Settings },
            editCell = { sheet, row, col ->
                val cell = state.sources.getOrNull(sheet)?.grid?.cells?.firstOrNull { it.row == row && it.col == col }
                edit = EditTarget(sheet, row, col, cell?.text ?: "")
            }
        )
    )
    when (dialog) {
        DialogState.Export -> ExportDialog(
            state,
            pickDirectory = { pickDirectory(window, it) },
            onClose = { dialog = DialogState.None }
        )
        DialogState.Settings -> SettingsDialog(
            state,
            onClose = { dialog = DialogState.None },
            onClearData = { confirmClear = true }
        )
        DialogState.History -> HistoryDialog(state, onClose = { dialog = DialogState.None })
        DialogState.None -> Unit
    }
    edit?.let { t ->
        EditCellDialog(
            initial = t.initial,
            onCancel = { edit = null },
            onConfirm = { text ->
                state.setCellText(t.sheet, t.row, t.col, text)
                edit = null
            }
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "清除全部数据",
            message = "将删除本机保存的全部历史任务与设置（不影响已导出的文件）。此操作不可撤销。",
            onCancel = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                dialog = DialogState.None
                state.clearAllData()
            }
        )
    }
}
