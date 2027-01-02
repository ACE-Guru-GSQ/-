package com.oitx.tableconverter.desktop

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.ocr.OcrResultNormalizer
import com.oitx.tableconverter.desktop.export.Exporter
import com.oitx.tableconverter.desktop.export.ExportFormat
import com.oitx.tableconverter.desktop.image.DesktopPreprocessor
import com.oitx.tableconverter.desktop.image.ExifOrientation
import com.oitx.tableconverter.desktop.ocr.RapidOcrDesktopEngine
import com.oitx.tableconverter.desktop.pipeline.DesktopPipeline
import com.oitx.tableconverter.desktop.settings.DesktopSettings
import io.github.hzkitty.entity.OcrResult
import io.github.hzkitty.entity.RecResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import org.opencv.core.Point

/** 桌面层纯逻辑测试（不依赖 OCR 原生库）：EXIF 方向、图像变换、OCR 结果映射、忽略区域、设置、导出 */
class DesktopCoreTest {
    @get:Rule
    val tmp: TemporaryFolder = TemporaryFolder()

    /** 合成带 Exif Orientation 的 JPEG 头（仅 APP0 / APP1 / SOS 段；TIFF 按指定字节序书写） */
    private fun jpegWithOrientation(bigEndian: Boolean, orientation: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        fun u16(v: Int) {
            if (bigEndian) { out.writeShort(v) } else { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        }
        fun u32(v: Int) {
            if (bigEndian) { out.writeInt(v) } else { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        }
        out.writeShort(0xFFD8)                                   // SOI
        out.writeShort(0xFFE0)                                   // APP0（大端长度，与字节序无关）
        out.writeShort(16)
        out.writeBytes("JFIF")
        out.write(ByteArray(10))
        val exifLen = 8 + 2 + 12 + 4
        out.writeShort(0xFFE1)                                   // APP1
        out.writeShort(exifLen + 8)
        out.writeBytes("Exif")
        out.writeShort(0)
        out.writeBytes(if (bigEndian) "MM" else "II")
        u16(42)
        u32(8)                                                   // IFD0 偏移
        u16(1)                                                   // 1 个条目
        u16(0x0112)                                              // Orientation 标签
        u16(3)                                                   // SHORT
        u32(1)
        u16(orientation)
        u16(0)                                                   // 值填充
        u32(0)                                                   // 下一 IFD 偏移
        out.writeShort(0xFFDA)                                   // SOS（内容无关紧要）
        out.writeShort(12)
        out.write(ByteArray(10))
        out.flush()
        return bytes.toByteArray()
    }

    @Test
    fun exifOrientationLittleAndBigEndian() {
        assertEquals(6, ExifOrientation.read(jpegWithOrientation(bigEndian = false, orientation = 6)))
        assertEquals(8, ExifOrientation.read(jpegWithOrientation(bigEndian = true, orientation = 8)))
        assertEquals(1, ExifOrientation.read(jpegWithOrientation(bigEndian = false, orientation = 1)))
        assertEquals(1, ExifOrientation.read(ByteArray(64)))          // 非 JPEG
        assertEquals(1, ExifOrientation.read(ByteArray(0)))
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) + ByteArray(32)
        assertEquals(1, ExifOrientation.read(png))
    }

    @Test
    fun transformRotatesThenFlips() {
        // 2×1：左红右蓝 → 顺时针 90° 后应为 1×2：上红下蓝
        val img = BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, 0xFF0000)
        img.setRGB(1, 0, 0x0000FF)
        val rotated = DesktopPreprocessor.transform(img, 90, false, false)
        assertEquals(1, rotated.width)
        assertEquals(2, rotated.height)
        assertEquals(0xFF0000, rotated.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0x0000FF, rotated.getRGB(0, 1) and 0xFFFFFF)
        // 水平镜像：左红右蓝 → 左蓝右红
        val flipped = DesktopPreprocessor.transform(img, 0, true, false)
        assertEquals(0x0000FF, flipped.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0xFF0000, flipped.getRGB(1, 0) and 0xFFFFFF)
        // EXIF 3 = 旋转 180°
        val upside = DesktopPreprocessor.applyOrientation(img, 3)
        assertEquals(0x0000FF, upside.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0xFF0000, upside.getRGB(1, 0) and 0xFFFFFF)
        // EXIF 1 不产生新图
        assertTrue(DesktopPreprocessor.applyOrientation(img, 1) === img)
    }

    @Test
    fun rapidOcrResultMapsToNormalizableTree() {
        val points = arrayOf(Point(10.0, 20.0), Point(110.0, 20.0), Point(110.0, 40.0), Point(10.0, 40.0))
        val recs = listOf(
            RecResult(points, "证券名称", 0.98f, null),
            RecResult(points, "", 0.5f, null),
            RecResult(arrayOf(Point(150.0, 20.0), Point(250.0, 20.0), Point(250.0, 40.0), Point(150.0, 40.0)), "600519", 0.95f, null)
        )
        val result = OcrResult("证券名称 600519", recs, 12.0, 3.0, 1.0, 8.0)
        val raw = RapidOcrDesktopEngine.toRawPage(result)
        assertEquals("证券名称 600519", raw.value)
        assertEquals(2, raw.lines?.size)
        val page: OcrPageResult = OcrResultNormalizer.normalize(raw, 300, 100)
        assertFalse(page.degraded)
        assertEquals(2, page.items.size)
        val first = page.items.first { it.text == "证券名称" }
        assertEquals(Box(10.0, 20.0, 110.0, 40.0), first.box)
        assertEquals(0.98, first.conf, 1e-6)
    }

    @Test
    fun ignoreRegionsDropTopAndBottomBands() {
        val items = mutableListOf(
            TextItem("状态栏 9:41", Box(0.0, 0.0, 50.0, 20.0), 1.0),
            TextItem("贵州茅台", Box(0.0, 100.0, 60.0, 120.0), 1.0),
            TextItem("水印", Box(0.0, 380.0, 60.0, 395.0), 1.0)
        )
        val page = OcrPageResult(items = items, pageWidth = 400, pageHeight = 400)
        val removed = DesktopPipeline.applyIgnoreRegions(page, 400, DesktopSettings(ignoreTopPct = 10, ignoreBottomPct = 5))
        assertEquals(2, removed)
        assertEquals(1, page.items.size)
        assertEquals("贵州茅台", page.items[0].text)
        assertEquals(1, page.warnings.size)
        assertEquals(0, DesktopPipeline.applyIgnoreRegions(page, 400, DesktopSettings()))
    }

    @Test
    fun templateOptionsFollowSettings() {
        val s = DesktopSettings(codeLength = 5, directionColumn = true)
        s.chosen.add(com.oitx.tableconverter.core.template.TemplateChoice("datetime", "成交日期"))
        val opt = DesktopPipeline.templateOptions(s)
        assertEquals(5, opt.codeLength)
        assertTrue(opt.directionColumn)
        assertEquals(1, opt.chosen.size)
        assertEquals("成交日期", opt.chosen[0].header)
        assertTrue(opt.referenceYear > 0)
    }

    @Test
    fun settingsJsonRoundTripAndRepair() {
        val s = DesktopSettings(codeLength = 4, directionColumn = true, ignoreTopPct = 8, ignoreBottomPct = 70, includeDuplicateRows = true)
        s.chosen.add(com.oitx.tableconverter.core.template.TemplateChoice("price", "成交价格"))
        val back = DesktopSettings.fromJson(s.toJson())
        assertEquals(4, back.codeLength)
        assertTrue(back.directionColumn)
        assertEquals(8, back.ignoreTopPct)
        assertEquals(60, back.ignoreBottomPct)                       // 越界收敛
        assertTrue(back.includeDuplicateRows)
        assertEquals("成交价格", back.chosen[0].header)
        assertEquals(6, DesktopSettings.fromJson("not json").codeLength)
        assertEquals(6, DesktopSettings.fromJson("{\"codeLength\":9}").codeLength) // 非法口径回默认
        val file = tmp.newFile("settings.json")
        DesktopSettings.save(file, s)
        assertEquals(4, DesktopSettings.load(file).codeLength)
        assertEquals(6, DesktopSettings.load(tmp.newFile("missing.json")).codeLength)
        // 默认实例之间不共享可变列表
        DesktopSettings.fromJson("{\"chosen\":[{\"field\":\"price\",\"header\":\"成交价格\"}]}").chosen.clear()
        assertEquals(0, DesktopSettings().chosen.size)
    }

    @Test
    fun exporterWritesXlsxAndCsvWithUniqueNames() {
        val grid = TableGrid(rowCount = 2, colCount = 2, hasHeader = true)
        grid.cells.add(com.oitx.tableconverter.core.model.TableCell(0, 0, 1, 1, "证券名称", 1.0, false))
        grid.cells.add(com.oitx.tableconverter.core.model.TableCell(0, 1, 1, 1, "成交额", 1.0, false))
        grid.cells.add(com.oitx.tableconverter.core.model.TableCell(1, 0, 1, 1, "贵州茅台", 1.0, false))
        grid.cells.add(com.oitx.tableconverter.core.model.TableCell(1, 1, 1, 1, "163.2", 1.0, false))
        val grids = listOf(grid, grid)
        val dir = tmp.newFolder("out")
        val xlsx = Exporter.write(dir, Exporter.plan(grids, listOf("a.png", "b.png"), ExportMode.SEPARATE_FILES, "a", false), ExportFormat.XLSX)
        assertEquals(2, xlsx.size)
        assertEquals("a_01.xlsx", xlsx[0].name)
        assertEquals("a_02.xlsx", xlsx[1].name)
        assertTrue(xlsx.all { it.length() > 0 })
        assertTrue(Files.readAllBytes(xlsx[0].toPath()).size > 100)
        val csv = Exporter.write(dir, Exporter.plan(grids, listOf("a.png", "b.png"), ExportMode.PER_IMAGE_SHEETS, "清单", false), ExportFormat.CSV)
        assertEquals(2, csv.size)
        val text = String(Files.readAllBytes(csv[0].toPath()), Charsets.UTF_8)
        assertTrue("CSV 需带 UTF-8 BOM", text.startsWith("\uFEFF"))
        assertTrue(text.contains("贵州茅台"))
        assertTrue(csv[0].name.endsWith(".csv"))
        assertEquals("x-2.csv", Exporter.uniqueFileName("x.csv", listOf("X.csv")))
        assertEquals("x.csv", Exporter.uniqueFileName("x.csv", listOf("y.csv")))
        assertEquals(0, Exporter.blockers(grids).size) // 无列冲突 → 无阻塞项
    }

    @Test
    fun sha256MatchesKnownVector() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", DesktopPipeline.sha256(ByteArray(0)))
        assertNotNull(DesktopPipeline.sha256("abc".toByteArray()))
    }
}
