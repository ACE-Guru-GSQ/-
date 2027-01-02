package com.oitx.tableconverter.core.rapidtable

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 表格结构模型（SLANet）预处理。
 *
 * 移植自 RapidTable（Apache-2.0，RapidAI）rapid_table/table_structure/pp_structure/pre_process.py：
 *   1) 长边等比缩放到 maxLen（488），缩放尺寸按 Python int() 向零截断；
 *   2) 归一化 (px/255 - mean) / std（mean/std 按通道序应用；通道序与原实现一致，
 *      即第 0 通道对应图像第 0 通道，RapidTable 读图为 BGR）；
 *   3) 右下补零到 maxLen×maxLen；
 *   4) HWC → CHW。
 * 输入为 ARGB 像素数组（与 Android Bitmap.getPixels 一致），内部转为 BGR。
 */
class TablePreprocess(private val maxLen: Int = 488) {

    /** 与 PaddleOCR/RapidTable 一致的 ImageNet 均值/方差（忠实复刻原实现的通道应用顺序） */
    private val mean = doubleArrayOf(0.485, 0.456, 0.406)
    private val std = doubleArrayOf(0.229, 0.224, 0.225)

    /** 输出张量形状 [3][maxLen*maxLen]（CHW，float） */
    fun process(argb: IntArray, width: Int, height: Int): PreprocessResult {
        require(width > 0 && height > 0 && argb.size >= width * height) { "非法图像尺寸" }
        val ratio = maxLen.toDouble() / max(width, height).toDouble()
        val resizeW = (width * ratio).toInt().coerceIn(1, maxLen)
        val resizeH = (height * ratio).toInt().coerceIn(1, maxLen)

        val bgr = resizeBilinear(argb, width, height, resizeW, resizeH)

        val tensor = Array(3) { FloatArray(maxLen * maxLen) }
        for (y in 0 until resizeH) {
            for (x in 0 until resizeW) {
                val px = bgr[y * resizeW + x]
                val channelValues = intArrayOf((px shr 16) and 0xFF, (px shr 8) and 0xFF, px and 0xFF) // B, G, R
                for (ch in 0 until 3) {
                    val norm = (channelValues[ch] / 255.0 - mean[ch]) / std[ch]
                    tensor[ch][y * maxLen + x] = norm.toFloat()
                }
            }
        }
        return PreprocessResult(tensor, width, height, ratio)
    }

    /** 双线性缩放（像素中心对齐，与 OpenCV INTER_LINEAR 一致的映射），输出 BGR 像素 */
    internal fun resizeBilinear(argb: IntArray, w: Int, h: Int, dw: Int, dh: Int): IntArray {
        if (dw == w && dh == h) {
            return IntArray(argb.size) { i -> toBgr(argb[i]) }
        }
        val out = IntArray(dw * dh)
        val sx = w.toDouble() / dw
        val sy = h.toDouble() / dh
        for (y in 0 until dh) {
            val fy = (y + 0.5) * sy - 0.5
            val y0 = fy.toInt().coerceIn(0, h - 1)
            val y1 = (y0 + 1).coerceIn(0, h - 1)
            val wy = fy - y0
            for (x in 0 until dw) {
                val fx = (x + 0.5) * sx - 0.5
                val x0 = fx.toInt().coerceIn(0, w - 1)
                val x1 = (x0 + 1).coerceIn(0, w - 1)
                val wx = fx - x0
                val p00 = toBgr(argb[y0 * w + x0])
                val p01 = toBgr(argb[y0 * w + x1])
                val p10 = toBgr(argb[y1 * w + x0])
                val p11 = toBgr(argb[y1 * w + x1])
                val b = lerp2(lerp2((p00 shr 16) and 0xFF, (p01 shr 16) and 0xFF, wx), lerp2((p10 shr 16) and 0xFF, (p11 shr 16) and 0xFF, wx), wy)
                val g = lerp2(lerp2((p00 shr 8) and 0xFF, (p01 shr 8) and 0xFF, wx), lerp2((p10 shr 8) and 0xFF, (p11 shr 8) and 0xFF, wx), wy)
                val r = lerp2(lerp2(p00 and 0xFF, p01 and 0xFF, wx), lerp2(p10 and 0xFF, p11 and 0xFF, wx), wy)
                out[y * dw + x] = (b shl 16) or (g shl 8) or r
            }
        }
        return out
    }

    private fun toBgr(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (b shl 16) or (g shl 8) or r
    }

    /** 双线性插值（0..255 值域；四舍五入，与 OpenCV 定点实现的差异在模型输入容忍范围内） */
    private fun lerp2(a: Int, b: Int, t: Double): Int = (a + (b - a) * t).roundToInt()
}

/** 预处理输出：CHW 张量 + 原图尺寸与缩放比 */
class PreprocessResult(
    val tensor: Array<FloatArray>,
    val origWidth: Int,
    val origHeight: Int,
    val ratio: Double
)
