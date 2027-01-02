package com.oitx.tableconverter.desktop.pipeline

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.oitx.tableconverter.core.image.ColorRoles
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.ocr.OcrResultNormalizer
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.rapidtable.RapidTableEngine
import com.oitx.tableconverter.core.table.ModelRouter
import com.oitx.tableconverter.core.template.TemplateOptions
import com.oitx.tableconverter.core.template.TemplateRegistry
import com.oitx.tableconverter.desktop.image.DesktopPage
import com.oitx.tableconverter.desktop.image.DesktopPreprocessor
import com.oitx.tableconverter.desktop.ocr.OcrDesktopEngine
import com.oitx.tableconverter.desktop.settings.DesktopSettings
import java.security.MessageDigest
import java.util.Date

/** 单页处理结果：编辑网格 + 页面警告 + 识别模式 + 预处理页面（供缩略图使用） */
class PageResult(
    val grid: TableGrid,
    val warnings: List<String>,
    val mode: String,
    val page: DesktopPage
)

/**
 * 桌面识别流水线（与 Android / HarmonyOS 的 PipelineController 同一决策顺序，决策只在 shared 的 RecognitionLogic 一处实现）：
 * 预处理 → RapidOCR4j → 归一化 → 忽略区域过滤 → 文本颜色采样 → 券商模板 → 结构模型（置信度门限）→ 几何算法。
 * 通过构造注入 OCR 引擎、设置与结构模型加载器，便于单测使用替身。
 */
class DesktopPipeline(
    private val ocr: () -> OcrDesktopEngine,
    private val settings: () -> DesktopSettings,
    private val modelLoader: () -> RapidTableEngine?
) {
    fun process(bytes: ByteArray): PageResult {
        val page = DesktopPreprocessor.preprocess(bytes)
        val raw = try {
            ocr().recognize(page.image)
        } catch (e: Exception) {
            throw IllegalStateException("本地文字识别失败：" + (e.message ?: e.javaClass.simpleName))
        }
        val ocrPage = OcrResultNormalizer.normalize(raw, page.width, page.height)
        applyIgnoreRegions(ocrPage, page.height, settings())
        if (!ocrPage.degraded) {
            try {
                ColorRoles.apply(page.rgba, page.width, page.height, ocrPage.items)
            } catch (e: Exception) {
                // 颜色采样失败 → 方向仅按文字 / 符号判定
            }
        }
        val options = RecognitionLogic.RecognizeOptions()
        options.templateOptions = templateOptions(settings())
        val engine = try {
            modelLoader()
        } catch (e: Exception) {
            null
        }
        if (engine != null) {
            options.model = { o: OcrPageResult ->
                val r = try {
                    engine.recognize(page.argb, page.width, page.height, o.items)
                } catch (e: Exception) {
                    null
                }
                if (r != null && RapidTableEngine.accept(r.grid, r.score)) r.grid else null
            }
        }
        val rec = RecognitionLogic.buildPageGrid(ocrPage, page.gridLines, page.width, page.height, options)
        return PageResult(rec.grid, rec.warnings, rec.mode, page)
    }

    companion object {
        /** 忽略区域（借鉴 Umi-OCR 的简化版）：按页面高度百分比裁掉顶部 / 底部区域内的文本段（水印、页眉页脚、状态栏） */
        fun applyIgnoreRegions(ocrPage: OcrPageResult, pageHeight: Int, settings: DesktopSettings): Int {
            val top = settings.ignoreTopPct.coerceIn(0, 60)
            val bottom = settings.ignoreBottomPct.coerceIn(0, 60)
            if (top <= 0 && bottom <= 0 || ocrPage.items.isEmpty()) return 0
            val yTop = pageHeight * top / 100.0
            val yBottom = pageHeight * (100 - bottom) / 100.0
            val before = ocrPage.items.size
            ocrPage.items.removeAll { it.box.y0 + (it.box.y1 - it.box.y0) / 2 < yTop || it.box.y0 + (it.box.y1 - it.box.y0) / 2 > yBottom }
            val removed = before - ocrPage.items.size
            if (removed > 0) {
                ocrPage.warnings.add("已忽略顶部 $top% / 底部 $bottom% 区域内的 $removed 段文本")
            }
            return removed
        }

        fun templateOptions(settings: DesktopSettings): TemplateOptions {
            val opt = TemplateRegistry.defaultOptions(Date(), RecognitionLogic.defaultTemplate())
            opt.codeLength = settings.codeLength
            opt.directionColumn = settings.directionColumn
            opt.chosen = settings.chosen.map { com.oitx.tableconverter.core.template.TemplateChoice(it.field, it.header) }.toMutableList()
            return opt
        }

        fun sha256(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * 表格结构模型加载（SLANet，onnxruntime）：模型作为应用资源随包分发，加载前校验 SHA256（与模型登记表一致），
 * 校验失败或加载异常时返回 null，识别回退几何算法（不影响主流程）。
 */
object TableModelLoader {
    private const val RESOURCE = "/ch_ppstructure_mobile_v2_SLANet.onnx"

    fun load(): RapidTableEngine? {
        val bytes = TableModelLoader::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes() } ?: return null
        if (!DesktopPipeline.sha256(bytes).equals(ModelRouter.SLANET.sha256, ignoreCase = true)) return null
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        val session = env.createSession(bytes, options)
        return RapidTableEngine(session, RapidTableEngine.readVocab(session))
    }
}
