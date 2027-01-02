package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.ExportOptions
import com.oitx.tableconverter.core.model.MergeRange
import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.util.Geom

/**
 * 多图导出规划器（纯 Kotlin）。
 * 与 HarmonyOS core/table/MultiImagePlanner.ets 行为一致。
 *
 * 三种导出方式：
 *  - PER_IMAGE_SHEETS：一个 XLSX，每张图片一个工作表（默认）
 *  - MERGED_SHEET    ：多图合并为一个工作表（列数不同则拒绝合并并回退）
 *  - SEPARATE_FILES  ：每张图片一个独立 XLSX 文件
 */
object MultiImagePlanner {
    /** JS String.trim() 的等价实现（ECMAScript WhiteSpace ∪ LineTerminator） */
    private val JS_TRIM = Regex("^[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+|[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+$")

    private val ILLEGAL_FILE_CHARS = Regex("[\\\\/?*\\[\\]:\"<>|]")

    fun plan(grids: List<TableGrid>, names: List<String>, opt: ExportOptions): List<WorkbookSpec> {
        // v2.0：跨截图去重（重叠长截图 / 重复导入）；模板网格中重复行标 duplicate，默认不导出
        val dedup = ReviewOps.dedupAcrossGrids(grids)
        val work = dedup.grids
        val convert = ConvertOptions(includeDuplicateRows = opt.includeDuplicateRows)
        if (opt.mode == ExportMode.SEPARATE_FILES) {
            return MultiImagePlanner.separateFiles(work, names, opt.baseName, convert)
        }
        if (opt.mode == ExportMode.MERGED_SHEET) {
            val merged = MultiImagePlanner.tryMergeSingleSheet(work, opt.baseName, convert)
            if (merged != null) {
                if (dedup.duplicates > 0) {
                    merged.warnings.add(dedup.duplicates.toString() + " 条与其他截图重复的记录已去重跳过")
                }
                return listOf(merged)
            }
            // 结构不一致 → 回退为每图一表（不强行合并）
            val fallback = MultiImagePlanner.perImageSheets(work, names, opt.baseName, convert)
            if (fallback.isNotEmpty()) {
                fallback[0].warnings.add(0, "各图片表格列数不一致，已回退为“每图一个工作表”导出")
            }
            return fallback
        }
        val out = MultiImagePlanner.perImageSheets(work, names, opt.baseName, convert)
        if (dedup.duplicates > 0 && out.isNotEmpty()) {
            out[0].warnings.add(dedup.duplicates.toString() + " 条与其他截图重复的记录已去重跳过")
        }
        return out
    }

    /** 一个工作簿，每图一个工作表 */
    fun perImageSheets(grids: List<TableGrid>, names: List<String>, baseName: String, convert: ConvertOptions? = null): List<WorkbookSpec> {
        val sheets = mutableListOf<WorksheetSpec>()
        val usedNames = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        for (i in grids.indices) {
            var sheetName = sheetBaseName(names, i)
            sheetName = Geom.sanitizeSheetName(sheetName)
            sheetName = MultiImagePlanner.uniqueName(sheetName, usedNames)
            usedNames.add(sheetName)
            sheets.add(GridConverter.toWorksheet(grids[i], sheetName, convert))
        }
        val wb = WorkbookSpec(
            fileName = MultiImagePlanner.safeFileName(baseName) + ".xlsx",
            sheets = sheets,
            warnings = warnings
        )
        return listOf(wb)
    }

    /** 合并为一个工作表；列数不一致返回 null */
    fun tryMergeSingleSheet(grids: List<TableGrid>, baseName: String, convert: ConvertOptions? = null): WorkbookSpec? {
        if (grids.isEmpty()) {
            return null
        }
        val colCount = grids[0].colCount
        for (g in grids) {
            if (g.colCount != colCount) {
                return null
            }
        }
        val rows = mutableListOf<MutableList<SheetCell?>>()
        val merges = mutableListOf<MergeRange>()
        var rowOffset = 0
        for (i in grids.indices) {
            val ws = GridConverter.toWorksheet(grids[i], "", convert)
            var headerRows = 0
            var contributed = 0
            for (row in ws.rows) {
                // 模板网格合并时跳过第 2 张及以后网格的表头行（普通表格保持原有拼接行为）
                if (i > 0 && ws.hasHeader && headerRows == 0 && grids[i].mode == TableMode.TEMPLATE) {
                    headerRows++
                    continue
                }
                // 分隔行：仅在该网格确实贡献了数据行时才在其首个数据行前插入（避免尾部多余空行）
                if (contributed == 0 && rows.isNotEmpty() && i > 0) {
                    val sepRow = mutableListOf<SheetCell?>()
                    for (c in 0 until colCount) {
                        sepRow.add(SheetCell(text = "", kind = ValueKind.TEXT, num = 0.0, percent = false, conf = 1.0, lowConfidence = false))
                    }
                    rows.add(sepRow)
                }
                rows.add(row)
                contributed++
            }
            for (mg in ws.merges) {
                merges.add(MergeRange(r1 = mg.r1 + rowOffset, c1 = mg.c1, r2 = mg.r2 + rowOffset, c2 = mg.c2))
            }
            rowOffset = rows.size
        }
        val sheet = WorksheetSpec(
            name = "合并结果",
            title = "",
            hasHeader = grids[0].hasHeader,
            rows = rows,
            merges = merges,
            colCount = colCount,
            columnKinds = grids[0].columnKinds.toMutableList()
        )
        val wb = WorkbookSpec(
            fileName = MultiImagePlanner.safeFileName(baseName) + ".xlsx",
            sheets = mutableListOf(sheet),
            warnings = mutableListOf()
        )
        return wb
    }

    /** 每图一个文件 */
    fun separateFiles(grids: List<TableGrid>, names: List<String>, baseName: String, convert: ConvertOptions? = null): List<WorkbookSpec> {
        val out = mutableListOf<WorkbookSpec>()
        for (i in grids.indices) {
            val sheetName = Geom.sanitizeSheetName(sheetBaseName(names, i))
            val ws = GridConverter.toWorksheet(grids[i], sheetName, convert)
            val idx = if (i + 1 < 10) "0" + (i + 1) else (i + 1).toString()
            val wb = WorkbookSpec(
                fileName = MultiImagePlanner.safeFileName(baseName) + "_" + idx + ".xlsx",
                sheets = mutableListOf(ws),
                warnings = mutableListOf()
            )
            out.add(wb)
        }
        return out
    }

    fun safeFileName(base: String): String {
        var name = JS_TRIM.replace(ILLEGAL_FILE_CHARS.replace(base, "_"), "")
        if (name.isEmpty()) {
            name = "表格转换"
        }
        if (name.length > 80) {
            name = name.substring(0, 80)
        }
        return name
    }

    /** 去重并保持总长 ≤31（否则追加后缀会超出 Excel 限制）。TS 中为 private，这里开放以便单元测试。 */
    fun uniqueName(name: String, used: List<String>): String {
        val lowerUsed = used.map { it.lowercase() }
        if (lowerUsed.indexOf(name.lowercase()) < 0) {
            return name
        }
        for (i in 2 until 1000) {
            val suffix = "_" + i
            val base = if (name.length + suffix.length > 31) name.substring(0, 31 - suffix.length) else name
            val candidate = Geom.sanitizeSheetName(base) + suffix
            if (lowerUsed.indexOf(candidate.lowercase()) < 0) {
                return candidate
            }
        }
        val last = "_" + used.size
        return Geom.sanitizeSheetName(name.substring(0, 31 - last.length)) + last
    }

    /** TS: names[i] && names[i].length > 0 ? names[i] : '图' + (i + 1)（names 缺项或为空时回退） */
    private fun sheetBaseName(names: List<String>, i: Int): String =
        if (i < names.size && names[i].isNotEmpty()) names[i] else "图" + (i + 1)
}
