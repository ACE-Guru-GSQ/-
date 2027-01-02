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
import com.oitx.tableconverter.core.template.TemplateOptions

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
        tableEngine = { pre, ocrResult -> runTableEngine(pre, ocrResult) },
        templateOptions = { templateSettings() },
        colorSampler = { handle, items -> (handle as? Bitmap)?.let { bmp -> preprocessor.applyColorRoles(bmp, items) } }
    )

    /** 券商成交模板设置（本机保存：编码口径 / 是否输出方向列 / 列冲突选定），默认取模板默认值 */
    fun templateSettings(): TemplateOptions? {
        val prefs = getSharedPreferences(TEMPLATE_PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_CODE_LENGTH) && !prefs.contains(KEY_DIRECTION_COLUMN)) {
            return null
        }
        val def = com.oitx.tableconverter.core.template.ListTemplate.builtin()
        val base = com.oitx.tableconverter.core.template.TemplateRegistry.defaultOptions(java.util.Date(), def)
        base.codeLength = prefs.getInt(KEY_CODE_LENGTH, def.code.defaultLength)
        base.directionColumn = prefs.getBoolean(KEY_DIRECTION_COLUMN, def.output.directionColumn)
        val chosen = prefs.getString(KEY_CHOSEN, null)
        if (!chosen.isNullOrBlank()) {
            try {
                val arr = org.json.JSONArray(chosen)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    base.chosen.add(com.oitx.tableconverter.core.template.TemplateChoice(o.getString("field"), o.getString("header")))
                }
            } catch (e: Exception) {
                // 损坏的设置按默认处理
            }
        }
        return base
    }

    /** 保存券商成交模板设置 */
    fun saveTemplateSettings(codeLength: Int, directionColumn: Boolean, chosen: List<com.oitx.tableconverter.core.template.TemplateChoice>) {
        val prefs = getSharedPreferences(TEMPLATE_PREFS, Context.MODE_PRIVATE)
        val arr = org.json.JSONArray()
        for (c in chosen) {
            arr.put(org.json.JSONObject().put("field", c.field).put("header", c.header))
        }
        prefs.edit()
            .putInt(KEY_CODE_LENGTH, codeLength)
            .putBoolean(KEY_DIRECTION_COLUMN, directionColumn)
            .putString(KEY_CHOSEN, arr.toString())
            .apply()
    }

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
        private const val TEMPLATE_PREFS = "broker_template"
        private const val KEY_CODE_LENGTH = "codeLength"
        private const val KEY_DIRECTION_COLUMN = "directionColumn"
        private const val KEY_CHOSEN = "chosen"

        fun get(context: Context): App = context.applicationContext as App
    }
}
