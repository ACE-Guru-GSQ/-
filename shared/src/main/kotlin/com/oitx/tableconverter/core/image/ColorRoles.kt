package com.oitx.tableconverter.core.image

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.TextItem
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 文本颜色角色采样（纯 Kotlin）。与 HarmonyOS core/image/ColorRoles.ets 行为一致。
 *
 * OCR 引擎不输出颜色；券商 App 常用红 / 蓝（绿）区分买入与卖出。预处理阶段对每个文本包围盒
 * 在内缩区域取若干采样点，按阈值分类为 red / blue / green，取出现次数最多的角色（至少 2 票）。
 */
object ColorRoles {
    /** 单个像素的颜色角色；非明显彩色返回 "" */
    fun classify(r: Int, g: Int, b: Int): String {
        if (r >= 120 && r - g >= 50 && r - b >= 50) {
            return "red"
        }
        if (b >= 110 && b - r >= 50 && b - g >= 30) {
            return "blue"
        }
        if (g >= 100 && g - r >= 40 && g - b >= 25) {
            return "green"
        }
        return ""
    }

    /** 文本包围盒内的主色角色 */
    fun dominant(rgba: ByteArray, width: Int, height: Int, box: Box): String {
        if (width <= 0 || height <= 0 || rgba.size < width * height * 4) {
            return ""
        }
        val w = box.x1 - box.x0
        val h = box.y1 - box.y0
        if (w <= 0 || h <= 0) {
            return ""
        }
        var red = 0
        var blue = 0
        var green = 0
        val cols = 5
        val rows = 3
        for (ry in 0 until rows) {
            for (cx in 0 until cols) {
                val fx = 0.2 + 0.6 * cx / (cols - 1)
                val fy = 0.25 + 0.5 * ry / (rows - 1)
                val px = min(width - 1, max(0, floor(box.x0 + w * fx).toInt()))
                val py = min(height - 1, max(0, floor(box.y0 + h * fy).toInt()))
                val idx = (py * width + px) * 4
                when (classify(rgba[idx].toInt() and 0xFF, rgba[idx + 1].toInt() and 0xFF, rgba[idx + 2].toInt() and 0xFF)) {
                    "red" -> red++
                    "blue" -> blue++
                    "green" -> green++
                }
            }
        }
        var best = ""
        var bestN = 1
        if (red > bestN) {
            best = "red"
            bestN = red
        }
        if (blue > bestN) {
            best = "blue"
            bestN = blue
        }
        if (green > bestN) {
            best = "green"
        }
        return best
    }

    /** 为一组文本条目写入 colorRole（原地修改） */
    fun apply(rgba: ByteArray, width: Int, height: Int, items: List<TextItem>) {
        for (it in items) {
            val role = dominant(rgba, width, height, it.box)
            if (role.isNotEmpty()) {
                it.colorRole = role
            }
        }
    }
}
