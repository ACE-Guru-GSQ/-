package com.oitx.tableconverter.desktop.export

import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.ExportOptions
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.table.MultiImagePlanner
import com.oitx.tableconverter.core.table.ReviewOps
import com.oitx.tableconverter.core.xlsx.CsvWriter
import com.oitx.tableconverter.core.xlsx.XlsxWriter
import java.io.File

/** 导出格式：XLSX（主交付）或 CSV(Excel)（附加选项，UTF-8 BOM，可被 Excel 直接打开） */
enum class ExportFormat(val extension: String) {
    XLSX("xlsx"),
    CSV("csv")
}

/**
 * 导出（与 Android / HarmonyOS 共用 shared 的 MultiImagePlanner / XlsxWriter / CsvWriter）：
 * 规划工作簿 → 跨截图去重 → 生成文件。导出前必须通过 ReviewOps.exportBlockers（未解决的列冲突会阻止导出）。
 */
object Exporter {
    /** 规划工作簿（纯函数，便于单测） */
    fun plan(grids: List<TableGrid>, names: List<String>, mode: ExportMode, baseName: String, includeDuplicateRows: Boolean): List<WorkbookSpec> {
        return MultiImagePlanner.plan(grids, names, ExportOptions(mode, baseName, includeDuplicateRows))
    }

    /** 导出阻塞项（非空时调用方不得导出） */
    fun blockers(grids: List<TableGrid>): List<String> = ReviewOps.exportBlockers(grids)

    /** 写出文件到 dir，返回写出的文件列表 */
    fun write(dir: File, books: List<WorkbookSpec>, format: ExportFormat): List<File> {
        dir.mkdirs()
        val out = mutableListOf<File>()
        val used = mutableListOf<String>()
        for (wb in books) {
            val base = wb.fileName.removeSuffix(".xlsx")
            if (format == ExportFormat.XLSX) {
                val name = uniqueFileName("$base.xlsx", used)
                used.add(name)
                val f = File(dir, name)
                f.writeBytes(XlsxWriter.buildWorkbook(wb))
                out.add(f)
            } else {
                val sheets = CsvWriter.buildSheets(wb)
                for ((i, sheet) in sheets.withIndex()) {
                    val rawName = if (sheets.size == 1) "$base.csv" else "$base-${sheet.name}.csv"
                    val name = uniqueFileName(safeCsvName(rawName), used)
                    used.add(name)
                    val f = File(dir, name)
                    f.writeBytes(sheet.data)
                    out.add(f)
                }
            }
        }
        return out
    }

    /** 工作表名可能含文件名不允许的字符；非法字符替换为下划线，保留 .csv 后缀 */
    private fun safeCsvName(name: String): String {
        val cleaned = name.map { ch -> if (ch in charArrayOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')) '_' else ch }.joinToString("")
        return MultiImagePlanner.safeFileName(cleaned.removeSuffix(".csv")) + ".csv"
    }

    /** 同目录内去重（不截断文件名；不区分大小写，与 Windows 文件系统一致） */
    fun uniqueFileName(name: String, used: List<String>): String {
        val lowerUsed = used.map { it.lowercase() }
        if (lowerUsed.indexOf(name.lowercase()) < 0) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 2 until 10000) {
            val candidate = "$stem-$i$ext"
            if (lowerUsed.indexOf(candidate.lowercase()) < 0) return candidate
        }
        return "$stem-${used.size}$ext"
    }
}
