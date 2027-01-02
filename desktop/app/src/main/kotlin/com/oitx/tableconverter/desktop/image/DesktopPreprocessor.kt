package com.oitx.tableconverter.desktop.image

import com.oitx.tableconverter.core.image.GrayImage
import com.oitx.tableconverter.core.image.ImageAlgorithms
import com.oitx.tableconverter.core.model.GridLines
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 预处理后的页面：限幅 / 方向校正 / 去斜后的图像 + 像素字节数组 + 表格线。
 * [argb] / [rgba] 与 [image] 同一尺寸（像素坐标一一对应，供表格结构模型与颜色采样使用）。
 */
class DesktopPage(
    val image: BufferedImage,
    val argb: IntArray,
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
    val gridLines: GridLines,
    val deskewAngle: Int,
    val otsuThreshold: Int
)

/**
 * 图像预处理（Java2D 实现；算法在 core/image/ImageAlgorithms，与 Android BitmapPreprocessor 同一流程）：
 * 解码 → EXIF 方向校正（8 种，先旋转后镜像，与 Android Matrix 顺序一致）→ 缩放（≤1600）
 * → 倾斜估计与去斜（±6°）→ 灰度 → Otsu 二值化 → 表格线检测。
 */
object DesktopPreprocessor {
    const val MAX_SIDE: Int = 1600

    /** 解码为 TYPE_INT_RGB（统一像素格式；应用 EXIF 方向） */
    fun decode(bytes: ByteArray): BufferedImage {
        val img = try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            null
        } ?: throw IllegalStateException("图片解码失败（支持 PNG / JPEG / GIF / BMP）")
        return applyOrientation(toRgb(img), ExifOrientation.read(bytes))
    }

    fun preprocess(bytes: ByteArray): DesktopPage {
        var bmp = decode(bytes)

        // 1. 尺寸归一（最长边 ≤ MAX_SIDE）
        val s = ImageAlgorithms.limitScale(bmp.width, bmp.height, MAX_SIDE)
        if (s < 1.0) {
            bmp = scale(bmp, max(1, (bmp.width * s).roundToInt()), max(1, (bmp.height * s).roundToInt()))
        }

        // 2. 倾斜估计 → 去斜
        var gray = toGray(bmp)
        var angle = ImageAlgorithms.estimateSkew(gray)
        if (angle != 0) {
            bmp = transform(bmp, angle, false, false)
            gray = toGray(bmp)
        } else {
            angle = 0
        }

        // 3. 二值化 → 表格线检测
        val threshold = ImageAlgorithms.otsuThreshold(gray)
        val bw = ImageAlgorithms.binarize(gray, threshold)
        val lines = ImageAlgorithms.detectLines(bw, 0.45)

        val argb = IntArray(bmp.width * bmp.height)
        bmp.getRGB(0, 0, bmp.width, bmp.height, argb, 0, bmp.width)
        val rgba = ByteArray(argb.size * 4)
        for (i in argb.indices) {
            val p = argb[i]
            rgba[i * 4] = (p shr 16 and 0xFF).toByte()
            rgba[i * 4 + 1] = (p shr 8 and 0xFF).toByte()
            rgba[i * 4 + 2] = (p and 0xFF).toByte()
            rgba[i * 4 + 3] = 0xFF.toByte()
        }
        return DesktopPage(bmp, argb, rgba, bmp.width, bmp.height, lines, angle, threshold)
    }

    /** 按 EXIF orientation（1~8）校正；非 1 时返回新图 */
    fun applyOrientation(src: BufferedImage, orientation: Int): BufferedImage {
        val action = ImageAlgorithms.orientationAction(orientation.toString())
        if (action.rotate == 0 && !action.flipH && !action.flipV) return src
        return transform(src, action.rotate, action.flipH, action.flipV)
    }

    /**
     * 旋转（正角度 = 顺时针）后镜像（先旋转后镜像，与 Android Matrix.postRotate + postScale 顺序一致）；
     * 输出尺寸按旋转后的外接矩形重新计算，像素居中。
     */
    fun transform(src: BufferedImage, rotate: Int, flipH: Boolean, flipV: Boolean): BufferedImage {
        val rad = Math.toRadians(rotate.toDouble())
        val cos = abs(Math.cos(rad))
        val sin = abs(Math.sin(rad))
        val w = src.width.toDouble()
        val h = src.height.toDouble()
        val outW = max(1, (w * cos + h * sin).roundToInt())
        val outH = max(1, (w * sin + h * cos).roundToInt())
        val out = BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB)
        val g: Graphics2D = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            // 变换按调用逆序作用于像素点：平移到中心 → 旋转 → 镜像 → 平移回中心
            val at = AffineTransform()
            at.translate(outW / 2.0, outH / 2.0)
            at.scale(if (flipH) -1.0 else 1.0, if (flipV) -1.0 else 1.0)
            at.rotate(rad)
            at.translate(-w / 2.0, -h / 2.0)
            g.drawImage(src, at, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** 缩放（双线性） */
    fun scale(src: BufferedImage, w: Int, h: Int): BufferedImage {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(src, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** 缩略图（最长边 ≤ maxSide），供列表预览 */
    fun thumbnail(src: BufferedImage, maxSide: Int): BufferedImage {
        val s = minOf(1.0, maxSide.toDouble() / max(src.width, src.height))
        return scale(src, max(1, (src.width * s).roundToInt()), max(1, (src.height * s).roundToInt()))
    }

    private fun toRgb(src: BufferedImage): BufferedImage {
        if (src.type == BufferedImage.TYPE_INT_RGB) return src
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.drawImage(src, 0, 0, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** RGB 像素 → 灰度（BT.601，算法在 core） */
    private fun toGray(bmp: BufferedImage): GrayImage {
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getRGB(0, 0, bmp.width, bmp.height, argb, 0, bmp.width)
        val rgba = ByteArray(argb.size * 4)
        for (i in argb.indices) {
            val p = argb[i]
            rgba[i * 4] = (p shr 16 and 0xFF).toByte()
            rgba[i * 4 + 1] = (p shr 8 and 0xFF).toByte()
            rgba[i * 4 + 2] = (p and 0xFF).toByte()
            rgba[i * 4 + 3] = 0xFF.toByte()
        }
        return ImageAlgorithms.toGrayFromRgba(rgba, bmp.width, bmp.height)
    }
}
