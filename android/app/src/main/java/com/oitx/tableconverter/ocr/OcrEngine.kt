package com.oitx.tableconverter.ocr

import com.oitx.tableconverter.core.ocr.OcrRawPage

/** OCR 调用失败（引擎不可用 / 识别异常） */
class OcrException(message: String, val code: Int = 0) : Exception(message)

/**
 * 端侧 OCR 引擎抽象。输入为预处理后的图像句柄（Android 上为 Bitmap），
 * 输出为原始识别树（由 core 的 OcrResultNormalizer 统一归一化，保证两平台决策一致）。
 * 测试替身：成功 / 空文本 / 低置信 / 无坐标 / 延迟 / 异常。
 */
interface OcrEngine {
    val name: String

    @Throws(OcrException::class)
    fun recognize(imageHandle: Any, width: Int, height: Int): OcrRawPage
}
