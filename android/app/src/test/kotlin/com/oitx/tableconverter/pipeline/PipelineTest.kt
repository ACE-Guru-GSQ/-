package com.oitx.tableconverter.pipeline

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.ocr.OcrRawBlock
import com.oitx.tableconverter.core.ocr.OcrRawLine
import com.oitx.tableconverter.core.ocr.OcrRawPage
import com.oitx.tableconverter.core.ocr.OcrRawPoint
import com.oitx.tableconverter.core.ocr.OcrRawWord
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.rapidtable.RapidTableResult
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.history.HistoryStore
import com.oitx.tableconverter.ocr.OcrEngine
import com.oitx.tableconverter.ocr.OcrException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 识别流水线测试（OCR 测试替身）：成功（有框/无框）、空文本、低置信、无坐标降级、延迟、异常、取消。
 */
class PipelineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun word(v: String, x0: Int, y0: Int, x1: Int, y1: Int) = OcrRawWord(
        value = v, cornerPoints = listOf(
            OcrRawPoint(x0.toDouble(), y0.toDouble()), OcrRawPoint(x1.toDouble(), y0.toDouble()),
            OcrRawPoint(x1.toDouble(), y1.toDouble()), OcrRawPoint(x0.toDouble(), y1.toDouble())
        ), points = null, boundingBox = null
    )

    private fun page(vararg lines: List<OcrRawWord>) = OcrRawPage(
        value = "", blocks = listOf(OcrRawBlock(value = "", lines = lines.map { OcrRawLine(value = "", words = it.toList(), boundingBox = null) }))
    )

    private val grid = listOf(
        listOf(word("产品", 230, 185, 300, 215), word("单价", 450, 185, 520, 215)),
        listOf(word("笔记本", 215, 265, 400, 295), word("6999", 470, 265, 530, 295))
    )

    private class FakeEngine(val result: () -> OcrRawPage, val delayMs: Long = 0) : OcrEngine {
        override val name = "fake"
        override fun recognize(imageHandle: Any, width: Int, height: Int): OcrRawPage {
            if (delayMs > 0) Thread.sleep(delayMs)
            return result()
        }
    }


    private val lines = GridLines(mutableListOf(200, 420, 640), mutableListOf(160, 240, 320))
    private val preprocessor: (ByteArray) -> PreprocessedPage = { PreprocessedPage(Any(), 1200, 800, lines, 0, 128) }

    private fun controller(engine: OcrEngine, store: HistoryStore) = PipelineController(store, engine, preprocessor, { _, _ -> null })

    @Test
    fun successWithGridLinesProducesLinesModeAndPersistsTask() {
        val store = HistoryStore(tmp.newFolder())
        val out = controller(FakeEngine({ page(*grid.toTypedArray()) }), store)
            .run(listOf(ImportedPhoto(byteArrayOf(1), "a.jpg")), { true }, { false })
        assertEquals(1, out.grids.size)
        assertEquals(2, out.grids[0].rowCount)
        assertEquals(2, out.grids[0].colCount)
        assertEquals(listOf(false), out.failed)
        assertEquals(1, store.listTasks().size)
        val loaded = store.loadTask(out.taskId)!!
        assertEquals(2, loaded.grids[0].rowCount)
        assertTrue(loaded.sourcePaths[0].isNotEmpty())
    }

    @Test
    fun emptyOcrGivesEmptyGridWithHintAndNoCrash() {
        val store = HistoryStore(tmp.newFolder())
        val out = controller(FakeEngine({ OcrRawPage(value = "", blocks = emptyList()) }), store)
            .run(listOf(ImportedPhoto(byteArrayOf(1), "e.jpg")), { true }, { false })
        assertEquals(0, out.grids[0].rowCount)
        assertEquals(false, out.failed[0])
        assertTrue(out.warnings.any { it.contains("未识别到任何文字") })
    }

    @Test
    fun noCoordinatesDegradesToSingleColumn() {
        val store = HistoryStore(tmp.newFolder())
        val raw = OcrRawPage(value = "", blocks = listOf(OcrRawBlock(value = "", lines = listOf(
            OcrRawLine(value = "姓名 数量", words = listOf(OcrRawWord("姓名", null, null, null)), boundingBox = null),
            OcrRawLine(value = "苹果 3", words = emptyList(), boundingBox = null)
        ))))
        val out = controller(FakeEngine({ raw }), store).run(listOf(ImportedPhoto(byteArrayOf(1), "d.jpg")), { true }, { false })
        assertEquals(listOf(true), out.degraded)
        assertEquals(1, out.grids[0].colCount)
        assertTrue(out.warnings.any { it.contains("坐标") })
    }

    @Test
    fun engineExceptionMarksImageFailedButKeepsBatchOrder() {
        val store = HistoryStore(tmp.newFolder())
        val engine = object : OcrEngine {
            override val name = "boom"
            var calls = 0
            override fun recognize(imageHandle: Any, width: Int, height: Int): OcrRawPage {
                calls++
                if (calls == 1) throw OcrException("engine down")
                return page(*grid.toTypedArray())
            }
        }
        val out = controller(engine, store).run(
            listOf(ImportedPhoto(byteArrayOf(1), "1.jpg"), ImportedPhoto(byteArrayOf(2), "2.jpg")), { true }, { false }
        )
        assertEquals(listOf(true, false), out.failed)
        assertEquals(listOf("1.jpg", "2.jpg"), out.names)
        assertEquals(2, out.grids.size)
        assertTrue(out.warnings.any { it.contains("处理失败") })
    }

    @Test
    fun cancelDiscardsTaskDirectory() {
        val dir = tmp.newFolder()
        val store = HistoryStore(dir)
        var progressCalls = 0
        val out = runCatching {
            controller(FakeEngine({ page(*grid.toTypedArray()) }, delayMs = 50), store)
                .run(listOf(ImportedPhoto(byteArrayOf(1), "c.jpg")), { progressCalls++; false }, { false })
        }
        assertTrue(out.isFailure)
        assertTrue(out.exceptionOrNull() is PipelineController.CancelledException)
        assertEquals(0, store.listTasks().size)
        // 取消后任务目录被整体删除，历史目录内不留任何任务目录
        val remaining = dir.resolve("history").listFiles()?.filter { it.isDirectory } ?: emptyList()
        assertTrue(remaining.isEmpty())
    }

    @Test
    fun delayedEngineReportsPhases() {
        val store = HistoryStore(tmp.newFolder())
        val phases = mutableListOf<String>()
        controller(FakeEngine({ page(*grid.toTypedArray()) }, delayMs = 30), store)
            .run(listOf(ImportedPhoto(byteArrayOf(1), "s.jpg")), { phases.add(it.phase); true }, { false })
        assertTrue(phases.contains(PipelineController.PHASE_PREPROCESS))
        assertTrue(phases.contains(PipelineController.PHASE_OCR))
        assertTrue(phases.contains(PipelineController.PHASE_STRUCTURE))
        assertTrue(phases.contains(PipelineController.PHASE_SAVE))
    }
// ---- RapidTable 模型优先路径 ----

    @Test
    fun tableEngineResultIsUsedWhenAccepted() {
        val store = HistoryStore(tmp.newFolder())
        val modelGrid = com.oitx.tableconverter.core.ocr.RecognitionLogic.emptyGrid()
        val runData = "模型表格"
        val controller = PipelineController(
            store, FakeEngine({ page(*grid.toTypedArray()) }), preprocessor, { _, _ -> null },
            tableEngine = { _, _ -> RapidTableResult(
                com.oitx.tableconverter.core.model.TableGrid(
                    rowCount = 2, colCount = 2, cells = mutableListOf(
                        com.oitx.tableconverter.core.model.TableCell(0, 0, 1, 1, "甲", 1.0, false),
                        com.oitx.tableconverter.core.model.TableCell(0, 1, 1, 1, "乙", 1.0, false),
                        com.oitx.tableconverter.core.model.TableCell(1, 0, 1, 1, "丙", 1.0, false),
                        com.oitx.tableconverter.core.model.TableCell(1, 1, 1, 1, "丁", 1.0, false)
                    ), hasHeader = false, title = "", mode = com.oitx.tableconverter.core.model.TableMode.LINES,
                    warnings = mutableListOf(runData)
                ), 0.99
            ) }
        )
        val out = controller.run(listOf(ImportedPhoto(byteArrayOf(1), "m.jpg")), { true }, { false })
        assertEquals(PipelineController.MODEL_MODE, modeOf(controller, out))
        assertEquals("模型网格 2×2", 2, out.grids[0].rowCount)
        assertTrue(out.warnings.any { it.contains("模型表格") })
    }

    @Test
    fun tableEngineExceptionFallsBackToGeometric() {
        val store = HistoryStore(tmp.newFolder())
        val controller = PipelineController(
            store, FakeEngine({ page(*grid.toTypedArray()) }), preprocessor, { _, _ -> null },
            tableEngine = { _, _ -> throw IllegalStateException("模型不可用") }
        )
        val out = controller.run(listOf(ImportedPhoto(byteArrayOf(1), "f.jpg")), { true }, { false })
        assertEquals("lines", modeOf(controller, out))
        assertEquals(2, out.grids[0].rowCount)
    }

    @Test
    fun tableEngineLowScoreFallsBackToGeometric() {
        val store = HistoryStore(tmp.newFolder())
        val controller = PipelineController(
            store, FakeEngine({ page(*grid.toTypedArray()) }), preprocessor, { _, _ -> null },
            tableEngine = { _, _ -> RapidTableResult(
                RecognitionLogic.emptyGrid(), 0.5
            ) }
        )
        val out = controller.run(listOf(ImportedPhoto(byteArrayOf(1), "l.jpg")), { true }, { false })
        assertEquals("lines", modeOf(controller, out))
    }

    /** 复用 recognize 获取 mode（与 run 使用同一路径） */
    private fun modeOf(controller: PipelineController, out: com.oitx.tableconverter.pipeline.PipelineOutput): String {
        val pre = PreprocessedPage(Any(), 1200, 800, lines, 0, 128)
        return controller.recognize(pre).mode
    }
}
