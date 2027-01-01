package com.oitx.tableconverter.export

import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.ExportOptions
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.table.MultiImagePlanner
import com.oitx.tableconverter.core.xlsx.XlsxWriter
import com.oitx.tableconverter.history.HistoryStore
import java.io.File

data class PlannedExport(val workbooks: List<Pair<String, ByteArray>>, val warnings: List<String>, val copies: List<File>)

/** 导出：规划工作簿 → 生成 XLSX 字节 → 应用内副本（始终）→ 由页面通过 SAF 保存到用户选择的位置 */
class ExportService(private val store: HistoryStore) {

    fun planAndCopy(taskId: String, grids: List<com.oitx.tableconverter.core.model.TableGrid>, names: List<String>, mode: ExportMode, baseName: String): PlannedExport {
        val specs: List<WorkbookSpec> = MultiImagePlanner.plan(grids, names, ExportOptions(mode, baseName))
        val out = mutableListOf<Pair<String, ByteArray>>()
        val warnings = mutableListOf<String>()
        val copies = mutableListOf<File>()
        for (wb in specs) {
            out.add(Pair(wb.fileName, XlsxWriter.buildWorkbook(wb)))
            warnings.addAll(wb.warnings)
            try {
                copies.add(store.saveExportCopy(taskId, wb.fileName, out.last().second))
            } catch (e: Exception) {
                warnings.add("应用内副本保存失败：" + wb.fileName)
            }
        }
        return PlannedExport(out, warnings, copies)
    }
}
