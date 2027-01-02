package com.oitx.tableconverter.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oitx.tableconverter.core.history.HistoryCodec
import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.rapidtable.RapidTableEngine
import com.oitx.tableconverter.core.table.EditOps
import com.oitx.tableconverter.core.table.ReviewOps
import com.oitx.tableconverter.desktop.export.Exporter
import com.oitx.tableconverter.desktop.export.ExportFormat
import com.oitx.tableconverter.desktop.history.DesktopHistoryStore
import com.oitx.tableconverter.desktop.image.DesktopPreprocessor
import com.oitx.tableconverter.desktop.ocr.OcrDesktopEngine
import com.oitx.tableconverter.desktop.ocr.RapidOcrDesktopEngine
import com.oitx.tableconverter.desktop.pipeline.DesktopPipeline
import com.oitx.tableconverter.desktop.pipeline.TableModelLoader
import com.oitx.tableconverter.desktop.settings.DesktopSettings
import com.oitx.tableconverter.core.template.TemplateChoice
import java.io.File
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 导入的图片来源（文件 / 剪贴板）及其识别结果；字段均为可观察状态，由后台线程更新、界面线程读取 */
class SourceItem(
    val name: String,
    /** 原始文件路径（剪贴板图片为空） */
    val path: String,
    /** 原始字节（历史任务重新打开且原图不可用时为空数组，此时不能重新识别） */
    val bytes: ByteArray
) {
    var status: String by mutableStateOf("等待识别")
    var grid: TableGrid? by mutableStateOf(null)
    var warnings: List<String> by mutableStateOf(emptyList())
    var mode: String by mutableStateOf("")
    var failed: Boolean by mutableStateOf(false)
    /** 缩略图 PNG 字节（列表预览用；解码在界面侧完成） */
    var thumbPng: ByteArray? by mutableStateOf(null)

    /** 是否可以重新识别（有原始字节） */
    val canReRecognize: Boolean get() = bytes.isNotEmpty()
}

/**
 * 应用状态与用例编排（与 Android PipelineController / HarmonyOS PipelineController 同一流程）：
 * 导入 → 逐图识别（单后台线程）→ 历史保存 → 编辑 / 复核 → 导出。
 * 所有识别在后台线程执行，状态通过 Compose 快照状态回传界面；不打开任何网络连接。
 */
class AppState(
    val dataDir: File,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    private val settingsFile = File(dataDir, "settings.json")
    var settings: DesktopSettings by mutableStateOf(DesktopSettings.load(settingsFile))
        private set
    val sources = mutableStateListOf<SourceItem>()
    val history = DesktopHistoryStore(dataDir)
    var busy: Boolean by mutableStateOf(false)
        private set
    var statusText: String by mutableStateOf("就绪：拖入图片、粘贴剪贴板或点击「导入图片」开始")
    val taskWarnings = mutableStateListOf<String>()
    var taskName: String by mutableStateOf("")
    var lastExported: List<File> by mutableStateOf(emptyList())
    var historyVersion: Int by mutableStateOf(0)

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var currentTaskId: String = ""
    private val ocrEngine: OcrDesktopEngine by lazy { RapidOcrDesktopEngine() }
    private val tableEngine: RapidTableEngine? by lazy {
        try {
            TableModelLoader.load()
        } catch (e: Exception) {
            null
        }
    }
    private val pipeline: DesktopPipeline by lazy {
        DesktopPipeline(ocr = { ocrEngine }, settings = { settings }, modelLoader = { tableEngine })
    }

    /** 表格结构模型是否已加载（仅用于状态栏如实显示） */
    val modelLoaded: Boolean get() = tableEngine != null

    // ------------------------------------------------------------------
    // 导入
    // ------------------------------------------------------------------

    fun addFiles(files: List<File>) {
        val images = files.filter { isImageFile(it) }
        if (images.isEmpty()) {
            statusText = "未发现可导入的图片文件（支持 PNG / JPEG / GIF / BMP）"
            return
        }
        val items = images.mapNotNull { f ->
            try {
                SourceItem(f.name, f.absolutePath, f.readBytes())
            } catch (e: Exception) {
                null
            }
        }
        addItems(items)
    }

    fun addImage(bytes: ByteArray, name: String) {
        addItems(listOf(SourceItem(name, "", bytes)))
    }

    private fun addItems(items: List<SourceItem>) {
        if (items.isEmpty()) return
        sources.addAll(items)
        if (taskName.isEmpty()) taskName = items[0].name
        taskWarnings.clear()
        recognizeAll()
    }

    fun remove(item: SourceItem) {
        sources.remove(item)
        if (sources.isEmpty()) {
            taskName = ""
            taskWarnings.clear()
        }
    }

    fun clearAll() {
        sources.clear()
        taskName = ""
        taskWarnings.clear()
        statusText = "已清空当前图片"
    }

    // ------------------------------------------------------------------
    // 识别
    // ------------------------------------------------------------------

    /** 对尚未识别的图片执行识别（后台线程；已在识别时忽略本次调用） */
    fun recognizeAll() {
        if (busy) return
        val pending = sources.filter { it.grid == null }
        if (pending.isEmpty()) return
        busy = true
        statusText = "正在识别 ${pending.size} 张图片…"
        executor.submit {
            try {
                var failed = 0
                for ((i, item) in pending.withIndex()) {
                    item.status = "识别中"
                    item.failed = false
                    statusText = "正在识别第 ${i + 1}/${pending.size} 张：${item.name}"
                    try {
                        val result = pipeline.process(item.bytes)
                        item.grid = result.grid
                        item.warnings = result.warnings
                        item.mode = result.mode
                        item.thumbPng = pngBytes(DesktopPreprocessor.thumbnail(result.page.image, 160))
                        item.status = modeLabel(result.mode, result.grid.rowCount - if (result.grid.hasHeader) 1 else 0)
                    } catch (e: Exception) {
                        item.failed = true
                        item.grid = null
                        item.status = "失败：" + (e.message ?: e.javaClass.simpleName)
                        failed++
                    }
                }
                val warnings = mutableListOf<String>()
                for (item in sources) {
                    for (w in item.warnings) warnings.add(item.name + "：" + w)
                }
                taskWarnings.clear()
                taskWarnings.addAll(warnings)
                persist()
                val ok = sources.count { it.grid != null }
                statusText = if (failed == 0) {
                    "识别完成：$ok 张图片" + if (warnings.isEmpty()) "" else "，${warnings.size} 条提示"
                } else {
                    "识别完成：$ok 张成功，$failed 张失败（见图片列表）"
                }
            } finally {
                busy = false
            }
        }
    }

    /** 全部重新识别（设置变更后使用） */
    fun reRecognizeAll() {
        if (busy) return
        for (item in sources) {
            if (item.canReRecognize) {
                item.grid = null
            }
        }
        recognizeAll()
    }

    // ------------------------------------------------------------------
    // 编辑 / 复核
    // ------------------------------------------------------------------

    fun grids(): List<TableGrid> = sources.mapNotNull { it.grid }

    fun setCellText(index: Int, row: Int, col: Int, text: String) {
        val item = sources.getOrNull(index) ?: return
        val grid = item.grid ?: return
        item.grid = EditOps.setCellText(grid, row, col, text)
        persist()
    }

    /** 用户为列冲突选定一列：更新网格并记忆选择（重新识别时按同一表头自动选定） */
    fun resolveConflict(index: Int, field: String, header: String) {
        val item = sources.getOrNull(index) ?: return
        val grid = item.grid ?: return
        val resolved = ReviewOps.resolveConflict(grid, field, header)
        item.grid = resolved.grid
        val next = DesktopSettings(
            codeLength = settings.codeLength,
            directionColumn = settings.directionColumn,
            chosen = settings.chosen.filter { it.field != field }.toMutableList(),
            ignoreTopPct = settings.ignoreTopPct,
            ignoreBottomPct = settings.ignoreBottomPct,
            includeDuplicateRows = settings.includeDuplicateRows
        )
        next.chosen.add(TemplateChoice(field, header))
        updateSettings(next)
        persist()
    }

    fun updateSettings(next: DesktopSettings) {
        settings = next
        try {
            DesktopSettings.save(settingsFile, next)
        } catch (e: Exception) {
            statusText = "设置保存失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** 跨网格去重后的复核统计（供状态栏与侧栏） */
    fun reviewSummary(): String {
        val grids = grids()
        if (grids.isEmpty()) return ""
        var pending = 0
        var mismatch = 0
        var duplicate = 0
        var inferred = 0
        for (g in ReviewOps.dedupAcrossGrids(grids).grids) {
            val c = ReviewOps.counts(g)
            pending += c.pending
            mismatch += c.mismatch
            duplicate += c.duplicate
            inferred += c.inferred
        }
        if (pending + mismatch + duplicate + inferred == 0) return "复核：全部通过"
        return "复核：待确认 $pending · 不符 $mismatch · 重复 $duplicate · 推断 $inferred"
    }

    // ------------------------------------------------------------------
    // 导出
    // ------------------------------------------------------------------

    /** 导出到目录；存在未解决的列冲突时抛出 IllegalStateException（界面据此提示） */
    fun export(mode: ExportMode, format: ExportFormat, dir: File): List<File> {
        val blockers = Exporter.blockers(grids())
        if (blockers.isNotEmpty()) throw IllegalStateException(blockers.joinToString("\n"))
        val books = Exporter.plan(grids(), sources.mapNotNull { if (it.grid != null) it.name else null }, mode, baseName(), settings.includeDuplicateRows)
        val files = Exporter.write(dir, books, format)
        lastExported = files
        statusText = "已导出 ${files.size} 个文件到 ${dir.absolutePath}"
        return files
    }

    fun baseName(): String {
        val name = taskName.substringBeforeLast('.')
        return if (name.isBlank()) "表格转换" else name
    }

    // ------------------------------------------------------------------
    // 历史
    // ------------------------------------------------------------------

    private fun persist() {
        val ok = sources.filter { it.grid != null }
        if (ok.isEmpty()) return
        if (currentTaskId.isEmpty() || !HistoryCodec.isValidTaskId(currentTaskId)) currentTaskId = newId()
        val now = System.currentTimeMillis()
        val payload = HistoryPayload(
            meta = HistoryTaskMeta(
                id = currentTaskId,
                name = taskName,
                createdAt = history.load(currentTaskId)?.meta?.createdAt ?: now,
                imageCount = ok.size,
                sheetCount = ok.size,
                hasXlsx = lastExported.isNotEmpty()
            ),
            grids = ok.mapNotNull { it.grid }.toMutableList(),
            names = ok.map { it.name }.toMutableList(),
            degraded = ok.map { it.mode == "degraded" }.toMutableList(),
            sourcePaths = ok.map { it.path }.toMutableList(),
            thumbPaths = MutableList(ok.size) { "" },
            warnings = taskWarnings.toMutableList(),
            colWidths = mutableListOf()
        )
        try {
            history.save(payload)
            historyVersion++
        } catch (e: Exception) {
            statusText = "历史保存失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    fun loadHistory(id: String) {
        if (busy) return
        val payload = history.load(id) ?: return
        sources.clear()
        taskWarnings.clear()
        currentTaskId = id
        taskName = payload.meta.name
        for ((i, grid) in payload.grids.withIndex()) {
            val name = payload.names.getOrNull(i) ?: "图片 ${i + 1}"
            val path = payload.sourcePaths.getOrNull(i) ?: ""
            val bytes = try {
                if (path.isNotEmpty() && File(path).isFile) File(path).readBytes() else ByteArray(0)
            } catch (e: Exception) {
                ByteArray(0)
            }
            val item = SourceItem(name, path, bytes)
            item.grid = grid
            item.mode = grid.mode.name.lowercase()
            item.warnings = emptyList()
            item.status = modeLabel(item.mode, grid.rowCount - if (grid.hasHeader) 1 else 0) +
                if (bytes.isEmpty()) "（原图不可用，不能重新识别）" else ""
            sources.add(item)
        }
        taskWarnings.addAll(payload.warnings)
        statusText = "已打开历史任务：${payload.meta.name}（${payload.grids.size} 张）"
    }

    fun deleteHistory(id: String) {
        history.delete(id)
        historyVersion++
    }

    /** 清除数据：历史任务 + 本机设置（不触碰应用数据目录以外的任何文件） */
    fun clearAllData() {
        history.clearAll()
        updateSettings(DesktopSettings())
        currentTaskId = ""
        clearAll()
        historyVersion++
        statusText = "已清除全部历史记录与本机设置"
    }

    companion object {
        private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "bmp")

        fun isImageFile(f: File): Boolean {
            if (!f.isFile) return false
            val ext = f.name.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXT
        }

        fun modeLabel(mode: String, rows: Int): String = when (mode) {
            "template" -> "完成（券商成交模板，$rows 行）"
            "model" -> "完成（结构模型，$rows 行）"
            "lines" -> "完成（有线表格，$rows 行）"
            "flow" -> "完成（无框表格，$rows 行）"
            "degraded" -> "完成（无坐标降级，$rows 行）"
            else -> "完成（$rows 行）"
        }
    }
}
