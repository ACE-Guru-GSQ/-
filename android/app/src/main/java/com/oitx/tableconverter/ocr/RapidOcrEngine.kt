package com.oitx.tableconverter.ocr

import android.content.Context
import android.graphics.Bitmap
import com.benjaminwan.ocrlibrary.OcrEngine as BenOcrEngine
import com.benjaminwan.ocrlibrary.models.DetPoint
import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.ocr.OcrRawBlock
import com.oitx.tableconverter.core.ocr.OcrRawLine
import com.oitx.tableconverter.core.ocr.OcrRawPage
import com.oitx.tableconverter.core.ocr.OcrRawPoint
import com.oitx.tableconverter.core.ocr.OcrRawWord

/**
 * RapidOCR 端侧引擎适配器（复用 RapidAI/RapidOcrAndroidOnnxCompose 的成熟实现，Apache-2.0）。
 *
 * OcrLibrary 内置 PP-OCRv3 det/cls/rec 三个 onnx 模型与词表（随 APK assets 打包），
 * 经 onnxruntime 端侧推理；本类只做「OcrLibrary 结果 → 原始识别树」的映射，
 * 归一化与表格还原由 core 模块统一处理（与 HarmonyOS 同一决策路径）。
 * 必须在后台线程调用（内部含同步推理）。
 */
class RapidOcrEngine(context: Context) : OcrEngine {
    override val name: String = "RapidOCR(onnxruntime, PP-OCRv3)"

    private val engine: BenOcrEngine = BenOcrEngine(context)

    override fun recognize(imageHandle: Any, width: Int, height: Int): OcrRawPage {
        val bmp = imageHandle as? Bitmap ?: throw OcrException("图像类型不支持（需要 Bitmap）")
        val result = try {
            // 参数取 RapidOCR 默认推荐值：不放大、不额外白边；图片已在预处理阶段限幅
            engine.detect(bmp, false, 0, 0, 0.5f, 0.3f, 1.6f, false, false)
        } catch (e: Throwable) {
            throw OcrException("端侧 OCR 失败：" + (e.message ?: e.javaClass.simpleName))
        }
        val lines = mutableListOf<OcrRawLine>()
        for (i in result.detResults.indices) {
            val det = result.detResults[i]
            val rec = result.recResults.getOrNull(i) ?: continue
            if (rec.text.isEmpty()) continue
            val points = det.points.map { p: DetPoint -> OcrRawPoint(p.x.toDouble(), p.y.toDouble()) }
            val score = if (rec.charScores.isEmpty()) 1.0 else rec.charScores.map { it.toDouble() }.average()
            lines.add(
                OcrRawLine(
                    value = rec.text, words = listOf(
                        OcrRawWord(value = rec.text, cornerPoints = points, points = null, boundingBox = null)
                    ),
                    boundingBox = boxOf(points)
                )
            )
        }
        return OcrRawPage(
            value = result.text, blocks = listOf(OcrRawBlock(value = result.text, lines = lines)),
            lines = null
        )
    }

    private fun boxOf(points: List<OcrRawPoint>): Box? {
        if (points.isEmpty()) return null
        return Box(points.minOf { it.x ?: 0.0 }, points.minOf { it.y ?: 0.0 },
            points.maxOf { it.x ?: 0.0 }, points.maxOf { it.y ?: 0.0 })
    }

    fun close() {
        engine.close()
    }
}
