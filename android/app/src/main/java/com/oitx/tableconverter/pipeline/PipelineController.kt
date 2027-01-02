package com.oitx.tableconverter.pipeline

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.ocr.OcrResultNormalizer
import com.oitx.tableconverter.core.ocr.RecognitionLogic.PageRecognition
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.rapidtable.RapidTableResult
import com.oitx.tableconverter.core.rapidtable.RapidTableEngine
import com.oitx.tableconverter.core.template.TemplateOptions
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
 * beginTask → 逐图（存档原图 → 预处理 → OCR → 表格结构还原 → 缩略图）→ completeTask；
 * 表格结构优先走 RapidTable 端侧模型（注入 tableEngine 时），未命中/异常/置信度不足时
 * 回退到原有几何算法（RecognitionLogic 统一决策）；
 * 取消或整体失败 → discardTask 整体清理；单图失败不阻断批次（占位空表 + failed 标记）。
 * 通过构造注入 OCR 引擎、预处理器、缩略图器与表格结构引擎，测试使用替身覆盖成功/空/低置信/无坐标/延迟/异常。
 */
class PipelineController(
    private val store: HistoryStore,
    private val engine: OcrEngine,
    private val preprocessor: (ByteArray) -> PreprocessedPage,
    private val thumbnailer: (PreprocessedPage, Int) -> ByteArray?,
    /** 页面处理完毕（成功或失败）后释放图像资源（Android：Bitmap.recycle） */
    private val pageReleaser: (PreprocessedPage) -> Unit = {},
    /** 可选：RapidTable 表格结构模型引擎（null = 仅几何算法） */
    private val tableEngine: ((PreprocessedPage, OcrPageResult) -> RapidTableResult?)? = null,
    /** 可选：券商成交模板解析选项（编码口径 / 方向列 / 列冲突选定），null = 默认选项 */
    private val templateOptions: (() -> TemplateOptions?)? = null,
    /** 可选：文本颜色角色采样（图像句柄 + OCR 条目 → 原地写入 colorRole），null = 不采样 */
    private val colorSampler: ((Any, MutableList<TextItem>) -> Unit)? = null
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

    /**
     * OCR → 归一化 → 统一决策（首次识别与"重新识别"共用）：
     * 券商成交模板 → 端侧结构模型（置信度与文本单元格占比过门限才采用）→ 几何算法。
     * 决策顺序只在 RecognitionLogic 一处实现，模型以回调注入。
     */
    fun recognize(pre: PreprocessedPage): PageRecognition {
        val raw = try {
            engine.recognize(pre.imageHandle, pre.width, pre.height)
        } catch (e: Exception) {
            throw OcrFailedException("系统文字识别失败：" + (e.message ?: e.javaClass.simpleName))
        }
        val ocr: OcrPageResult = OcrResultNormalizer.normalize(raw, pre.width, pre.height)
        // 文本颜色角色采样（供券商模板按颜色判定买卖方向；失败不阻断）
        if (!ocr.degraded && colorSampler != null) {
            try {
                colorSampler.invoke(pre.imageHandle, ocr.items)
            } catch (e: Exception) {
                // 颜色采样失败 → 方向仅按文字 / 符号判定
            }
        }
        val options = RecognitionLogic.RecognizeOptions()
        templateOptions?.invoke()?.let { options.templateOptions = it }
        val te = tableEngine
        if (te != null) {
            options.model = { ocrResult: OcrPageResult ->
                val modelResult = try {
                    te(pre, ocrResult)
                } catch (e: Exception) {
                    null
                }
                if (modelResult != null && RapidTableEngine.accept(modelResult.grid, modelResult.score)) modelResult.grid else null
            }
        }
        return RecognitionLogic.buildPageGrid(ocr, pre.gridLines, pre.width, pre.height, options)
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
        /** 结构由 RapidTable 模型还原时的 mode 标记 */
        const val MODEL_MODE = "model"
        val PHASES = listOf(PHASE_READ, PHASE_PREPROCESS, PHASE_OCR, PHASE_STRUCTURE)
    }
}
