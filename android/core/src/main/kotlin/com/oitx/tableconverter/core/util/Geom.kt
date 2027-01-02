package com.oitx.tableconverter.core.util

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.TextItem
import kotlin.math.max
import kotlin.math.min

/** 几何与通用工具（纯 Kotlin，无依赖）。与 HarmonyOS core/util/Geom.ets 行为一致。 */
object Geom {
    fun clamp(v: Double, lo: Double, hi: Double): Double {
        if (v < lo) return lo
        if (v > hi) return hi
        return v
    }

    fun boxArea(b: Box): Double = max(0.0, b.x1 - b.x0) * max(0.0, b.y1 - b.y0)

    fun centerX(b: Box): Double = (b.x0 + b.x1) / 2

    fun centerY(b: Box): Double = (b.y0 + b.y1) / 2

    /** 一维区间交叠长度（>=0） */
    fun overlap1d(a0: Double, a1: Double, b0: Double, b1: Double): Double = min(a1, b1) - max(a0, b0)

    /** 两个盒子在 y 轴上的交叠 / 两者较小高度 */
    fun vOverlapRatio(a: Box, b: Box): Double {
        val ov = overlap1d(a.y0, a.y1, b.y0, b.y1)
        val minH = min(max(1.0, a.y1 - a.y0), max(1.0, b.y1 - b.y0))
        return ov / minH
    }

    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val arr = values.sorted()
        val mid = arr.size / 2
        if (arr.size % 2 == 1) return arr[mid]
        return (arr[mid - 1] + arr[mid]) / 2
    }

    /** 视觉宽度：CJK 与全角字符按 2 计 */
    fun visualLen(text: String): Int {
        var n = 0
        for (ch in text.codePoints()) {
            n += if (ch > 0x2E7F) 2 else 1
        }
        return n
    }

    /**
     * 工作表名清洗（符合 Excel 约束）：去非法字符 \ / ? * [ ] :，限 31 字符，
     * 首尾不得为单引号或空白，不得为空，不得使用保留名 History。
     */
    fun sanitizeSheetName(name: String): String {
        var cleaned = name.replace(Regex("[\\\\/?*\\[\\]:]"), " ")
        if (cleaned.length > 31) cleaned = cleaned.substring(0, 31)
        cleaned = cleaned.replace(Regex("^['\\s]+|['\\s]+$"), "")
        if (cleaned.isEmpty()) cleaned = "Sheet"
        if (cleaned.equals("history", ignoreCase = true)) cleaned = "History_"
        return cleaned
    }

    /** 全部条目的包围盒（items 为空时返回零盒） */
    fun bounds(items: List<TextItem>): Box {
        var x0 = Double.MAX_VALUE
        var y0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE
        var y1 = -Double.MAX_VALUE
        for (it in items) {
            x0 = min(x0, it.box.x0)
            y0 = min(y0, it.box.y0)
            x1 = max(x1, it.box.x1)
            y1 = max(y1, it.box.y1)
        }
        if (x0 > x1 || y0 > y1) return Box(0.0, 0.0, 0.0, 0.0)
        return Box(x0, y0, x1, y1)
    }

    /** 升序去重：相邻差值小于 tolerance 的取中值合并 */
    fun dedupeSorted(values: List<Double>, tolerance: Double): List<Double> {
        val sorted = values.sorted()
        val out = mutableListOf<Double>()
        var group = mutableListOf<Double>()
        for (v in sorted) {
            if (group.isNotEmpty() && v - group[group.size - 1] > tolerance) {
                out.add(median(group))
                group = mutableListOf()
            }
            group.add(v)
        }
        if (group.isNotEmpty()) out.add(median(group))
        return out
    }
}
