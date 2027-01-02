package com.oitx.tableconverter

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.rapidtable.RapidTableResult
import com.oitx.tableconverter.core.rapidtable.RapidTableEngine
import com.oitx.tableconverter.history.HistoryStore
import com.oitx.tableconverter.image.BitmapPreprocessor
import com.oitx.tableconverter.ocr.OcrEngine
import com.oitx.tableconverter.ocr.RapidOcrEngine
import com.oitx.tableconverter.pipeline.ImportedPhoto
import com.oitx.tableconverter.pipeline.PipelineController
import com.oitx.tableconverter.pipeline.PreprocessedPage

/**
 * 应用级单例：历史存储、端侧 OCR（RapidOCR）、表格结构模型（RapidTable SLANet）、预处理器、待识别图片。
 * 模型文件随 APK assets 打包（models/table/），首次使用时加载并常驻内存。
 */
class App : Application() {
    val history: HistoryStore by lazy { HistoryStore(filesDir) }
    val ocr: OcrEngine by lazy { RapidOcrEngine(this) }
    val preprocessor: BitmapPreprocessor by lazy { BitmapPreprocessor() }

    /** RapidTable 表格结构引擎：单例 OrtSession（SLANet，assets 内模型），懒加载 */
    private val tableEngineHolder = lazy { createTableEngine() }

    /** 待识别图片（页面间传递，避免通过 Intent 传输大字节数组） */
    var pendingPhotos: List<ImportedPhoto> = emptyList()

    fun pipeline(): PipelineController = PipelineController(
        store = history,
        engine = ocr,
        preprocessor = { bytes -> preprocessor.preprocess(bytes) },
        thumbnailer = { page, side -> preprocessor.thumbnail(page, side) },
        pageReleaser = { page -> preprocessor.release(page) },
        tableEngine = { pre, ocrResult -> runTableEngine(pre, ocrResult) }
    )

    /** 表格结构模型推理：Bitmap → ARGB 像素 → SLANet；模型不可用/异常时返回 null（回退几何算法） */
    private fun runTableEngine(pre: PreprocessedPage, ocrResult: OcrPageResult): RapidTableResult? {
        val engine = try {
            tableEngineHolder.value
        } catch (e: Exception) {
            return null
        }
        val bmp = pre.imageHandle as? Bitmap ?: return null
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return engine.recognize(argb, bmp.width, bmp.height, ocrResult.items)
    }

    private fun createTableEngine(): RapidTableEngine {
        val bytes = assets.open(SLANET_ASSET).use { it.readBytes() }
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            // 与移动端推理常见配置一致：单线程内联算子，降低内存峰值
            setIntraOpNumThreads(2)
        }
        val session = env.createSession(bytes, options)
        return RapidTableEngine(session, RapidTableEngine.readVocab(session))
    }

    override fun onTerminate() {
        if (tableEngineHolder.isInitialized()) {
            runCatching { tableEngineHolder.value.close() }
        }
        (ocr as? RapidOcrEngine)?.close()
        super.onTerminate()
    }

    companion object {
        private const val SLANET_ASSET = "ch_ppstructure_mobile_v2_SLANet.onnx"

        fun get(context: Context): App = context.applicationContext as App
    }
}
