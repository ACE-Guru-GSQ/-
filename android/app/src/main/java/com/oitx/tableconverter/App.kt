package com.oitx.tableconverter

import android.app.Application
import android.content.Context
import com.oitx.tableconverter.history.HistoryStore
import com.oitx.tableconverter.image.BitmapPreprocessor
import com.oitx.tableconverter.ocr.MlKitOcrEngine
import com.oitx.tableconverter.ocr.OcrEngine
import com.oitx.tableconverter.pipeline.ImportedPhoto
import com.oitx.tableconverter.pipeline.PipelineController

/** 应用级单例：历史存储、OCR 引擎、预处理器、待识别图片（跨页面传递） */
class App : Application() {
    val history: HistoryStore by lazy { HistoryStore(filesDir) }
    val ocr: OcrEngine by lazy { MlKitOcrEngine() }
    val preprocessor: BitmapPreprocessor by lazy { BitmapPreprocessor() }

    /** 待识别图片（页面间传递，避免通过 Intent 传输大字节数组） */
    var pendingPhotos: List<ImportedPhoto> = emptyList()

    fun pipeline(): PipelineController = PipelineController(
        store = history,
        engine = ocr,
        preprocessor = { bytes -> preprocessor.preprocess(bytes) },
        thumbnailer = { page, side -> preprocessor.thumbnail(page, side) },
        pageReleaser = { page -> preprocessor.release(page) }
    )

    companion object {
        fun get(context: Context): App = context.applicationContext as App
    }
}
