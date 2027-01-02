package com.oitx.tableconverter.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import com.oitx.tableconverter.App
import com.oitx.tableconverter.R
import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.ocr.RecognitionLogic.PageRecognition
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.history.HistoryCodec
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.table.ReviewOps
import com.oitx.tableconverter.core.table.EditOps
import com.oitx.tableconverter.export.ExportService
import java.util.concurrent.Executors

/**
 * 表格编辑页：单元格点选/编辑、行列增删、合并/拆分、表头切换、撤销/恢复、重新识别、导出 XLSX。
 * 操作逻辑全部调用 core 的 EditOps（与 HarmonyOS 相同实现），页面只负责交互与持久化。
 */
class EditActivity : AppCompatActivity() {
    private val app: App get() = App.get(this)
    private val executor = Executors.newSingleThreadExecutor()
    private var busy = false

    private var taskId = ""
    private var grids = mutableListOf<TableGrid>()
    private var names = mutableListOf<String>()
    private var current = 0
    private var payload: HistoryPayload? = null
    private var warnings = mutableListOf<String>()
    private var selStart = Pair(-1, -1)
    private var selEnd = Pair(-1, -1)
    private val undoStack = mutableListOf<Pair<Int, String>>()
    private val redoStack = mutableListOf<Pair<Int, String>>()
    private lateinit var gridView: TableGridView
    private lateinit var titleView: TextView
    private lateinit var warningsView: TextView
    private lateinit var reviewView: TextView
    private lateinit var chips: LinearLayout
    private lateinit var emptyView: TextView

    /** 待通过 SAF 保存的文件队列 */
    private val pendingSaves: ArrayDeque<Pair<String, ByteArray>> = ArrayDeque()
    private lateinit var createDocument: androidx.activity.result.ActivityResultLauncher<String>

    private fun onDocumentChosen(uri: Uri?) {
        val current = pendingSaves.removeFirstOrNull()
        if (uri != null && current != null) {
            try {
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(current.second) }
                    ?: Toast.makeText(this, "保存失败：${current.first}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "保存失败：${current.first}", Toast.LENGTH_SHORT).show()
            }
        }
        pendingSaves.firstOrNull()?.let { createDocument.launch(it.first) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(MIME_XLSX)) { uri -> onDocumentChosen(uri) }
        setContentView(R.layout.activity_edit)
        titleView = findViewById(R.id.title)
        warningsView = findViewById(R.id.warnings)
        reviewView = TextView(this).apply {
            textSize = 12f
            setPadding(32, 8, 32, 8)
            visibility = android.view.View.GONE
            setOnClickListener { showReviewSheet() }
        }
        (warningsView.parent as android.view.ViewGroup).addView(reviewView, (warningsView.parent as android.view.ViewGroup).indexOfChild(warningsView) + 1)
        chips = findViewById(R.id.chips)
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: ""
        gridView = TableGridView(this)
        gridView.onCellTap = { r, c -> tapCell(r, c) }
        val container = findViewById<FrameLayout>(R.id.grid_container)
        emptyView = TextView(this).apply {
            text = getString(R.string.empty_state)
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            visibility = android.view.View.GONE
            setOnClickListener { seedBlank() }
        }
        val scroll = NestedScrollView(this)
        val hscroll = HorizontalScrollView(this)
        hscroll.addView(gridView)
        scroll.addView(hscroll)
        container.addView(scroll)
        container.addView(emptyView)
        findViewById<Button>(R.id.btn_save).setOnClickListener { persist(true) }
        findViewById<Button>(R.id.btn_rerecognize).setOnClickListener { reRecognize() }
        findViewById<Button>(R.id.btn_export).setOnClickListener { showExportDialog() }
        buildToolbar()
        load()
    }

    private fun load() {
        val p = app.history.loadTask(taskId)
        if (p == null) {
            Toast.makeText(this, "任务数据读取失败", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        payload = p
        grids = p.grids.toMutableList()
        names = p.names.toMutableList()
        warnings = p.warnings.toMutableList()
        current = 0
        undoStack.clear()
        redoStack.clear()
        clearSelection()
        render()
    }

    private fun grid(): TableGrid = grids.getOrNull(current) ?: RecognitionLogic.emptyGrid()

    // ---------------- 渲染 ----------------

    private fun render() {
        val g = grid()
        titleView.text = "编辑表格" + if (grids.size > 1) " ${current + 1}/${grids.size}" else ""
        chips.removeAllViews()
        if (grids.size > 1) {
            names.forEachIndexed { idx, name ->
                chips.addView(Button(this).apply {
                    text = "${idx + 1}·$name"
                    isAllCaps = false
                    setOnClickListener {
                        current = idx
                        clearSelection()
                        render()
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 8 })
            }
        }
        val all = (warnings + g.warnings).filter { it.isNotEmpty() }.distinct()
        warningsView.visibility = if (all.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        warningsView.text = "ℹ " + all.joinToString("\n")
        renderReviewBanner(g)
        val empty = g.rowCount == 0 || g.colCount == 0
        emptyView.visibility = if (empty) android.view.View.VISIBLE else android.view.View.GONE
        gridView.visibility = if (empty) android.view.View.GONE else android.view.View.VISIBLE
        if (!empty) gridView.setData(g, selStart, selEnd)
        findViewById<Button>(R.id.btn_save).isEnabled = !busy
        findViewById<Button>(R.id.btn_rerecognize).isEnabled = !busy && (payload?.sourcePaths?.getOrNull(current)?.isNotEmpty() == true)
        findViewById<Button>(R.id.btn_export).isEnabled = !busy
    }

    /** v2.0 导入预览态：复核队列横幅（待处理 / 对账不符 / 去重跳过 / 年份推断）+ 列冲突提示 */
    private fun renderReviewBanner(g: TableGrid) {
        if (g.mode != com.oitx.tableconverter.core.model.TableMode.TEMPLATE) {
            reviewView.visibility = android.view.View.GONE
            return
        }
        val c = ReviewOps.counts(g)
        val parts = mutableListOf<String>()
        if (c.pending > 0) parts.add("待处理 " + c.pending)
        if (c.mismatch > 0) parts.add("对账不符 " + c.mismatch)
        if (c.duplicate > 0) parts.add("去重跳过 " + c.duplicate)
        if (c.inferred > 0) parts.add("年份推断 " + c.inferred)
        val blockers = ReviewOps.exportBlockers(grids)
        reviewView.visibility = android.view.View.VISIBLE
        reviewView.text = (if (blockers.isNotEmpty()) "⚠ " + blockers.joinToString("\n") + "\n" else "") +
            "复核队列：" + (if (parts.isEmpty()) "全部正常" else parts.joinToString(" · ")) + "（点击查看）"
        reviewView.setTextColor(getColor(if (blockers.isNotEmpty() || c.mismatch > 0) R.color.oitx_error else R.color.oitx_review_text))
    }

    /** 复核面板：列出需人工处理的行与原因；列冲突可在此选定一列 */
    private fun showReviewSheet() {
        val g = grid()
        val blockers = ReviewOps.exportBlockers(grids)
        if (blockers.isNotEmpty()) {
            val conflict = g.conflicts.firstOrNull()
            if (conflict != null && conflict.candidates.size >= 2) {
                AlertDialog.Builder(this)
                    .setTitle("列冲突：请为「" + ReviewOps.fieldLabel(conflict.field) + "」选定一列")
                    .setItems(conflict.candidates.toTypedArray()) { _, which ->
                        val chosen = conflict.candidates[which]
                        val resolved = ReviewOps.resolveConflict(g, conflict.field, chosen)
                        withUndo { resolved.grid }
                        // 持久化选定（按表头格式记忆），重新识别时按选定列解析
                        val current = app.templateSettings() ?: com.oitx.tableconverter.core.template.TemplateRegistry.defaultOptions(java.util.Date(), com.oitx.tableconverter.core.template.ListTemplate.builtin())
                        val kept = current.chosen.filter { it.field != conflict.field } + com.oitx.tableconverter.core.template.TemplateChoice(conflict.field, chosen)
                        app.saveTemplateSettings(current.codeLength, current.directionColumn, kept)
                        toast("已选定「" + chosen + "」，重新识别后按该列解析")
                        render()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                return
            }
        }
        val rows = mutableListOf<String>()
        for (r in (if (g.hasHeader) 1 else 0) until g.rowCount) {
            val st = ReviewOps.rowState(g, r)
            if (st.isEmpty() || st == ReviewState.OK) continue
            val first = g.cells.firstOrNull { it.row == r && it.col == 0 }
            rows.add("第 " + (r + 1) + " 行 · " + ReviewOps.reviewLabel(st) + (if (first != null && first.reviewNote.isNotEmpty()) "：" + first.reviewNote else ""))
        }
        AlertDialog.Builder(this)
            .setTitle(if (rows.isEmpty()) "复核队列" else "需人工核对 " + rows.size + " 行")
            .setMessage(if (rows.isEmpty()) "全部记录正常，无需复核。" else rows.joinToString("\n\n"))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun clearSelection() {
        selStart = Pair(-1, -1)
        selEnd = Pair(-1, -1)
    }

    private fun buildToolbar() {
        val bar = findViewById<LinearLayout>(R.id.toolbar)
        fun add(label: String, onClick: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 4 })
        }
        add("↶ 撤销") { undo() }
        add("↷ 恢复") { redo() }
        add("+行") { withUndo { EditOps.insertRow(it, if (selEnd.first < 0) it.rowCount else selEnd.first + 1) } }
        add("-行") { withUndo { EditOps.deleteRow(it, if (selEnd.first < 0) it.rowCount - 1 else selEnd.first) } }
        add("+列") { withUndo { EditOps.insertCol(it, if (selEnd.second < 0) it.colCount else selEnd.second + 1) } }
        add("-列") { withUndo { EditOps.deleteCol(it, if (selEnd.second < 0) it.colCount - 1 else selEnd.second) } }
        add("合并") {
            if (selStart.first < 0 || selEnd.first < 0) toast("请先选中要合并的单元格范围")
            else { withUndo { EditOps.mergeRange(it, selStart.first, selStart.second, selEnd.first, selEnd.second) }; clearSelection() }
        }
        add("拆分") {
            if (selStart.first < 0) toast("请先点击要拆分的单元格")
            else { withUndo { EditOps.splitCell(it, selStart.first, selStart.second) }; clearSelection() }
        }
        add("表头") { withUndo { EditOps.toggleHeader(it) } }
        add("清空") {
            if (selStart.first < 0) toast("请先点击要清空的单元格")
            else { withUndo { EditOps.clearCell(it, selStart.first, selStart.second) }; clearSelection() }
        }
    }

    // ---------------- 选择与编辑 ----------------

    private fun tapCell(r: Int, c: Int) {
        if (selStart.first < 0) {
            selStart = Pair(r, c)
            selEnd = Pair(r, c)
        } else if (selStart == Pair(r, c) && selEnd == Pair(r, c)) {
            openEditor(r, c)
            return
        } else {
            selEnd = Pair(r, c)
        }
        render()
    }

    private fun openEditor(r: Int, c: Int) {
        val cell = EditOps.coveringCell(grid(), r, c)
        val input = EditText(this).apply { setText(cell?.text ?: ""); minLines = 1 }
        AlertDialog.Builder(this)
            .setTitle("编辑单元格 R${r + 1}C${c + 1}")
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                withUndo { EditOps.setCellText(it, r, c, input.text.toString()) }
                clearSelection()
            }.show()
    }

    private fun snapshot(): String = HistoryCodec.serialize(
        HistoryPayload(
            HistoryTaskMeta(NIL_UUID, "", 0, 1, 1, false),
            mutableListOf(grid()), mutableListOf(""), mutableListOf(false),
            mutableListOf(""), mutableListOf(""), mutableListOf()
        )
    )

    private fun restore(json: String): TableGrid =
        HistoryCodec.deserialize(json)?.grids?.firstOrNull() ?: RecognitionLogic.emptyGrid()

    private fun withUndo(op: (TableGrid) -> TableGrid) {
        pushUndo()
        grids[current] = op(grid())
        render()
    }

    private fun pushUndo() {
        undoStack.add(Pair(current, snapshot()))
        if (undoStack.size > 60) undoStack.removeAt(0)
        redoStack.clear()
    }

    private fun undo() {
        val entry = undoStack.removeLastOrNull() ?: run { toast("没有可撤销的操作"); return }
        redoStack.add(Pair(current, snapshot()))
        current = entry.first
        grids[current] = restore(entry.second)
        clearSelection()
        render()
    }

    private fun redo() {
        val entry = redoStack.removeLastOrNull() ?: run { toast("没有可恢复的操作"); return }
        undoStack.add(Pair(current, snapshot()))
        current = entry.first
        grids[current] = restore(entry.second)
        clearSelection()
        render()
    }

    /** 空表 → 创建 3×3 空白表格 */
    private fun seedBlank() {
        withUndo { g ->
            var r = g
            repeat(3) { r = EditOps.insertCol(r, r.colCount) }
            repeat(3) { r = EditOps.insertRow(r, r.rowCount) }
            r
        }
    }

    // ---------------- 持久化 / 重新识别 ----------------

    private fun persist(toast: Boolean): Boolean {
        val p = payload ?: app.history.loadTask(taskId).also { payload = it }
            ?: run { if (toast) toast("保存失败：任务数据不可读"); return false }
        p.grids = grids
        p.warnings = warnings
        return try {
            app.history.updateTask(p)
            if (toast) toast("已保存到历史记录")
            true
        } catch (e: Exception) {
            if (toast) toast("保存失败：" + e.message)
            false
        }
    }

    private fun reRecognize() {
        if (busy) return
        val src = payload?.sourcePaths?.getOrNull(current)?.takeIf { it.isNotEmpty() }
            ?: run { toast("该图片没有本地原图副本，无法重新识别"); return }
        busy = true
        render()
        executor.execute {
            try {
                val page: PageRecognition = app.pipeline().reRecognize(java.io.File(src).readBytes())
                runOnUiThread {
                    busy = false
                    pushUndo()
                    grids[current] = page.grid
                    val name = names.getOrNull(current)?.takeIf { it.isNotEmpty() } ?: "图片${current + 1}"
                    warnings = warnings.filter { !it.startsWith("$name：") }.toMutableList()
                    page.warnings.forEach { warnings.add("$name：$it") }
                    persist(false)
                    toast(if (page.mode == "empty") "未识别到文字，已保留空表" else "已重新识别当前图片")
                    render()
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false; toast("重新识别失败：" + e.message); render() }
            }
        }
    }

    // ---------------- 导出 ----------------

    private fun showExportDialog() {
        // v2.0 导出门禁：列冲突必须选定一列才允许导出
        val blockers = ReviewOps.exportBlockers(grids)
        if (blockers.isNotEmpty()) {
            toast(blockers[0])
            showReviewSheet()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 0)
        }
        val nameInput = EditText(this).apply { hint = "文件名"; setText("表格转换") }
        layout.addView(nameInput)
        val modes = RadioGroup(this)
        val labels = listOf("每张图片一个工作表（推荐）", "多图合并为一个工作表", "每张图片单独一个文件")
        labels.forEachIndexed { i, label ->
            modes.addView(RadioButton(this).apply { id = i + 1; text = label; isChecked = i == 0 })
        }
        layout.addView(modes)
        AlertDialog.Builder(this).setTitle("导出为 Excel（.xlsx）").setView(layout)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.export) { _, _ ->
                persist(false)
                val mode = ExportMode.entries.getOrNull((modes.checkedRadioButtonId - 1).coerceAtLeast(0)) ?: ExportMode.PER_IMAGE_SHEETS
                export(mode, nameInput.text.toString())
            }.show()
    }

    private fun export(mode: ExportMode, baseName: String) {
        if (grids.isEmpty()) { toast("没有可导出的工作簿"); return }
        busy = true
        render()
        val snapshotGrids = grids.toList()
        val snapshotNames = names.toList()
        executor.execute {
            try {
                val planned = ExportService(app.history).planAndCopy(taskId, snapshotGrids, snapshotNames, mode, baseName)
                runOnUiThread {
                    busy = false
                    planned.warnings.forEach { toast(it) }
                    if (planned.workbooks.isEmpty()) {
                        toast("没有可导出的工作簿")
                    } else {
                        pendingSaves.clear()
                        planned.workbooks.forEach { pendingSaves.addLast(it) }
                        createDocument.launch(pendingSaves.first().first)
                    }
                    render()
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false; toast("导出失败：" + e.message); render() }
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_TASK_ID = "taskId"
        private const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        private const val NIL_UUID = "00000000-0000-0000-0000-000000000000"

        fun start(context: Context, taskId: String) {
            context.startActivity(Intent(context, EditActivity::class.java).putExtra(EXTRA_TASK_ID, taskId))
        }
    }
}
