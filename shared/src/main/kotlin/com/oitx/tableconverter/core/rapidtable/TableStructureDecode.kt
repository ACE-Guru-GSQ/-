package com.oitx.tableconverter.core.rapidtable

/**
 * SLANet 输出解码 + 单元格逻辑坐标 + OCR 匹配。
 *
 * 移植自 RapidTable（Apache-2.0，RapidAI；其中 table_matcher 源自 PaddlePaddle PP-Structure，Apache-2.0）：
 *   - table_structure/pp_structure/post_process.py（TableLabelDecode）
 *   - table_structure/utils.py（wrap_with_html_struct）
 *   - table_matcher/main.py（TableMatch.match_result / decode_one_logic_points）
 *   - table_matcher/utils.py（distance / compute_iou）
 * 保留原作者署名；算法行为与原实现逐条对应。
 */

/** 结构 token 序列 + 每个单元格的预测框（8 值四点，原图坐标）+ 整体置信度 */
class StructureResult(
    val tokens: List<String>,
    val cellBoxes: List<DoubleArray>, // 每个 td 一个 [x0,y0,x1,y1,x2,y2,x3,y3]，原图像素坐标
    val score: Double
)

/** 单元格逻辑坐标（行起止、列起止，均含端点） */
class LogicPoint(val rowStart: Int, val rowEnd: Int, val colStart: Int, val colEnd: Int) {
    val rowSpan: Int get() = rowEnd - rowStart + 1
    val colSpan: Int get() = colEnd - colStart + 1
}

/** 词表处理（与 TableLabelDecode.__init__ 的 merge_no_span_structure 一致） */
object TableVocab {
    const val SOS = "sos"
    const val EOS = "eos"

    /** 追加 <td></td>、移除 <td>、加 sos/eos（顺序与原实现一致） */
    fun build(rawDict: List<String>): List<String> {
        val dict = rawDict.toMutableList()
        if (!dict.contains("<td></td>")) dict.add("<td></td>")
        dict.remove("<td>")
        return listOf(SOS) + dict + listOf(EOS)
    }
}

/** 结构输出解码（TableLabelDecode.decode 的单图批=1 版本） */
class TableLabelDecode(rawDict: List<String>) {

    private val character: List<String> = TableVocab.build(rawDict)
    private val charToIndex: Map<String, Int> = character.withIndex().associate { (i, s) -> s to i }
    private val tdTokens = setOf("<td>", "<td", "<td></td>")
    private val sosIdx: Int = charToIndex[TableVocab.SOS] ?: 0
    private val eosIdx: Int = charToIndex[TableVocab.EOS] ?: character.size - 1

    val vocabSize: Int get() = character.size

    /**
     * @param structureProbShape 结构概率输出（时间步 × 词表）行主序
     * @param bboxPreds 对应的 bbox 输出（时间步 × 8）
     */
    fun decode(structureProbs: FloatArray, timeSteps: Int, bboxPreds: FloatArray, origWidth: Int, origHeight: Int): StructureResult {
        require(structureProbs.size >= timeSteps * character.size) { "structureProbs 尺寸不足" }
        val tokens = mutableListOf<String>()
        val boxes = mutableListOf<DoubleArray>()
        val scores = mutableListOf<Double>()
        val ignored = intArrayOf(sosIdx, eosIdx)
        for (t in 0 until timeSteps) {
            // argmax / max
            var bestIdx = 0
            var bestVal = Float.NEGATIVE_INFINITY
            val base = t * character.size
            for (c in character.indices) {
                val v = structureProbs[base + c]
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = c
                }
            }
            if (t > 0 && bestIdx == eosIdx) break
            if (bestIdx == ignored[0] || bestIdx == ignored[1]) continue
            val text = character[bestIdx]
            if (text in tdTokens) {
                val bbox = DoubleArray(8)
                for (k in 0 until 8) bbox[k] = bboxPreds[t * 8 + k].toDouble()
                // _bbox_decode：x *= 原图宽，y *= 原图高（与原实现 shape[:2] = [h, w] 的用法一致：偶序号 × w，奇序号 × h）
                for (k in 0 until 8 step 2) bbox[k] = bbox[k] * origWidth
                for (k in 1 until 8 step 2) bbox[k] = bbox[k] * origHeight
                boxes.add(bbox)
            }
            tokens.add(text)
            scores.add(bestVal.toDouble())
        }
        // 说明：参考实现此处会过滤全零占位框（filter_blank_bbox）；
        // 本移植保留全部框以维持「框 ↔ 逻辑坐标 ↔ td token」的对齐（全零框与任何 OCR 的 IoU 为 0，
        // 自然不参与匹配，效果等同），避免过滤后索引错位。
        val score = if (scores.isEmpty()) 0.0 else scores.average()
        return StructureResult(tokens, boxes, score)
    }
}

/** 单元格逻辑坐标（TableMatch.decode_one_logic_points 的忠实移植） */
object TableLogicPoints {

    fun decode(tokens: List<String>): List<LogicPoint> {
        val logicPoints = mutableListOf<LogicPoint>()
        val occupied = HashSet<Pair<Int, Int>>()
        var currentRow = 0
        var currentCol = 0
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token == "<tr>" -> currentCol = 0
                token == "</tr>" -> currentRow++
                token.startsWith("<td") -> {
                    var colspan = 1
                    var rowspan = 1
                    var j = i
                    if (token != "<td></td>") {
                        j++
                        while (j < tokens.size && !tokens[j].startsWith(">")) {
                            val attr = tokens[j]
                            if (attr.contains("colspan=")) colspan = attr.substringAfter('=').trim('"', '\'').toIntOrNull() ?: 1
                            else if (attr.contains("rowspan=")) rowspan = attr.substringAfter('=').trim('"', '\'').toIntOrNull() ?: 1
                            j++
                        }
                    }
                    i = j
                    while (occupied.contains(currentRow to currentCol)) currentCol++
                    logicPoints.add(LogicPoint(currentRow, currentRow + rowspan - 1, currentCol, currentCol + colspan - 1))
                    for (r in currentRow until currentRow + rowspan) for (c in currentCol until currentCol + colspan) occupied.add(r to c)
                    currentCol += colspan
                }
            }
            i++
        }
        return logicPoints
    }
}

/** OCR 文本行 → 单元格匹配（TableMatch.match_result / filter_ocr_result 的忠实移植） */
object TableMatcher {

    /** 8 值四点（或 4 值 xyxy）→ xyxy */
    fun toXYXY(box: DoubleArray): DoubleArray =
        if (box.size == 8) doubleArrayOf(
            minOf(box[0], box[2], box[4], box[6]), minOf(box[1], box[3], box[5], box[7]),
            maxOf(box[0], box[2], box[4], box[6]), maxOf(box[1], box[3], box[5], box[7])
        ) else box

    /** distance（table_matcher/utils.py） */
    fun distance(box1: DoubleArray, box2: DoubleArray): Double {
        val dis = (kotlin.math.abs(box2[0] - box1[0]) + kotlin.math.abs(box2[1] - box1[1]) +
            kotlin.math.abs(box2[2] - box1[2]) + kotlin.math.abs(box2[3] - box1[3]))
        val dis2 = kotlin.math.abs(box2[0] - box1[0]) + kotlin.math.abs(box2[1] - box1[1])
        val dis3 = kotlin.math.abs(box2[2] - box1[2]) + kotlin.math.abs(box2[3] - box1[3])
        return dis + minOf(dis2, dis3)
    }

    /** compute_iou（table_matcher/utils.py；输入均为 [y0,x0,y1,x1] 语义，实现忠实保留） */
    fun computeIou(rec1: DoubleArray, rec2: DoubleArray): Double {
        val s1 = (rec1[2] - rec1[0]) * (rec1[3] - rec1[1])
        val s2 = (rec2[2] - rec2[0]) * (rec2[3] - rec2[1])
        val sum = s1 + s2
        val left = maxOf(rec1[1], rec2[1])
        val right = minOf(rec1[3], rec2[3])
        val top = maxOf(rec1[0], rec2[0])
        val bottom = minOf(rec1[2], rec2[2])
        if (left >= right || top >= bottom) return 0.0
        val inter = (right - left) * (bottom - top)
        return inter / (sum - inter)
    }

    /**
     * match_result：OCR 框 → 单元格索引（IoU 优先、L1 距离次之；IoU 过小则不匹配）。
     * @return 单元格索引 → 匹配到的 OCR 行索引列表
     */
    fun match(cellBoxes: List<DoubleArray>, ocrBoxes: List<DoubleArray>, minIou: Double = 1e-8): Map<Int, List<Int>> {
        val matched = LinkedHashMap<Int, MutableList<Int>>()
        for (i in ocrBoxes.indices) {
            val gt = toXYXY(ocrBoxes[i])
            var bestJ = -1
            var bestIouGap = Double.MAX_VALUE
            var bestDist = Double.MAX_VALUE
            for (j in cellBoxes.indices) {
                val pred = toXYXY(cellBoxes[j])
                val iou = computeIou(gt, pred)
                if (iou <= 0) continue
                val iouGap = 1.0 - iou
                val dist = distance(gt, pred)
                if (iouGap < bestIouGap || (iouGap == bestIouGap && dist < bestDist)) {
                    bestIouGap = iouGap
                    bestDist = dist
                    bestJ = j
                }
            }
            if (bestJ < 0 || bestIouGap >= 1.0 - minIou) continue
            matched.getOrPut(bestJ) { mutableListOf() }.add(i)
        }
        return matched
    }
}
