package com.oitx.tableconverter.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.ocr.OcrRawBlock
import com.oitx.tableconverter.core.ocr.OcrRawLine
import com.oitx.tableconverter.core.ocr.OcrRawPage
import com.oitx.tableconverter.core.ocr.OcrRawPoint
import com.oitx.tableconverter.core.ocr.OcrRawWord

/**
 * ML Kit 端侧文字识别（中文模型，同时覆盖拉丁字符；模型随 APK 打包，完全离线）。
 * 只把 ML Kit 的 Text 树映射为原始识别树（blocks→lines→elements，坐标在元素级），
 * 归一化与表格还原由 core 模块统一处理。必须在后台线程调用（内部 Tasks.await）。
 */
class MlKitOcrEngine : OcrEngine {
    override val name: String = "MLKit(text-recognition-chinese)"

    private val recognizer = lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }

    override fun recognize(imageHandle: Any, width: Int, height: Int): OcrRawPage {
        val bitmap = imageHandle as? Bitmap ?: throw OcrException("图像类型不支持")
        val result: Text = try {
            Tasks.await(recognizer.value.process(InputImage.fromBitmap(bitmap, 0)))
        } catch (e: Exception) {
            throw OcrException("端侧文字识别失败：" + (e.message ?: e.javaClass.simpleName))
        }
        val blocks = result.textBlocks.map { b ->
            OcrRawBlock(
                value = b.text,
                lines = b.lines.map { l ->
                    OcrRawLine(
                        value = l.text,
                        words = l.elements.map { e ->
                            OcrRawWord(
                                value = e.text,
                                cornerPoints = e.boundingBox?.let { rectToPoints(it) },
                                points = null,
                                boundingBox = e.boundingBox?.let { rectToBox(it) }
                            )
                        },
                        boundingBox = l.boundingBox?.let { rectToBox(it) }
                    )
                }
            )
        }
        return OcrRawPage(value = result.text, blocks = blocks)
    }

    /** 释放识别器（再次使用时会按需重建） */
    fun close() {
        if (recognizer.isInitialized()) {
            recognizer.value.close()
        }
    }

    companion object {
        fun rectToBox(r: Rect): Box =
            Box(r.left.toDouble(), r.top.toDouble(), r.right.toDouble(), r.bottom.toDouble())

        fun rectToPoints(r: Rect): List<OcrRawPoint> = listOf(
            OcrRawPoint(r.left.toDouble(), r.top.toDouble()),
            OcrRawPoint(r.right.toDouble(), r.top.toDouble()),
            OcrRawPoint(r.right.toDouble(), r.bottom.toDouble()),
            OcrRawPoint(r.left.toDouble(), r.bottom.toDouble())
        )
    }
}
