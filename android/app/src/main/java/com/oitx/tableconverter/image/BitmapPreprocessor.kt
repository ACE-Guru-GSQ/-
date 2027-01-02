package com.oitx.tableconverter.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.oitx.tableconverter.core.image.ColorRoles
import com.oitx.tableconverter.core.model.TextItem
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.oitx.tableconverter.core.image.ImageAlgorithms
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.pipeline.PreprocessedPage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 图像预处理（Android Bitmap 实现；算法在 core/image/ImageAlgorithms）：
 * 限幅解码（≤2400）→ EXIF 方向校正（8 种，先旋转后镜像）→ 缩放（≤1600）
 * → 倾斜估计与去斜（±6°）→ 灰度 → Otsu 二值化 → 表格线检测。
 */
class BitmapPreprocessor {

    fun preprocess(bytes: ByteArray): PreprocessedPage {
        // 1. 限幅解码
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("图片解码失败")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > DECODE_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw IllegalStateException("图片解码失败")

        // 2. EXIF 方向校正
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            ).toString()
        } catch (e: Exception) {
            "1"
        }
        val action = ImageAlgorithms.orientationAction(orientation)
        if (action.rotate != 0 || action.flipH || action.flipV) {
            val m = Matrix()
            if (action.rotate != 0) m.postRotate(action.rotate.toFloat()) // 正角度 = 顺时针
            if (action.flipH || action.flipV) m.postScale(if (action.flipH) -1f else 1f, if (action.flipV) -1f else 1f)
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }

        // 3. 尺寸归一
        val s = ImageAlgorithms.limitScale(bmp.width, bmp.height, MAX_SIDE)
        if (s < 1.0) {
            val w = max(1, (bmp.width * s).roundToInt())
            val h = max(1, (bmp.height * s).roundToInt())
            val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }

        // 4. 倾斜估计 → 去斜
        var gray = toGray(bmp)
        var angle = ImageAlgorithms.estimateSkew(gray)
        if (angle != 0) {
            val m = Matrix().apply { postRotate(angle.toFloat()) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
            gray = toGray(bmp)
        } else {
            angle = 0
        }

        // 5. 二值化 → 表格线检测
        val threshold = ImageAlgorithms.otsuThreshold(gray)
        val bw = ImageAlgorithms.binarize(gray, threshold)
        val lines: GridLines = ImageAlgorithms.detectLines(bw, 0.45)
        return PreprocessedPage(bmp, gray.width, gray.height, lines, angle, threshold)
    }

    /** RGBA 像素 → 灰度（BT.601） */
    private fun toGray(bmp: Bitmap): com.oitx.tableconverter.core.image.GrayImage {
        val buf = ByteBuffer.allocate(bmp.width * bmp.height * 4)
        bmp.copyPixelsToBuffer(buf)
        return ImageAlgorithms.toGrayFromRgba(buf.array(), bmp.width, bmp.height)
    }

    /** 缩略图 PNG 字节 */
    fun thumbnail(page: PreprocessedPage, maxSide: Int): ByteArray? {
        val src = page.imageHandle as? Bitmap ?: return null
        val s = minOf(1.0, maxSide.toDouble() / max(src.width, src.height))
        val w = max(1, (src.width * s).roundToInt())
        val h = max(1, (src.height * s).roundToInt())
        val thumb = Bitmap.createScaledBitmap(src, w, h, true)
        try {
            java.io.ByteArrayOutputStream().use { out ->
                if (!thumb.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
                return out.toByteArray()
            }
        } finally {
            if (thumb !== src) thumb.recycle()
        }
    }

    /** 释放页面图像资源 */
    fun release(page: PreprocessedPage) {
        (page.imageHandle as? Bitmap)?.let { if (!it.isRecycled) it.recycle() }
    }

    companion object {
        const val DECODE_SIDE = 2400
        const val MAX_SIDE = 1600
    }
    /**
     * v2.0：为 OCR 文本条目采样颜色角色（红 / 蓝 / 绿），供券商模板按颜色判定买卖方向。
     * 只读取像素，不修改图像。
     */
    fun applyColorRoles(bmp: Bitmap, items: MutableList<TextItem>) {
        if (items.isEmpty()) return
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val rgba = ByteArray(argb.size * 4)
        for (i in argb.indices) {
            val p = argb[i]
            rgba[i * 4] = (p shr 16 and 0xFF).toByte()
            rgba[i * 4 + 1] = (p shr 8 and 0xFF).toByte()
            rgba[i * 4 + 2] = (p and 0xFF).toByte()
            rgba[i * 4 + 3] = (p ushr 24 and 0xFF).toByte()
        }
        ColorRoles.apply(rgba, bmp.width, bmp.height, items)
    }
}
