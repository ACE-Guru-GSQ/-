package com.oitx.tableconverter.desktop.ocr

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.ocr.OcrRawBlock
import com.oitx.tableconverter.core.ocr.OcrRawLine
import com.oitx.tableconverter.core.ocr.OcrRawPage
import com.oitx.tableconverter.core.ocr.OcrRawPoint
import com.oitx.tableconverter.core.ocr.OcrRawWord
import io.github.hzkitty.RapidOCR
import io.github.hzkitty.entity.OcrResult
import io.github.hzkitty.entity.RecResult
import java.awt.image.BufferedImage

/** 桌面 OCR 引擎抽象：输入预处理后的图像，输出与 HarmonyOS / Android 同构的原始识别树 */
interface OcrDesktopEngine {
    val name: String

    /** 同步识别（内部含 ONNX 推理，必须在后台线程调用） */
    fun recognize(image: BufferedImage): OcrRawPage
}

/**
 * RapidOCR4j 桌面端适配器（复用 hzkitty/RapidOCR4j，Apache-2.0）。
 *
 * RapidOCR4j 内置 PP-OCRv4 det/rec 与 v2.0 cls 三个 ONNX 模型（随 jar 分发，经 onnxruntime 推理）；
 * 本类只做「RapidOCR 结果 → 原始识别树」的映射，归一化与表格还原由 shared 核心统一处理
 * （与 Android RapidOcrEngine 的映射方式一致：每条识别结果即一行，带四点框）。
 * 模型版本与 Android 侧（PP-OCRv3）不同，这是 RapidOCR4j 1.0.3 的既定事实，已在文档中如实标注。
 */
class RapidOcrDesktopEngine : OcrDesktopEngine {
    override val name: String = "RapidOCR4j(onnxruntime, PP-OCRv4 det/rec + cls v2.0)"

    private val engine: RapidOCR = RapidOCR.create()

    override fun recognize(image: BufferedImage): OcrRawPage {
        val result = try {
            engine.run(image)
        } catch (e: Exception) {
            throw OcrDesktopException("本地 OCR 失败：" + (e.message ?: e.javaClass.simpleName))
        }
        return toRawPage(result)
    }

    class OcrDesktopException(message: String) : Exception(message)

    companion object {
        /** RapidOCR4j 结果 → 原始识别树（纯函数，便于单测） */
        fun toRawPage(result: OcrResult): OcrRawPage {
            val lines = mutableListOf<OcrRawLine>()
            val recs = result.recRes ?: emptyList()
            for (rec in recs) {
                val line = toRawLine(rec) ?: continue
                lines.add(line)
            }
            val text = result.strRes ?: lines.mapNotNull { it.value }.joinToString("\n")
            return OcrRawPage(
                value = text,
                blocks = listOf(OcrRawBlock(value = text, lines = lines)),
                lines = lines
            )
        }

        fun toRawLine(rec: RecResult): OcrRawLine? {
            val text = rec.text ?: return null
            if (text.isEmpty()) return null
            val boxes: Array<out org.opencv.core.Point>? = rec.dtBoxes
            val points = ArrayList<OcrRawPoint>()
            if (boxes != null) {
                for (p in boxes) {
                    points.add(OcrRawPoint(p.x, p.y))
                }
            }
            val confidence = rec.confidence.toDouble()
            return OcrRawLine(
                value = text,
                words = listOf(OcrRawWord(value = text, cornerPoints = points, confidence = confidence)),
                boundingBox = boxOf(points),
                confidence = confidence
            )
        }

        private fun boxOf(points: List<OcrRawPoint>): Box? {
            val xs = points.mapNotNull { it.x }
            val ys = points.mapNotNull { it.y }
            if (xs.isEmpty() || ys.isEmpty()) return null
            return Box(xs.min(), ys.min(), xs.max(), ys.max())
        }
    }
}
