package com.oitx.tableconverter.core.rapidtable

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import java.nio.FloatBuffer

/** 单次识别结果：网格 + 结构整体置信度（供选择门 accept 使用） */
class RapidTableResult(val grid: TableGrid, val score: Double)

/**
 * RapidTable 表格结构识别引擎（SLANet，ONNX Runtime 推理）。
 *
 * 复用 RapidAI/RapidTable 的模型与核心算法（Apache-2.0）：
 *   ch_ppstructure_mobile_v2_SLANet.onnx（SHA256 ddfc6c97…85e3，来源 ModelScope RapidAI/RapidTable v2.0.0，
 *   模型源自 PaddleOCR PP-Structure，Apache-2.0）。
 * 前后处理为 rapid_table 的 Kotlin 移植（见 TablePreprocess / TableStructureDecode），推理经 onnxruntime。
 *
 * @param session 已打开的 OrtSession（由调用方创建，便于 JVM 测试与 Android 运行时分别构造）
 * @param rawDict 模型元数据中的结构词表（可用 readVocab(session) 读取）
 */
class RapidTableEngine(
    private val session: OrtSession,
    rawDict: List<String>
) {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val preprocess = TablePreprocess(MAX_LEN)
    private val decode = TableLabelDecode(rawDict)
    private val inputName: String = session.inputNames.first()

    /**
     * 单图识别：图像 ARGB 像素 + OCR 文本行 → 表格网格。
     * 任何一步异常都抛出；是否回退由调用方决定（见 accept）。
     */
    fun recognize(argb: IntArray, width: Int, height: Int, ocrItems: List<TextItem>): RapidTableResult {
        val pre = preprocess.process(argb, width, height)
        val flat = FloatArray(3 * MAX_LEN * MAX_LEN)
        for (ch in 0 until 3) System.arraycopy(pre.tensor[ch], 0, flat, ch * MAX_LEN * MAX_LEN, MAX_LEN * MAX_LEN)
        val shape = longArrayOf(1, 3, MAX_LEN.toLong(), MAX_LEN.toLong())
        val structure: StructureResult
        OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                val out0 = result.get(0) as OnnxTensor
                val out1 = result.get(1) as OnnxTensor
                structure = decodeOutputs(out0, out1, pre.origWidth, pre.origHeight)
            }
        }
        return RapidTableResult(buildGrid(structure, ocrItems), structure.score)
    }

    /** 释放底层 OrtSession（应用退出时调用；引擎不可再用） */
    fun close() {
        session.close()
    }

    /** 两个输出按末维判别：末维 8 → bbox 回归，末维 = 词表大小 → 结构概率 */
    private fun decodeOutputs(
        outA: OnnxTensor,
        outB: OnnxTensor,
        origWidth: Int,
        origHeight: Int
    ): StructureResult {
        val sa = outA.info.shape
        val sb = outB.info.shape
        val vocab = decode.vocabSize.toLong()
        val bboxA = sa.size == 3 && sa[2] == 8L && sa[2] != vocab
        val bboxB = sb.size == 3 && sb[2] == 8L && sb[2] != vocab
        val (bboxTensor, probTensor) = when {
            bboxA && !bboxB -> Pair(outA, outB)
            bboxB && !bboxA -> Pair(outB, outA)
            else -> throw IllegalStateException("无法判别 SLANet 输出: ${sa.contentToString()} / ${sb.contentToString()}")
        }
        val bboxShape = bboxTensor.info.shape // [1, T, 8]
        val probShape = probTensor.info.shape // [1, T, vocab]
        require(probShape.size == 3 && probShape[2] == vocab) {
            "结构概率形状 ${probShape.contentToString()} 与词表 $vocab 不符"
        }
        val timeSteps = probShape[1].toInt()
        require(bboxShape[1] == probShape[1]) { "时间步不一致: ${bboxShape[1]} vs ${probShape[1]}" }
        val bboxFlat = FloatArray(timeSteps * 8)
        bboxTensor.floatBuffer.get(bboxFlat)
        val probFlat = FloatArray(timeSteps * decode.vocabSize)
        probTensor.floatBuffer.get(probFlat)
        return decode.decode(probFlat, timeSteps, bboxFlat, origWidth, origHeight)
    }

    /** 逻辑坐标 + OCR 匹配 → TableGrid（对应 TableMatch.filter_ocr_result + match_result + 单元格组装） */
    internal fun buildGrid(structure: StructureResult, ocrItems: List<TextItem>): TableGrid {
        val logicPoints = TableLogicPoints.decode(structure.tokens)
        val boxes = structure.cellBoxes
        if (logicPoints.isEmpty() || boxes.size != logicPoints.size) {
            throw IllegalStateException("结构 token 与单元格框不对齐: td=${logicPoints.size} box=${boxes.size}")
        }
        // filter_ocr_result：丢弃完全位于表格上边界之上的 OCR 行（通常是标题/表外文字）
        var tableTop = Double.MAX_VALUE
        for (b in boxes) {
            val minY = minOf(b[1], b[3], b[5], b[7])
            if (minY < tableTop) tableTop = minY
        }
        val inTable = ocrItems.filter { it.box.y1 > tableTop }
        val matched = TableMatcher.match(boxes, inTable.map { doubleArrayOf(it.box.x0, it.box.y0, it.box.x1, it.box.y1) })

        var maxRow = 0
        var maxCol = 0
        val cells = mutableListOf<TableCell>()
        for (i in logicPoints.indices) {
            val lp = logicPoints[i]
            maxRow = maxOf(maxRow, lp.rowEnd + 1)
            maxCol = maxOf(maxCol, lp.colEnd + 1)
            val idxList = matched[i] ?: emptyList()
            val text = idxList.joinToString(" ") { idx -> inTable[idx].text.trim() }
            val conf = if (idxList.isEmpty()) 1.0 else idxList.minOf { idx -> inTable[idx].conf }
            cells.add(
                TableCell(
                    row = lp.rowStart, col = lp.colStart, rowSpan = lp.rowSpan, colSpan = lp.colSpan,
                    text = text, conf = conf, lowConfidence = idxList.isNotEmpty() && conf < LOW_CONF
                )
            )
        }
        val warnings = mutableListOf<String>()
        if (ocrItems.size > inTable.size) {
            warnings.add("有 ${ocrItems.size - inTable.size} 行文字位于表格区域之外（如标题），未纳入表格")
        }
        warnings.add("表格结构由 RapidTable 端侧模型还原（整体置信度 ${"%.2f".format(structure.score)}），请核对合并与行列归属")
        return TableGrid(
            rowCount = maxRow, colCount = maxCol, cells = cells,
            hasHeader = false, title = "", mode = TableMode.LINES, warnings = warnings
        )
    }

    companion object {
        const val MAX_LEN = 488
        const val LOW_CONF = 0.75

        /** 从 ONNX 会话元数据读取结构词表（与 RapidTable get_character_list 的 splitlines 语义一致：不产生尾部空项） */
        fun readVocab(session: OrtSession): List<String> {
            val chars = session.metadata.customMetadata["character"]
                ?: throw IllegalStateException("模型缺少 character 元数据")
            return chars.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
        }

        /**
         * 模型网格选择门（可测试的纯函数）：
         * 满足以下全部条件才采用模型结果，否则回退几何算法：
         *  - 网格行列 ≥1；单元格数 ≥2；
         *  - 结构置信度 ≥ minScore；
         *  - 有文本的单元格比例 ≥ minMatchedRatio（防把纯文字段误认成表格）。
         */
        fun accept(grid: TableGrid, score: Double, minScore: Double = 0.9, minMatchedRatio: Double = 0.34): Boolean {
            if (grid.rowCount < 1 || grid.colCount < 1 || grid.cells.size < 2) return false
            if (score < minScore) return false
            val withText = grid.cells.count { it.text.isNotEmpty() }
            return withText.toDouble() / grid.cells.size >= minMatchedRatio
        }
    }
}
