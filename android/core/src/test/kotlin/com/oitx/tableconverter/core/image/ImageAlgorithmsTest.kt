package com.oitx.tableconverter.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

/**
 * 图像算法测试（镜像 tests/unit/ImageAlgorithms.test.ts，10 个用例；确定性合成图像，验证真实算法输出而非预填结果）。
 */
class ImageAlgorithmsTest {
  private fun blank(w: Int, h: Int, value: Int = 255): GrayImage {
    return GrayImage(ByteArray(w * h) { value.toByte() }, w, h)
  }

  @Test
  fun orientationActionCoversAllEightCases() {
    val rot = { o: String -> ImageAlgorithms.orientationAction(o) }
    assertEquals(OrientationAction(0, false, false), rot("Top-left"))
    assertEquals(OrientationAction(0, true, false), rot("Top-right"))
    assertEquals(OrientationAction(180, false, false), rot("Bottom-right"))
    assertEquals(OrientationAction(0, false, true), rot("Bottom-left"))
    assertEquals(OrientationAction(90, false, false), rot("Right-top"))
    assertEquals("此前被错误映射为 90", OrientationAction(270, false, false), rot("Left-bottom"))
    assertEquals(OrientationAction(90, true, false), rot("Left-top"))
    assertEquals(OrientationAction(270, true, false), rot("Right-bottom"))
    // 数字形态与空值
    assertEquals(90, rot("6").rotate)
    assertEquals(270, rot("8").rotate)
    assertEquals(OrientationAction(0, false, false), rot(""))
  }

  @Test
  fun limitScaleNeverUpscales() {
    assertEquals(1.0, ImageAlgorithms.limitScale(100, 200, 1600), 0.0)
    assertEquals(0.4, ImageAlgorithms.limitScale(4000, 3000, 1600), 0.0)
    assertEquals(1.0, ImageAlgorithms.limitScale(0, 0, 1600), 0.0)
  }

  @Test
  fun grayConversionUsesBt601AndIgnoresExtraBytes() {
    val rgba = byteArrayOf(255.toByte(), 0, 0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte())
    val g = ImageAlgorithms.toGrayFromRgba(rgba, 2, 2)
    assertEquals(listOf<Byte>(76, 150.toByte(), 29, 255.toByte()), g.data.toList())
    // 多余字节被忽略：5 个像素的数据只取前 4 个
    val padded = rgba + ByteArray(4) { 7 }
    assertEquals(listOf<Byte>(76, 150.toByte(), 29, 255.toByte()), ImageAlgorithms.toGrayFromRgba(padded, 2, 2).data.toList())
  }

  @Test
  fun otsuThresholdLandsBetweenPeaks() {
    val img = blank(200, 100)
    for (y in 20 until 80) {
      for (x in 20 until 180) {
        img.data[y * 200 + x] = 30 // 暗色块
      }
    }
    val t = ImageAlgorithms.otsuThreshold(img)
    assertTrue("阈值应落在两峰之间（含暗峰上沿），实际 $t", t >= 30 && t < 255)
    val bw = ImageAlgorithms.binarize(img, t)
    // 逐像素与真值掩膜比对：Otsu 阈值 + binarize 必须完整复现暗色块
    var mismatch = 0
    for (i in img.data.indices) {
      val truth = if (img.data[i] == 30.toByte()) 1 else 0
      if (bw.data[i].toInt() != truth) {
        mismatch++
      }
    }
    assertEquals("二值化结果应与真值完全一致", 0, mismatch)
  }

  @Test
  fun otsuHandlesBlankImages() {
    val white = ImageAlgorithms.otsuThreshold(blank(10, 10))
    val black = ImageAlgorithms.otsuThreshold(blank(10, 10, 0))
    assertTrue(white in 0..255)
    assertTrue(black in 0..255)
    assertEquals(100, ImageAlgorithms.binarize(blank(10, 10), white).data.size)
  }

  @Test
  fun detectLinesLocatesSyntheticGrid() {
    val w = 600
    val h = 400
    val img = blank(w, h)
    val hs = listOf(50, 150, 250, 350)
    val vs = listOf(60, 220, 380, 540)
    for (y in hs) {
      for (x in vs[0]..vs[vs.size - 1]) {
        img.data[y * w + x] = 0
      }
    }
    for (x in vs) {
      for (y in hs[0]..hs[hs.size - 1]) {
        img.data[y * w + x] = 0
      }
    }
    val bw = ImageAlgorithms.binarize(img, 128)
    val lines = ImageAlgorithms.detectLines(bw, 0.4)
    assertEquals(hs, lines.ys)
    assertEquals(vs, lines.xs)
  }

  @Test
  fun detectLinesFindsNothingOnLineFreeImage() {
    val img = blank(300, 200)
    // 零散文字点
    for (i in 0 until 500) {
      img.data[(i * 37) % img.data.size] = 0
    }
    val lines = ImageAlgorithms.detectLines(ImageAlgorithms.binarize(img, 128))
    assertEquals(mutableListOf<Int>(), lines.xs)
    assertEquals(mutableListOf<Int>(), lines.ys)
  }

  @Test
  fun estimateSkewRecoversTiltOfTextRows() {
    val w = 800
    val h = 600
    val img = blank(w, h)
    val tilt = 3 // 向右下倾斜 3°
    val tan = tan(tilt * PI / 180)
    for (base in listOf(100, 200, 300, 400, 500)) {
      for (x in 40 until 760) {
        val y = Math.round(base + x * tan).toInt() // JS Math.round
        if (y in 0 until h) {
          img.data[y * w + x] = 0 // 水平线（模拟文本行/表格线）
        }
      }
    }
    val angle = ImageAlgorithms.estimateSkew(img)
    assertTrue("估计角度应约为 -3（用于顺时针旋转 -3° 纠正），实际 $angle", abs(angle + tilt) <= 1)
  }

  @Test
  fun estimateSkewReturnsZeroForTinyOrBlankImages() {
    assertEquals(0, ImageAlgorithms.estimateSkew(blank(10, 10)))
    assertEquals(0, ImageAlgorithms.estimateSkew(GrayImage(ByteArray(0), 0, 0)))
  }

  @Test
  fun clusterPositionsMergesThickLines() {
    assertEquals(listOf(11, 101), ImageAlgorithms.clusterPositions(listOf(10, 11, 12, 100, 102), 3))
    assertEquals(listOf<Int>(), ImageAlgorithms.clusterPositions(listOf(), 3))
  }
}
