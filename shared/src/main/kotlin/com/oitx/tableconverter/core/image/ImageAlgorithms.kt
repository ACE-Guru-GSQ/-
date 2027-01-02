package com.oitx.tableconverter.core.image

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.util.Geom
import com.oitx.tableconverter.core.model.TextItem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.abs
import kotlin.math.sin

/** 灰度/二值图：data 为逐像素字节（灰度 0~255；二值图 0=背景 1=墨迹），行优先 */
class GrayImage(val data: ByteArray, val width: Int, val height: Int)

/** EXIF 方向 → 需要施加的变换（rotate 为顺时针角度） */
data class OrientationAction(val rotate: Int, val flipH: Boolean, val flipV: Boolean)

/**
 * 图像算法（纯 Kotlin，零平台依赖）：
 *   EXIF 方向映射 / 灰度化 / Otsu 阈值 / 二值化 / 倾斜估计 / 表格线检测。
 * 与平台像素访问（Bitmap 读取）分离，算法可用合成图像确定性测试。
 * 与 HarmonyOS core/image/ImageAlgorithms.ets 行为一致。
 */
object ImageAlgorithms {
  /** 限幅缩放比例：最长边不超过 maxSide（已足够小或尺寸非法时返回 1） */
  fun limitScale(w: Int, h: Int, maxSide: Int): Double {
    val m = max(w, h)
    if (m <= maxSide || m <= 0) {
      return 1.0
    }
    return maxSide.toDouble() / m
  }

  /**
   * EXIF Orientation（名称或 1~8）→ 显示校正动作。
   * 1/Top-left 原样；2/Top-right 水平翻转；3/Bottom-right 旋转180；
   * 4/Bottom-left 垂直翻转；5/Left-top 旋转90+水平翻转；6/Right-top 旋转90；
   * 7/Right-bottom 旋转270+水平翻转；8/Left-bottom 旋转270。
   */
  fun orientationAction(orientation: String): OrientationAction {
    val o = orientation.trim().lowercase()
    val none = OrientationAction(rotate = 0, flipH = false, flipV = false)
    if (o.isEmpty()) {
      return none
    }
    val num = if (Regex("^[1-8]$").matches(o)) o.toInt() else 0
    var kind = num
    if (kind == 0) {
      kind = when {
        o.startsWith("top-left") -> 1
        o.startsWith("top-right") -> 2
        o.startsWith("bottom-right") -> 3
        o.startsWith("bottom-left") -> 4
        o.startsWith("left-top") -> 5
        o.startsWith("right-top") -> 6
        o.startsWith("right-bottom") -> 7
        o.startsWith("left-bottom") -> 8
        else -> 0
      }
    }
    return when (kind) {
      2 -> OrientationAction(rotate = 0, flipH = true, flipV = false)
      3 -> OrientationAction(rotate = 180, flipH = false, flipV = false)
      4 -> OrientationAction(rotate = 0, flipH = false, flipV = true)
      5 -> OrientationAction(rotate = 90, flipH = true, flipV = false)
      6 -> OrientationAction(rotate = 90, flipH = false, flipV = false)
      7 -> OrientationAction(rotate = 270, flipH = true, flipV = false)
      8 -> OrientationAction(rotate = 270, flipH = false, flipV = false)
      else -> none
    }
  }

  /** RGBA_8888 字节（r,g,b,a 交替，无符号 0~255）→ 灰度（ITU-R BT.601 权重，四舍五入） */
  fun toGrayFromRgba(rgba: ByteArray, w: Int, h: Int): GrayImage {
    val g = ByteArray(w * h)
    val n = minOf(w * h, rgba.size / 4)
    for (i in 0 until n) {
      val j = i * 4
      val v = ((rgba[j].toInt() and 0xFF) * 299 + (rgba[j + 1].toInt() and 0xFF) * 587 +
        (rgba[j + 2].toInt() and 0xFF) * 114 + 500) / 1000
      g[i] = v.toByte()
    }
    return GrayImage(g, w, h)
  }

  /** Otsu 全局阈值（类间方差最大化） */
  fun otsuThreshold(gray: GrayImage): Int {
    val hist = IntArray(256)
    val n = gray.data.size
    for (b in gray.data) {
      hist[b.toInt() and 0xFF]++
    }
    var sumAll = 0L
    for (t in 0 until 256) {
      sumAll += t.toLong() * hist[t]
    }
    var sumB = 0L
    var wB = 0L
    var best = 127
    var bestVar = -1.0
    for (t in 0 until 256) {
      wB += hist[t]
      if (wB == 0L) {
        continue
      }
      val wF = n - wB
      if (wF == 0L) {
        break
      }
      sumB += t.toLong() * hist[t]
      val mB = sumB / wB.toDouble()
      val mF = (sumAll - sumB) / wF.toDouble()
      val diff = mB - mF
      val v = wB.toDouble() * wF * diff * diff
      if (v > bestVar) {
        bestVar = v
        best = t
      }
    }
    return best
  }

  /**
   * 二值化：不高于阈值记为墨迹(1)，否则 0。
   * 与 otsuThreshold 的分类约定一致（阈值 t 表示 [0..t] 为暗类），避免恰好等于阈值的像素丢失。
   */
  fun binarize(gray: GrayImage, threshold: Int): GrayImage {
    val bw = ByteArray(gray.data.size)
    for (i in bw.indices) {
      bw[i] = if ((gray.data[i].toInt() and 0xFF) <= threshold) 1 else 0
    }
    return GrayImage(bw, gray.width, gray.height)
  }

  /**
   * 倾斜估计：对暗像素做旋转水平投影，投影方差最大（行最锐利）的角度即倾斜角。
   * 范围 [minDeg, maxDeg]，步长 1°；暗像素数量不足时返回 0。
   */
  fun estimateSkew(gray: GrayImage, minDeg: Int = -6, maxDeg: Int = 6): Int {
    val w = gray.width
    val h = gray.height
    if (w <= 0 || h <= 0 || gray.data.size < w * h) {
      return 0
    }
    val step = max(1, floor(max(w, h) / 400.0).toInt())
    var sum = 0L
    for (b in gray.data) {
      sum += (b.toInt() and 0xFF).toLong()
    }
    val mean = sum.toDouble() / gray.data.size
    val darkLimit = mean * 0.7
    val xs = mutableListOf<Int>()
    val ys = mutableListOf<Int>()
    var y = 0
    while (y < h) {
      var x = 0
      while (x < w) {
        if ((gray.data[y * w + x].toInt() and 0xFF) < darkLimit) {
          xs.add(x)
          ys.add(y)
        }
        x += step
      }
      y += step
    }
    val n = xs.size
    if (n < 100) {
      return 0
    }
    // 行索引区间（旋转后 y' 范围）→ 紧凑桶
    var bestAngle = 0
    var bestScore = -1.0
    val buckets = IntArray(h + w + 4)
    val yArr = IntArray(n)
    for (a in minDeg..maxDeg) {
      buckets.fill(0)
      val rad = a * PI / 180
      val sn = sin(rad)
      val cs = cos(rad)
      var minY = Int.MAX_VALUE
      for (i in 0 until n) {
        // JS Math.round：四舍五入（.5 向 +∞ 取整）
        val yy = Math.round(xs[i] * sn + ys[i] * cs).toInt()
        yArr[i] = yy
        if (yy < minY) {
          minY = yy
        }
      }
      var used = 0
      for (i in 0 until n) {
        val idx = yArr[i] - minY
        if (buckets[idx] == 0) {
          used++
        }
        buckets[idx]++
      }
      var s = 0L
      var s2 = 0L
      for (v in buckets) {
        if (v > 0) {
          s += v.toLong()
          s2 += v.toLong() * v
        }
      }
      val count = (if (used != 0) used else 1).toDouble()
      val variance = s2 / count - (s / count) * (s / count)
      if (variance > bestScore) {
        bestScore = variance
        bestAngle = a
      }
    }
    return bestAngle
  }

  /**
   * 表格线检测：在二值图上寻找长直墨迹行程。
   * 水平线：某行存在 ≥ minRunRatio × 墨迹内容宽度的连续墨迹（允许 ≤2px 断点）；
   * 垂直线：某列存在 ≥ minRunRatio × 墨迹内容高度的连续墨迹。
   * 以内容包围盒（而非整图）为基准，表格只占画面一部分时也能检出。
   * 相近位置（线有粗细）聚合为单条线。
   */
  fun detectLines(bw: GrayImage, minRunRatio: Double = 0.45): GridLines {
    val data = bw.data
    val w = bw.width
    val h = bw.height
    val empty = GridLines(mutableListOf(), mutableListOf())
    if (w <= 0 || h <= 0) {
      return empty
    }
    var minX = w
    var maxX = -1
    var minY = h
    var maxY = -1
    for (i in data.indices) {
      if (data[i] == INK) {
        val x = i % w
        val y = (i - x) / w
        if (x < minX) {
          minX = x
        }
        if (x > maxX) {
          maxX = x
        }
        if (y < minY) {
          minY = y
        }
        if (y > maxY) {
          maxY = y
        }
      }
    }
    if (maxX < 0) {
      return empty
    }
    val contentW = max(1, maxX - minX + 1)
    val contentH = max(1, maxY - minY + 1)
    val minRunW = max(40, floor(contentW * minRunRatio).toInt())
    val minRunH = max(40, floor(contentH * minRunRatio).toInt())
    val hCand = mutableListOf<Int>()
    for (y in 0 until h) {
      if (longestRun(data, y * w, 1, w) >= minRunW) {
        hCand.add(y)
      }
    }
    val vCand = mutableListOf<Int>()
    for (x in 0 until w) {
      if (longestRun(data, x, w, h) >= minRunH) {
        vCand.add(x)
      }
    }
    return GridLines(
      xs = clusterPositions(vCand, 3).toMutableList(),
      ys = clusterPositions(hCand, 3).toMutableList()
    )
  }

  /** 二值图中的墨迹值 */
  private const val INK: Byte = 1

  /** 从 start 起、步长 stride、长度 len 的扫描线上最长连续墨迹（允许 ≤2px 断点） */
  private fun longestRun(data: ByteArray, start: Int, stride: Int, len: Int): Int {
    var run = 0
    var gap = 0
    var best = 0
    var idx = start
    for (i in 0 until len) {
      if (idx < data.size && data[idx] == INK) {
        run += 1 + minOf(gap, 2)
        gap = 0
        if (run > best) {
          best = run
        }
      } else {
        gap++
        if (gap > 2) {
          run = 0
          gap = 0
        }
      }
      idx += stride
    }
    return best
  }

  /** 相近位置聚类取中心（四舍五入均值）；tolerance 为相邻位置的最大间距 */
  fun clusterPositions(positions: List<Int>, tolerance: Int): List<Int> {
    val arr = positions.sorted()
    val out = mutableListOf<Int>()
    var group = mutableListOf<Int>()
    for (v in arr) {
      if (group.isNotEmpty() && v - group[group.size - 1] > tolerance) {
        out.add(meanOf(group))
        group = mutableListOf()
      }
      group.add(v)
    }
    if (group.isNotEmpty()) {
      out.add(meanOf(group))
    }
    return out
  }

  private fun meanOf(values: List<Int>): Int {
    var s = 0L
    for (v in values) {
      s += v.toLong()
    }
    return Math.round(s / values.size.toDouble()).toInt()
  }
  // ------------------------------------------------------------------
  // v2.0 无框启发式增强（借鉴 img2table 的隐式行/列与旋转检测思路）
  // ------------------------------------------------------------------

  /**
   * 隐式网格：无框列表 / 卡片中不存在真实边框线，但记录之间、文本行之间存在贯穿内容的留白带。
   * 在二值图的内容包围盒内做投影：水平留白带 → 隐式行分隔线；垂直留白带 → 隐式列分隔线。
   * 返回 GridLines 且 implicit=true；调用方只能把它当作「候选切分」，不得当作边框。
   */
  fun inferImplicitGrid(bw: GrayImage, minGap: Int = 3): GridLines {
    val data = bw.data
    val w = bw.width
    val h = bw.height
    var minX = w
    var maxX = -1
    var minY = h
    var maxY = -1
    for (i in data.indices) {
      if (data[i].toInt() == 1) {
        val x = i % w
        val y = (i - x) / w
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
      }
    }
    val out = GridLines(mutableListOf(), mutableListOf(), true)
    if (maxX < 0 || maxY < 0) {
      return out
    }
    val rowInk = IntArray(h)
    val colInk = IntArray(w)
    for (y in minY..maxY) {
      val base = y * w
      for (x in minX..maxX) {
        if (data[base + x].toInt() == 1) {
          rowInk[y]++
          colInk[x]++
        }
      }
    }
    out.ys = blankRuns(rowInk, minY, maxY, minGap).toMutableList()
    out.xs = blankRuns(colInk, minX, maxX, minGap).toMutableList()
    return out
  }

  /** 投影数组在 [from,to] 内连续为 0 且长度 ≥ minGap 的区段 → 区段中心（去掉首尾贴边的留白；JS Math.round 口径：0.5 向上） */
  private fun blankRuns(proj: IntArray, from: Int, to: Int, minGap: Int): List<Int> {
    val out = mutableListOf<Int>()
    var start = -1
    for (i in from..to) {
      if (proj[i] == 0) {
        if (start < 0) {
          start = i
        }
      } else {
        if (start >= 0 && i - start >= minGap && start > from) {
          val v = (start + i - 1) / 2.0
          out.add(Math.round(v).toInt())
        }
        start = -1
      }
    }
    return out
  }

  /**
   * 文本框倾斜估计（旋转检测对照项）：同一文本行内相距足够远的两个文本框中心连线的斜率，
   * 取全部斜率的中位数 → 角度（度）。样本不足返回 0。
   */
  fun estimateTextSkew(items: List<TextItem>): Double {
    val slopes = mutableListOf<Double>()
    for (i in items.indices) {
      for (j in i + 1 until items.size) {
        val a = items[i].box
        val b = items[j].box
        val ov = min(a.y1, b.y1) - max(a.y0, b.y0)
        val minH = min(max(1.0, a.y1 - a.y0), max(1.0, b.y1 - b.y0))
        val dx = Geom.centerX(b) - Geom.centerX(a)
        if (ov / minH >= 0.5 && abs(dx) >= 4 * minH) {
          slopes.add((Geom.centerY(b) - Geom.centerY(a)) / dx)
        }
      }
    }
    if (slopes.size < 2) {
      return 0.0
    }
    val m = Geom.median(slopes)
    if (m.isNaN() || m.isInfinite()) {
      return 0.0
    }
    return Math.atan(m) * 180.0 / Math.PI
  }
}
