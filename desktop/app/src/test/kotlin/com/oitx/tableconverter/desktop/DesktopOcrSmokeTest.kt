package com.oitx.tableconverter.desktop

import com.oitx.tableconverter.core.ocr.OcrResultNormalizer
import com.oitx.tableconverter.desktop.ocr.RapidOcrDesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.image.BufferedImage

/**
 * 桌面 OCR 冒烟测试（真实推理）：用 Java2D 渲染一段中文 + 数字文本，经 RapidOCR4j 识别后必须得到带坐标的文本段。
 * 验证 onnxruntime / OpenCV 原生库在当前平台可加载、模型可推理、结果可被 shared 归一化。
 * 运行环境缺少中文字体时跳过（不伪造结果）。
 */
class DesktopOcrSmokeTest {
    @Test
    fun rapidOcrRecognizesRenderedText() {
        assumeTrue("无可用中文字体，跳过 OCR 冒烟测试", hasCjkFont())
        val img = BufferedImage(640, 160, BufferedImage.TYPE_INT_RGB)
        val g: Graphics2D = img.createGraphics()
        try {
            g.setColor(Color.WHITE)
            g.fillRect(0, 0, img.width, img.height)
            g.setColor(Color.BLACK)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.font = cjkFont().deriveFont(Font.PLAIN, 36f)
            g.drawString("证券名称 600519", 20, 60)
            g.drawString("成交价格 163.2", 20, 120)
        } finally {
            g.dispose()
        }
        val engine = RapidOcrDesktopEngine()
        val raw = engine.recognize(img)
        val page = OcrResultNormalizer.normalize(raw, img.width, img.height)
        assertTrue("OCR 未识别到任何文本", page.items.isNotEmpty())
        assertTrue("OCR 结果缺少坐标", !page.degraded)
        val joined = page.items.joinToString("") { it.text }
        assertTrue("OCR 文本与渲染内容不符：$joined", joined.contains("600519") || joined.contains("163"))
    }

    private fun hasCjkFont(): Boolean = cjkFontRaw() != null

    private fun cjkFont(): Font = cjkFontRaw() ?: Font(Font.SANS_SERIF, Font.PLAIN, 36)

    private fun cjkFontRaw(): Font? {
        val labels: Array<String> = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()
        val preferred = listOf("Microsoft YaHei", "微软雅黑", "SimSun", "宋体", "SimHei", "黑体", "Noto Sans CJK SC", "Noto Sans CJK JP",
            "Noto Sans CJK TC", "WenQuanYi Micro Hei", "PingFang SC", "Source Han Sans SC", "Droid Sans Fallback", "Microsoft JhengHei", "Yu Gothic", "Meiryo", "Malgun Gothic")
        for (p in preferred) {
            val f = labels.firstOrNull { it.equals(p, ignoreCase = true) }
            if (f != null) return Font(f, Font.PLAIN, 36)
        }
        val hints = listOf("YaHei", "SimSun", "SimHei", "Noto Sans CJK", "WenQuanYi", "Source Han", "Droid Sans Fallback", "PingFang", "Heiti", "Songti", "JhengHei", "Gothic", "Meiryo", "Malgun")
        val f2 = labels.firstOrNull { fam -> hints.any { h -> fam.contains(h, ignoreCase = true) } }
        return if (f2 != null) Font(f2, Font.PLAIN, 36) else null
    }

}
