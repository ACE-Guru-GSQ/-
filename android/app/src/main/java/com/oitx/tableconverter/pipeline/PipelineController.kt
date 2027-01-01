package com.oitx.tableconverter.pipeline

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.ocr.OcrResultNormalizer
import com.oitx.tableconverter.core.ocr.RecognitionLogic.PageRecognition
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.history.HistoryStore
import com.oitx.tableconverter.ocr.OcrEngine

/** 预处理结果：图像句柄（Android 为 Bitmap）+ 尺寸 + 检测到的表格线 + 去斜角度 */
class PreprocessedPage(
    val imageHandle: Any,
    val width: Int,
    val height: Int,
    val gridLines: GridLines,
    val deskewAngle: Int,
    val otsuThreshold: Int
)

class ImportedPhoto(val bytes: ByteArray, val name: String)

data class PipelineProgress(val current: Int, val total: Int, val phase: String, val name: String)

data class PipelineOutput(
    val taskId: String,
    val grids: List<TableGrid>,
    val names: List<String>,
    val thumbnails: List<String>,
    val sourcePaths: List<String>,
    val degraded: List<Boolean>,
    val failed: List<Boolean>,
    val warnings: List<String>
)

/**
 * 识别流水线（与 HarmonyOS PipelineController 同一流程）：
 * beginTask → 逐图（存档原图 → 预处理 → OCR → RecognitionLogic 决策 → 缩略图）→ completeTask；
 * 取消或整体失败 → discardTask 整体清理；单图失败不阻断批次（占位空表 + failed 标记）。
 * 通过构造注入 OCR 引擎、预处理器与缩略图器，测试使用替身覆盖成功/空/低置信/无坐标/延迟/异常。
 */
class PipelineController(
    private val store: HistoryStore,
    private val engine: OcrEngine,
    private val preprocessor: (ByteArray) -> PreprocessedPage,
    private val thumbnailer: (PreprocessedPage, Int) -> ByteArray?,
    /** 页面处理完毕（成功或失败）后释放图像资源（Android：Bitmap.recycle） */
    private val pageReleaser: (PreprocessedPage) -> Unit = {}
) {

    fun run(
        photos: List<ImportedPhoto>,
        onProgress: (PipelineProgress) -> Boolean,
        isCancelled: () -> Boolean
    ): PipelineOutput {
        val grids = mutableListOf<TableGrid>()
        val names = mutableListOf<String>()
        val thumbnails = mutableListOf<String>()
        val sourcePaths = mutableListOf<String>()
        val degraded = mutableListOf<Boolean>()
        val failed = mutableListOf<Boolean>()
        val warnings = mutableListOf<String>()
        val taskId = store.beginTask()
        try {
            photos.forEachIndexed { i, photo ->
                if (isCancelled()) throw CancelledException()
                if (!onProgress(PipelineProgress(i + 1, photos.size, PHASE_READ, photo.name))) throw CancelledException()
                try {
                    // 1. 原图副本存入任务目录
                    val sourcePath = try {
                        val f = store.sourceFile(taskId, i)
                        f.writeBytes(photo.bytes)
                        f.absolutePath
                    } catch (e: Exception) {
                        ""
                    }
                    // 2. 预处理
                    onProgress(PipelineProgress(i + 1, photos.size, PHASE_PREPROCESS, photo.name))
                    val pre = preprocessor(photo.bytes)
                    try {
                        if (isCancelled()) throw CancelledException()
                        // 3. 本地 OCR
                        onProgress(PipelineProgress(i + 1, photos.size, PHASE_OCR, photo.name))
                        val page = recognize(pre)
                        if (isCancelled()) throw CancelledException()
                        // 4. 结构还原（统一决策）
                        onProgress(PipelineProgress(i + 1, photos.size, PHASE_STRUCTURE, photo.name))
                        grids.add(page.grid)
                        page.warnings.forEach { warnings.add(photo.name + "：" + it) }
                        degraded.add(page.mode == "degraded")
                        failed.add(false)
                        // 5. 缩略图（失败不阻断）
                        thumbnails.add(try {
                            val png = thumbnailer(pre, 240)
                            if (png != null) store.thumbFile(taskId, i).let { it.writeBytes(png); it.absolutePath } else ""
                        } catch (e: Exception) {
                            ""
                        })
                        sourcePaths.add(sourcePath)
                        names.add(photo.name)
                    } finally {
                        pageReleaser(pre)
                    }
                } catch (e: CancelledException) {
                    throw e
                } catch (e: Exception) {
                    warnings.add(photo.name + " 处理失败：" + (e.message ?: e.javaClass.simpleName))
                    grids.add(RecognitionLogic.emptyGrid())
                    names.add(photo.name)
                    thumbnails.add("")
                    sourcePaths.add("")
                    degraded.add(false)
                    failed.add(true)
                }
            }
            onProgress(PipelineProgress(photos.size, photos.size, PHASE_SAVE, ""))
            store.completeTask(taskId, names, grids, degraded, sourcePaths, thumbnails, warnings)
        } catch (e: Exception) {
            store.discardTask(taskId)
            throw e
        }
        return PipelineOutput(taskId, grids, names, thumbnails, sourcePaths, degraded, failed, warnings)
    }

    /** OCR → 归一化 → 决策（首次识别与"重新识别"共用） */
    fun recognize(pre: PreprocessedPage): PageRecognition {
        val raw = try {
            engine.recognize(pre.imageHandle, pre.width, pre.height)
        } catch (e: Exception) {
            throw OcrFailedException("系统文字识别失败：" + (e.message ?: e.javaClass.simpleName))
        }
        val ocr: OcrPageResult = OcrResultNormalizer.normalize(raw, pre.width, pre.height)
        return RecognitionLogic.buildPageGrid(ocr, pre.gridLines, pre.width, pre.height)
    }

    /** 重新识别单图 */
    fun reRecognize(sourceBytes: ByteArray): PageRecognition {
        val pre = preprocessor(sourceBytes)
        try {
            return recognize(pre)
        } finally {
            pageReleaser(pre)
        }
    }

    class CancelledException : Exception("已取消")
    class OcrFailedException(message: String) : Exception(message)

    companion object {
        const val PHASE_READ = "读取图片"
        const val PHASE_PREPROCESS = "图像预处理"
        const val PHASE_OCR = "本地 OCR 识别"
        const val PHASE_STRUCTURE = "表格结构还原"
        const val PHASE_SAVE = "保存历史记录"
        val PHASES = listOf(PHASE_READ, PHASE_PREPROCESS, PHASE_OCR, PHASE_STRUCTURE)
    }
}
