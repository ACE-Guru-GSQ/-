package com.oitx.tableconverter.core.template

import com.oitx.tableconverter.core.model.FieldConflict
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.text.DateTimeParser
import com.oitx.tableconverter.core.text.DateTimeParts
import com.oitx.tableconverter.core.text.TimeParts
import com.oitx.tableconverter.core.util.Geom
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 券商成交列表 / 卡片解析器（纯 Kotlin，模板驱动）。与 HarmonyOS core/template/ListLayoutParser.ets 行为一致。
 *
 * 两种版式：
 *  1. 表头 + 数据行：表头别名 → 语义字段 → 列锚点（中心最近且落在列范围内）；
 *     同字段多候选按优先级选定，并列 → 列冲突；长截图中重复表头行自动跳过。
 *  2. 无表头卡片：含日期时间的行收尾切分记录块；数字按「子行 × 横向簇」聚成槽位，
 *     用词法先验 + 全页成交额对账一致率为槽位指派字段。
 *
 * 语义规则（规格 §4.3）与诚实回退见 TS 版注释。
 */
data class TemplateParseResult(
    /** 解析出的网格（含表头行）；未匹配为 null */
    val grid: TableGrid?,
    /** 是否按模板命中 */
    val matched: Boolean,
    /** 未命中 / 回退原因 */
    val reason: String,
    /** 是否存在疑似成交列表信号 */
    val suspected: Boolean,
    /** 命中的券商表头预设 */
    val preset: String,
    val recordCount: Int
)

class TextLine(var items: MutableList<TextItem>, var y0: Double, var y1: Double)

class Anchor(val field: String, val cx: Double, val x0: Double, val x1: Double)

class HeaderInfo(val anchors: MutableList<Anchor>, val conflicts: MutableList<FieldConflict>, val headerTexts: MutableList<String>, var fromOrderColumns: Boolean)

class NumCand(val text: String, val x0: Double, val x1: Double, val lineIdx: Int, val conf: Double, val colorRole: String, val directionHint: String)

class Slot(val lineIdx: Int, var x0: Double, var x1: Double, val members: MutableList<Int>)

class Block(val lines: MutableList<TextLine>)

class RecordFields {
    var dateTime: DateTimeParts? = null
    var timeOnly: TimeParts? = null
    var dateOnly: DateTimeParts? = null
    var name: String = ""
    var code: String = ""
    var price: String = ""
    var qty: String = ""
    var amount: String = ""
    var amountFromNet: Boolean = false
    var direction: String = ""
    var colorRole: String = ""
    var conf: Double = 1.0
    var blocking: Boolean = false
    var mismatch: Boolean = false
    var duplicate: Boolean = false
    val notes: MutableList<String> = mutableListOf()
}

class Stripped(val text: String, val direction: String)

class NameCode(val name: String, val code: String)

object ListLayoutParser {
    /** 表头至少命中的语义字段数 */
    const val MIN_HEADER_FIELDS: Int = 3

    private val FIELDS = listOf("code", "price", "qty", "amount", "netAmount")
    private const val CODE_INDEX = 0
    private const val PRICE_INDEX = 1
    private const val QTY_INDEX = 2
    private const val AMOUNT_INDEX = 3

    private val WS_RUN = Regex("\\s+")
    private val DIGIT_SPACE = Regex("(\\d)[ ]+(\\d)")
    private val CURRENCY_UNIT = Regex("[¥￥\$€£元股]")
    private val NUMBER_BODY = Regex("^\\d+(\\.\\d+)?$")
    private val DIGITS_ONLY = Regex("^\\d+$")
    private val THOUSANDS_SEP = Regex(",(?=\\d{3})")
    private val EXCH_PREFIX = Regex("^(?:SH|SZ|BJ)\\.?", RegexOption.IGNORE_CASE)
    private val EXCH_SUFFIX = Regex("\\.(?:SH|SZ|BJ|HK)$", RegexOption.IGNORE_CASE)
    private val NAME_CODE_PREFIX = Regex("^(?:SH|SZ|BJ)\\.?(\\d{3,6})(?![\\d.])\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val NAME_CODE = Regex("^(.*?)(\\d{3,6})(?:\\.(?:SH|SZ|BJ|HK))?(?![\\d.])(.*)$", RegexOption.IGNORE_CASE)
    private val LEADING_SIGN = Regex("^[-−－]")
    private val PAREN_NEGATIVE = Regex("^\\((.*)\\)$")

    /**
     * 主入口：OCR 文本条目 → 成交记录网格。返回 matched=false 表示未命中模板，调用方应回退几何算法。
     */
    fun parse(items: List<TextItem>, template: ListTemplate, opt: TemplateOptions): TemplateParseResult {
        fun fail(reason: String, suspected: Boolean) = TemplateParseResult(null, false, reason, suspected, "", 0)
        val valid = items.filter { TemplateRegistry.toHalfWidth(it.text).trim().isNotEmpty() }
        if (valid.size < 4) {
            return fail("文本条目不足", false)
        }
        val lines = buildLines(valid)
        if (lines.isEmpty()) {
            return fail("未形成文本行", false)
        }
        val keep = lines.map { !isDropLine(it, template) }

        // 1. 表头识别
        var header: HeaderInfo? = null
        var headerLine = -1
        for (i in lines.indices) {
            if (header != null) {
                break
            }
            if (!keep[i] || lines[i].items.size < 2) {
                continue
            }
            val info = headerOfLine(lines[i], template, opt)
            if (info != null) {
                header = info
                headerLine = i
            }
        }

        // 2. 记录解析
        var records: List<RecordFields>
        var conflicts: List<FieldConflict> = emptyList()
        var preset = ""
        var fromOrderColumns = false
        if (header != null) {
            conflicts = header.conflicts
            fromOrderColumns = header.fromOrderColumns
            preset = TemplateRegistry.presetFor(header.headerTexts, template)
            records = parseWithHeader(lines, keep, headerLine, header, template, opt)
            if (records.isEmpty()) {
                val warn = "按「${template.name}」模板匹配到表头" + (if (preset.isNotEmpty()) "（预设：$preset）" else "") + "，但未解析出成交记录，请核对"
                val gridOnly = buildGrid(emptyList(), template, opt, conflicts, mutableListOf(warn))
                return TemplateParseResult(gridOnly, true, "", true, preset, 0)
            }
        } else {
            records = parseHeaderless(lines, keep, template, opt)
            val strong = records.count { isStrongRecord(it) }
            if (records.isEmpty() || strong < min(2, records.size) || !hasTradeTimeEvidence(records)) {
                val suspected = hasTradeSignals(lines, keep, template)
                return fail(if (suspected) "检测到疑似成交列表，但未能按模板解析出记录" else "未检测到成交列表信号", suspected)
            }
        }

        // 3. 同一截图内去重
        val dupCount = markDuplicates(records, template)

        // 4. 汇总警告
        var pending = 0
        var mismatch = 0
        var inferred = 0
        var noDirection = 0
        for (rec in records) {
            when (reviewState(rec)) {
                ReviewState.MISMATCH -> mismatch++
                ReviewState.PENDING -> {
                    pending++
                    if (rec.direction.isEmpty()) {
                        noDirection++
                    }
                }
                ReviewState.INFERRED -> inferred++
            }
        }
        val warnings = mutableListOf<String>()
        warnings.add(
            "按「${template.name}」模板还原 ${records.size} 条成交" +
                (if (preset.isNotEmpty()) "（表头预设：$preset；预设未经真实券商截图验证）"
                else if (header == null) "（无表头卡片版式，字段归属由对账校验推断，请核对）" else "")
        )
        if (mismatch > 0) {
            warnings.add("$mismatch 条成交额对账不符，已标「待复核」，原始数值未改写")
        }
        if (pending > 0) {
            warnings.add("$pending 条记录待处理" + (if (noDirection > 0) "（其中 $noDirection 条无法判定买卖方向，数量未带符号）" else ""))
        }
        if (inferred > 0) {
            warnings.add("$inferred 条成交日期缺年份，已按参考时间推断年份并标注")
        }
        if (dupCount > 0) {
            warnings.add("$dupCount 条重复记录已标「去重跳过」，默认不导出")
        }
        if (fromOrderColumns) {
            warnings.add("未找到「成交」列，已按「委托」列还原价格/数量，请核对")
        }
        for (c in conflicts) {
            warnings.add("列冲突：「${fieldLabel(c.field)}」同时命中 ${c.candidates.joinToString(" / ")}，请在模板设置中选定一列后再导出")
        }
        val grid = buildGrid(records, template, opt, conflicts, warnings)
        return TemplateParseResult(grid, true, "", true, preset, records.size)
    }

    // ------------------------------------------------------------------
    // 行构建与过滤
    // ------------------------------------------------------------------

    fun buildLines(items: List<TextItem>): MutableList<TextLine> {
        val sorted = items.sortedWith(compareBy({ it.box.y0 }, { it.box.x0 }))
        val lines = mutableListOf<TextLine>()
        for (it in sorted) {
            val g = lines.lastOrNull()
            if (g != null) {
                val ov = Geom.overlap1d(it.box.y0, it.box.y1, g.y0, g.y1)
                val minH = min(max(1.0, it.box.y1 - it.box.y0), max(1.0, g.y1 - g.y0))
                if (ov / minH >= 0.5) {
                    g.items.add(it)
                    g.y0 = min(g.y0, it.box.y0)
                    g.y1 = max(g.y1, it.box.y1)
                    continue
                }
            }
            lines.add(TextLine(mutableListOf(it), it.box.y0, it.box.y1))
        }
        for (ln in lines) {
            ln.items.sortBy { it.box.x0 }
        }
        return lines
    }

    /** 汇总行 / 噪声行：整行文本命中模板丢弃正则 */
    fun isDropLine(line: TextLine, template: ListTemplate): Boolean {
        val joined = WS_RUN.replace(line.items.joinToString(" ") { TemplateRegistry.toHalfWidth(it.text).trim() }, " ").trim()
        return template.dropRowPatterns.any { Regex(it).containsMatchIn(joined) }
    }

    /** 是否存在疑似成交列表信号：≥2 行含日期时间或编码形态的条目 */
    fun hasTradeSignals(lines: List<TextLine>, keep: List<Boolean>, template: ListTemplate): Boolean {
        var hits = 0
        for (i in lines.indices) {
            if (!keep[i]) {
                continue
            }
            if (lines[i].items.any { s ->
                    val c = cleanFieldText(s.text, template)
                    DateTimeParser.looksLikeDateTime(c) || isCodeText(c, template)
                }) {
                hits++
            }
        }
        return hits >= 2
    }

    // ------------------------------------------------------------------
    // 表头模式
    // ------------------------------------------------------------------

    /** 判断某行是否为表头；返回锚点（已按优先级选定，并列记为冲突） */
    fun headerOfLine(line: TextLine, template: ListTemplate, opt: TemplateOptions): HeaderInfo? {
        val fields = mutableListOf<String>()
        val matchesByField = mutableListOf<MutableList<HeaderMatch>>()
        val itemsByField = mutableListOf<MutableList<TextItem>>()
        val headerTexts = mutableListOf<String>()
        for (it in line.items) {
            headerTexts.add(TemplateRegistry.toHalfWidth(it.text).trim())
            for (m in TemplateRegistry.matchHeader(it.text, template)) {
                var idx = fields.indexOf(m.field)
                if (idx < 0) {
                    fields.add(m.field)
                    matchesByField.add(mutableListOf())
                    itemsByField.add(mutableListOf())
                    idx = fields.size - 1
                }
                matchesByField[idx].add(m)
                itemsByField[idx].add(it)
            }
        }
        val signalFields = fields.filter { it != "ignore" }
        if (signalFields.size < MIN_HEADER_FIELDS) {
            return null
        }
        var strong = 0
        var top = 0
        for (i in fields.indices) {
            val f = fields[i]
            if (f == "code" || f == "direction" || f == "status") {
                strong++
            }
            if (f == "datetime" || f == "price" || f == "qty" || f == "amount" || f == "name") {
                if (matchesByField[i].any { it.priority >= 5 }) {
                    top++
                }
            }
        }
        if (strong == 0 && top < 2) {
            return null
        }
        val anchors = mutableListOf<Anchor>()
        val conflicts = mutableListOf<FieldConflict>()
        var fromOrderColumns = false
        for (i in fields.indices) {
            val field = fields[i]
            var chosen: HeaderMatch? = null
            var chosenItem: TextItem? = null
            val userPick = opt.chosen.filter { it.field == field }.lastOrNull()?.let { TemplateRegistry.normalizeHeader(it.header) } ?: ""
            for (k in matchesByField[i].indices) {
                if (userPick.isNotEmpty() && TemplateRegistry.normalizeHeader(itemsByField[i][k].text) == userPick) {
                    chosen = matchesByField[i][k]
                    chosenItem = itemsByField[i][k]
                }
            }
            if (chosen == null) {
                val pick = TemplateRegistry.pickByPriority(matchesByField[i])
                if (pick != null) {
                    for (k in matchesByField[i].indices) {
                        if (matchesByField[i][k].priority == pick.priority) {
                            chosen = matchesByField[i][k]
                            chosenItem = itemsByField[i][k]
                        }
                    }
                } else {
                    val cands = itemsByField[i].map { TemplateRegistry.toHalfWidth(it.text).trim() }
                    conflicts.add(FieldConflict(field, cands.toMutableList()))
                    chosen = matchesByField[i][0]
                    chosenItem = itemsByField[i][0]
                }
            }
            if (chosenItem != null && chosen != null) {
                if ((field == "price" || field == "qty") && chosen.priority < 5) {
                    fromOrderColumns = true
                }
                anchors.add(Anchor(field, Geom.centerX(chosenItem.box), chosenItem.box.x0, chosenItem.box.x1))
            }
        }
        return HeaderInfo(anchors, conflicts, headerTexts, fromOrderColumns)
    }

    /** 表头模式下逐行归属；与表头签名相同的后续行视为重复表头跳过 */
    private fun parseWithHeader(lines: MutableList<TextLine>, keep: List<Boolean>, headerLine: Int, header: HeaderInfo, template: ListTemplate, opt: TemplateOptions): List<RecordFields> {
        val records = mutableListOf<RecordFields>()
        for (i in lines.indices) {
            if (i <= headerLine || !keep[i]) {
                continue
            }
            if (lines[i].items.size >= 2 && headerOfLine(lines[i], template, opt) != null) {
                continue
            }
            val rec = newRecord()
            val perField = MutableList(header.anchors.size) { mutableListOf<String>() }
            val perFieldColor = MutableList(header.anchors.size) { mutableListOf<String>() }
            val perFieldConf = MutableList(header.anchors.size) { mutableListOf<Double>() }
            for (it in lines[i].items) {
                val idx = nearestAnchor(it, header.anchors)
                if (idx < 0) {
                    continue
                }
                perField[idx].add(cleanFieldText(it.text, template))
                perFieldColor[idx].add(it.colorRole)
                perFieldConf[idx].add(it.conf)
            }
            var assigned = 0
            for (k in header.anchors.indices) {
                if (perField[k].isEmpty()) {
                    continue
                }
                assigned++
                assignField(rec, header.anchors[k].field, joinFieldTexts(perField[k]), template, opt, minOf(perFieldConf[k]), firstNonEmpty(perFieldColor[k]))
            }
            if (assigned < 2 && records.isNotEmpty()) {
                mergeInto(records.last(), rec)
                continue
            }
            if (isRecordLike(rec)) {
                records.add(rec)
            }
        }
        return finalize(records, template, opt)
    }

    /** 数据条目 → 列锚点：中心最近且落在该锚点的列范围内 */
    fun nearestAnchor(it: TextItem, anchors: List<Anchor>): Int {
        val cx = Geom.centerX(it.box)
        var best = -1
        var bestD = Double.MAX_VALUE
        for (i in anchors.indices) {
            val d = abs(cx - anchors[i].cx)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        if (best < 0) {
            return -1
        }
        val a = anchors[best]
        val width = max(1.0, a.x1 - a.x0)
        val left = if (best > 0) (anchors[best - 1].x1 + a.x0) / 2 else a.x0 - 0.75 * width
        val right = if (best < anchors.size - 1) (a.x1 + anchors[best + 1].x0) / 2 else a.x1 + 0.75 * width
        return if (cx < left || cx > right) -1 else best
    }

    // ------------------------------------------------------------------
    // 无表头（卡片）模式
    // ------------------------------------------------------------------

    private fun parseHeaderless(lines: MutableList<TextLine>, keep: List<Boolean>, template: ListTemplate, opt: TemplateOptions): List<RecordFields> {
        val blocks = mutableListOf<Block>()
        val blockDates = mutableListOf<DateTimeParts?>()
        var sectionDate: DateTimeParts? = null
        var cur: Block? = null
        var curHasDate = false
        var curHasCode = false
        fun closeBlock() {
            val c = cur ?: return
            if (!curHasDate && !curHasCode && blocks.isNotEmpty()) {
                blocks.last().lines.addAll(c.lines)
            } else {
                blocks.add(c)
                blockDates.add(sectionDate)
            }
            cur = null
            curHasDate = false
            curHasCode = false
        }
        for (i in lines.indices) {
            if (!keep[i]) {
                continue
            }
            val ln = lines[i]
            var dateItems = 0
            var timeItems = 0
            var codeItems = 0
            var other = 0
            for (it in ln.items) {
                val s = cleanFieldText(it.text, template)
                if (s.isEmpty()) {
                    continue
                }
                when {
                    DateTimeParser.isTimeOnly(s) -> timeItems++
                    DateTimeParser.looksLikeDateTime(s) -> dateItems++
                    isCodeText(s, template) -> codeItems++
                    else -> other++
                }
            }
            if (dateItems == 1 && timeItems == 0 && other == 0 && codeItems == 0) {
                for (it in ln.items) {
                    DateTimeParser.parse(cleanFieldText(it.text, template), 0, 0, 0)?.let { sectionDate = it }
                }
                continue
            }
            if (cur == null) {
                cur = Block(mutableListOf())
            }
            cur!!.lines.add(ln)
            if (dateItems + timeItems > 0) {
                curHasDate = true
            }
            if (codeItems > 0) {
                curHasCode = true
            }
            if (curHasDate) {
                closeBlock()
            }
        }
        closeBlock()
        if (blocks.isEmpty()) {
            return emptyList()
        }

        val numCands = blocks.map { b ->
            b.lines.flatMapIndexed { li, ln -> ln.items.mapNotNull { numericCandidate(it, li, template) } }.toMutableList()
        }
        val charH = medianHeight(lines)
        val slots = clusterSlots(numCands, charH)
        val assign = assignSlots(numCands, slots, template, opt)

        val records = mutableListOf<RecordFields>()
        for (b in blocks.indices) {
            val rec = newRecord()
            blockDates[b]?.let { rec.dateOnly = it }
            for (ln in blocks[b].lines) {
                for (it in ln.items) {
                    val s = cleanFieldText(TemplateRegistry.toHalfWidth(it.text).trim(), template)
                    if (s.isEmpty()) {
                        continue
                    }
                    if (it.colorRole.isNotEmpty() && rec.colorRole.isEmpty()) {
                        rec.colorRole = it.colorRole
                    }
                    if (isNumeric(s)) {
                        continue
                    }
                    if (DateTimeParser.isTimeOnly(s)) {
                        DateTimeParser.parseTimeOnly(s)?.let { rec.timeOnly = it }
                        continue
                    }
                    if (DateTimeParser.looksLikeDateTime(s)) {
                        val dt = DateTimeParser.parse(s, opt.referenceYear, opt.referenceMonth, opt.referenceDay)
                        if (dt != null) {
                            if (dt.hasTime) {
                                rec.dateTime = dt
                            } else if (rec.dateOnly == null) {
                                rec.dateOnly = dt
                            }
                        }
                        continue
                    }
                    val stripped = stripDirectionWords(s, template)
                    if (stripped.direction.isNotEmpty() && rec.direction.isEmpty()) {
                        rec.direction = stripped.direction
                    }
                    if (stripped.text.isEmpty() || isNumeric(stripped.text)) {
                        continue
                    }
                    val nc = splitNameCode(stripped.text, template)
                    if (nc.code.isNotEmpty() && rec.code.isEmpty()) {
                        rec.code = nc.code
                    }
                    if (nc.name.isNotEmpty() && rec.name.isEmpty()) {
                        rec.name = nc.name
                    }
                }
            }
            for (s in slots.indices) {
                val f = assign[s]
                if (f < 0) {
                    continue
                }
                for (id in slots[s].members) {
                    if (floor(id / 10000.0).toInt() != b) {
                        continue
                    }
                    val c = numCands[b][id % 10000]
                    if (c.directionHint.isNotEmpty() && rec.direction.isEmpty()) {
                        rec.direction = c.directionHint
                    }
                    assignField(rec, FIELDS[f], c.text, template, opt, c.conf, c.colorRole)
                }
            }
            if (isRecordLike(rec)) {
                records.add(rec)
            }
        }
        return finalize(records, template, opt)
    }

    private fun numericCandidate(it: TextItem, lineIdx: Int, template: ListTemplate): NumCand? {
        val stripped = stripDirectionWords(TemplateRegistry.toHalfWidth(it.text).trim(), template)
        val cleaned = cleanFieldText(stripped.text, template)
        if (!isNumeric(cleaned)) {
            return null
        }
        return NumCand(cleaned, it.box.x0, it.box.x1, lineIdx, it.conf, it.colorRole, stripped.direction)
    }

    /** 同一子行内：按 x 排序，间隔超过阈值处切分 */
    fun clusterSlots(numCands: List<MutableList<NumCand>>, charH: Double): MutableList<Slot> {
        val lineIdxs = numCands.flatten().map { it.lineIdx }.distinct().sorted()
        val gapTol = max(0.6 * charH, 8.0)
        val slots = mutableListOf<Slot>()
        for (li in lineIdxs) {
            val refs = mutableListOf<Pair<Int, NumCand>>() // id to cand
            for (b in numCands.indices) {
                for (i in numCands[b].indices) {
                    if (numCands[b][i].lineIdx == li) {
                        refs.add(b * 10000 + i to numCands[b][i])
                    }
                }
            }
            refs.sortBy { it.second.x0 }
            var cur: Slot? = null
            for ((id, c) in refs) {
                if (cur == null || c.x0 - cur.x1 > gapTol) {
                    val s = Slot(li, c.x0, c.x1, mutableListOf())
                    slots.add(s)
                    cur = s
                }
                cur!!.members.add(id)
                cur.x0 = min(cur.x0, c.x0)
                cur.x1 = max(cur.x1, c.x1)
            }
        }
        slots.sortWith(compareBy({ it.lineIdx }, { it.x0 }))
        return slots
    }

    /** 为槽位指派字段（FIELDS 下标，-1 = 不用）：穷举 ≤5 字段的排列，取评分最高者 */
    fun assignSlots(numCands: List<MutableList<NumCand>>, slots: List<Slot>, template: ListTemplate, opt: TemplateOptions): IntArray {
        val n = slots.size
        if (n == 0) {
            return IntArray(0)
        }
        val memberTexts = slots.map { s -> s.members.map { id -> numCands[id / 10000][id % 10000].text } }
        val memberBlock = slots.map { s -> s.members.map { id -> id / 10000 } }
        val fieldCount = FIELDS.size
        val best = IntArray(n) { -1 }
        val cur = IntArray(n) { -1 }
        val used = BooleanArray(fieldCount)
        var bestScore = Double.NEGATIVE_INFINITY
        val limit = min(n, 6)
        fun evaluate() {
            val score = scoreAssignment(memberTexts, memberBlock, cur, slots, template)
            if (score > bestScore) {
                bestScore = score
                cur.copyInto(best)
            }
        }
        fun recurse(slotIdx: Int) {
            if (slotIdx == limit) {
                evaluate()
                return
            }
            for (f in -1 until fieldCount) {
                if (f >= 0 && used[f]) {
                    continue
                }
                cur[slotIdx] = f
                if (f >= 0) {
                    used[f] = true
                }
                recurse(slotIdx + 1)
                if (f >= 0) {
                    used[f] = false
                }
            }
        }
        recurse(0)
        return best
    }

    /** 指派评分：词法先验 + 成交额最右 + 全页对账一致率 */
    fun scoreAssignment(memberTexts: List<List<String>>, memberBlock: List<List<Int>>, assign: IntArray, slots: List<Slot>, template: ListTemplate): Double {
        var score = 0.0
        val values = memberTexts.map { texts -> texts.map { parseNumber(it) } }
        for (s in slots.indices) {
            val f = assign[s]
            val n = memberTexts[s].size
            if (f < 0 || n == 0) {
                continue
            }
            var ints = 0
            var decs = 0
            var codeLike = 0
            for (t0 in memberTexts[s]) {
                val t = t0.replace(",", "").replace(Regex("[-+]"), "")
                if (t.contains('.')) {
                    decs++
                } else {
                    ints++
                }
                if (isCodeText(t, template)) {
                    codeLike++
                }
            }
            when (f) {
                CODE_INDEX -> score += (codeLike.toDouble() / n) * 4 - (decs.toDouble() / n) * 4
                PRICE_INDEX -> score += (decs.toDouble() / n) * 1.5 - (ints.toDouble() / n) * 0.5
                QTY_INDEX -> score += (ints.toDouble() / n) * 1.5 - (decs.toDouble() / n) * 4
                AMOUNT_INDEX -> {
                    val rightmost = slots.indices.none { s2 -> s2 != s && assign[s2] >= 0 && slots[s2].lineIdx == slots[s].lineIdx && slots[s2].x0 > slots[s].x1 }
                    if (rightmost) {
                        score += 1
                    }
                }
            }
        }
        val maxBlock = memberBlock.maxOfOrNull { it.maxOrNull()?.plus(1) ?: 0 } ?: 0
        var reconciled = 0
        var total = 0
        for (b in 0 until maxBlock) {
            val byField = arrayOfNulls<Double>(FIELDS.size)
            for (s in slots.indices) {
                val f = assign[s]
                if (f < 0) {
                    continue
                }
                val pos = memberBlock[s].indexOf(b)
                if (pos >= 0 && values[s][pos] != null && byField[f] == null) {
                    byField[f] = values[s][pos]
                }
            }
            val price = byField[PRICE_INDEX]
            val qty = byField[QTY_INDEX]
            val amount = byField[AMOUNT_INDEX]
            if (price != null && qty != null && amount != null) {
                total++
                val diff = abs(amount - price * abs(qty))
                val tol = max(template.reconcile.absTolerance, template.reconcile.relTolerance * abs(amount))
                if (diff <= tol) {
                    reconciled++
                }
            }
        }
        if (total > 0) {
            score += ((reconciled - (total - reconciled)).toDouble() / total) * 6
        }
        return score
    }

    // ------------------------------------------------------------------
    // 字段级清洗与赋值
    // ------------------------------------------------------------------

    private fun newRecord() = RecordFields()

    /** 去状态标签 / 前导字段标签 / 零宽字符；保留其余原文 */
    fun cleanFieldText(raw: String, template: ListTemplate): String {
        var s = WS_RUN.replace(TemplateRegistry.toHalfWidth(raw), " ").trim()
        if (s.isEmpty()) {
            return ""
        }
        for (w in template.statusWords) {
            if (s == w) {
                return ""
            }
        }
        for (col in template.columns) {
            for (alias in col.aliases) {
                if (s == alias) {
                    return ""
                }
                if (s.startsWith("$alias:")) {
                    s = s.substring(alias.length + 1).trim()
                }
            }
        }
        return s
    }

    /** 剥离买卖方向词（买词优先于卖词，长词优先于短词），返回剩余文本与首个方向 */
    fun stripDirectionWords(raw: String, template: ListTemplate): Stripped {
        val buys = template.direction.buy.sortedByDescending { it.length }
        val sells = template.direction.sell.sortedByDescending { it.length }
        var text = raw
        var direction = ""
        for (w in buys) {
            if (text.contains(w)) {
                if (direction.isEmpty()) {
                    direction = "BUY"
                }
                text = text.replace(w, " ")
            }
        }
        for (w in sells) {
            if (text.contains(w)) {
                if (direction.isEmpty()) {
                    direction = "SELL"
                }
                text = text.replace(w, " ")
            }
        }
        if (direction.isEmpty()) {
            return Stripped(raw, "")
        }
        return Stripped(WS_RUN.replace(text, " ").trim(), direction)
    }

    /** 名称与编码粘连（「中国平安601318」/「601318中国平安」/「SH600519 贵州茅台」）拆分 */
    fun splitNameCode(text: String, template: ListTemplate): NameCode {
        val none = NameCode(text, "")
        NAME_CODE_PREFIX.matchEntire(text)?.let { pref ->
            return NameCode(pref.groupValues[2].trim(), pref.groupValues[1])
        }
        val m = NAME_CODE.matchEntire(text) ?: return none
        val digits = m.groupValues[2]
        if (!isCodeText(digits, template)) {
            return none
        }
        val head = m.groupValues[1].trim()
        val tail = m.groupValues[3].trim()
        if (head.isNotEmpty() && tail.isEmpty()) {
            return NameCode(head, digits)
        }
        if (head.isEmpty() && tail.isNotEmpty()) {
            return NameCode(tail, digits)
        }
        return none
    }

    /** 编码形态：3~6 位纯数字 */
    fun isCodeText(s: String, template: ListTemplate): Boolean {
        val t = THOUSANDS_SEP.replace(WS_RUN.replace(s, ""), "")
        if (!DIGITS_ONLY.matches(t)) {
            return false
        }
        return t.length >= template.code.minLength && t.length <= template.code.maxLength
    }

    fun isNumeric(s: String): Boolean = parseNumber(s) != null

    /** 数字内空格归一（「30 4」→「304」，先于校验） */
    fun collapseDigitSpaces(s: String): String {
        var t = s
        for (i in 0 until 8) {
            val next = DIGIT_SPACE.replace(t, "$1$2")
            if (next == t) {
                break
            }
            t = next
        }
        return t
    }

    /** 金额 / 价格 / 数量解析：货币符号、「元」「股」、千分位、数字内空格、括号负数 */
    fun parseNumber(s: String): Double? {
        var body = normalizeNumericText(s)
        if (body.isEmpty()) {
            return null
        }
        var negative = false
        if (body.length > 2 && body.startsWith("(") && body.endsWith(")")) {
            negative = true
            body = body.substring(1, body.length - 1)
        }
        if (body.length > 1 && (body[0] == '-' || body[0] == '−' || body[0] == '－')) {
            negative = true
            body = body.substring(1)
        } else if (body.length > 1 && body[0] == '+') {
            body = body.substring(1)
        }
        if (!NUMBER_BODY.matches(body)) {
            return null
        }
        val n = body.toDoubleOrNull() ?: return null
        if (n.isInfinite() || n.isNaN()) {
            return null
        }
        return if (negative) -n else n
    }

    /** 数值文本规范化（去货币/单位/千分位/数字内空格），保留原文精度 */
    fun normalizeNumericText(s: String): String {
        var t = TemplateRegistry.toHalfWidth(s)
        t = CURRENCY_UNIT.replace(t, "").replace(",", "")
        t = collapseDigitSpaces(t).trim()
        return t
    }

    private fun assignField(rec: RecordFields, field: String, text: String, template: ListTemplate, opt: TemplateOptions, conf: Double, colorRole: String) {
        val stripped = stripDirectionWords(text, template)
        val s = stripped.text
        if (stripped.direction.isNotEmpty() && rec.direction.isEmpty()) {
            rec.direction = stripped.direction
        }
        if (colorRole.isNotEmpty() && rec.colorRole.isEmpty()) {
            rec.colorRole = colorRole
        }
        rec.conf = min(rec.conf, conf)
        if (field == "datetime") {
            if (DateTimeParser.isTimeOnly(s)) {
                DateTimeParser.parseTimeOnly(s)?.let { rec.timeOnly = it }
                return
            }
            val dt = DateTimeParser.parse(s, opt.referenceYear, opt.referenceMonth, opt.referenceDay)
            if (dt != null) {
                if (dt.hasTime) {
                    rec.dateTime = dt
                } else if (rec.dateOnly == null) {
                    rec.dateOnly = dt
                }
            }
            return
        }
        if (s.isEmpty() || field == "ignore" || field == "status" || field == "direction") {
            return
        }
        when (field) {
            "name" -> if (rec.name.isEmpty()) {
                rec.name = s
            }
            "code" -> {
                if (rec.code.isNotEmpty()) {
                    return
                }
                val compact = collapseDigitSpaces(s).uppercase()
                val digits = EXCH_SUFFIX.replace(EXCH_PREFIX.replace(compact, ""), "")
                rec.code = if (DIGITS_ONLY.matches(digits)) digits else s
            }
            "price", "qty", "amount", "netAmount" -> {
                // 规范化后必须是合法数值，否则保留清洗后的原文（规则 3：不静默改数）
                val norm = normalizeNumericText(s)
                val value = if (parseNumber(norm) != null) norm else s
                when (field) {
                    "price" -> if (rec.price.isEmpty()) {
                        rec.price = value
                    }
                    "qty" -> if (rec.qty.isEmpty()) {
                        rec.qty = value
                    }
                    "amount" -> if (rec.amount.isEmpty()) {
                        rec.amount = value
                        rec.amountFromNet = false
                    }
                    "netAmount" -> if (rec.amount.isEmpty()) {
                        rec.amount = value
                        rec.amountFromNet = true
                    }
                }
            }
        }
    }

    private fun mergeInto(prev: RecordFields, rec: RecordFields) {
        if (prev.name.isEmpty()) {
            prev.name = rec.name
        }
        if (prev.code.isEmpty()) {
            prev.code = rec.code
        }
        if (prev.price.isEmpty()) {
            prev.price = rec.price
        }
        if (prev.qty.isEmpty()) {
            prev.qty = rec.qty
        }
        if (prev.amount.isEmpty()) {
            prev.amount = rec.amount
            prev.amountFromNet = rec.amountFromNet
        }
        if (prev.direction.isEmpty()) {
            prev.direction = rec.direction
        }
        if (prev.colorRole.isEmpty()) {
            prev.colorRole = rec.colorRole
        }
        if (rec.dateTime != null && (prev.dateTime == null || rec.dateTime!!.hasTime)) {
            prev.dateTime = rec.dateTime
        }
        if (rec.timeOnly != null && prev.timeOnly == null) {
            prev.timeOnly = rec.timeOnly
        }
        if (rec.dateOnly != null && prev.dateOnly == null) {
            prev.dateOnly = rec.dateOnly
        }
        prev.conf = min(prev.conf, rec.conf)
    }

    /** 是否构成一条成交记录：有名称或编码，且有成交额或（价格与数量） */
    fun isRecordLike(rec: RecordFields): Boolean {
        val hasIdentity = rec.name.isNotEmpty() || rec.code.isNotEmpty()
        val hasNumbers = rec.amount.isNotEmpty() || (rec.price.isNotEmpty() && rec.qty.isNotEmpty())
        return hasIdentity && hasNumbers
    }

    /** 结构特征明显的记录：有证券编码、或带方向词、或价格/数量/成交额三项齐全 */
    fun isStrongRecord(rec: RecordFields): Boolean {
        if (rec.code.isNotEmpty() || rec.direction.isNotEmpty()) {
            return true
        }
        return rec.price.isNotEmpty() && rec.qty.isNotEmpty() && rec.amount.isNotEmpty()
    }

    fun hasTradeTimeEvidence(records: List<RecordFields>): Boolean {
        val withTime = records.count { it.dateTime != null }
        val withDirection = records.count { it.direction.isNotEmpty() }
        return withDirection > 0 || withTime * 2 >= records.size
    }

    /** 组装最终日期时间、方向与复核说明 */
    private fun finalize(records: List<RecordFields>, template: ListTemplate, opt: TemplateOptions): List<RecordFields> {
        for (rec in records) {
            if (rec.dateTime == null && rec.timeOnly != null && rec.dateOnly != null) {
                rec.dateTime = DateTimeParser.combine(rec.dateOnly!!, rec.timeOnly!!)
            } else if (rec.dateTime != null && !rec.dateTime!!.hasTime && rec.timeOnly != null) {
                rec.dateTime = DateTimeParser.combine(rec.dateTime!!, rec.timeOnly!!)
            } else if (rec.dateTime == null && rec.timeOnly == null && rec.dateOnly != null) {
                rec.dateTime = rec.dateOnly
            }
            if (rec.direction.isEmpty() && rec.colorRole.isNotEmpty()) {
                rec.direction = directionForColor(rec.colorRole, template)
            }
            if (rec.direction.isEmpty()) {
                val q = parseNumber(rec.qty)
                if (q != null && q < 0) {
                    rec.direction = "SELL"
                    rec.qty = LEADING_SIGN.replace(normalizeNumericText(rec.qty), "")
                }
            }
            val price = parseNumber(rec.price)
            val qty = parseNumber(rec.qty)
            val amount = parseNumber(rec.amount)
            if (rec.price.isNotEmpty() && price == null) {
                rec.notes.add("价格「${rec.price}」不是合法数值")
                rec.blocking = true
            }
            if (rec.qty.isNotEmpty() && qty == null) {
                rec.notes.add("数量「${rec.qty}」不是合法数值")
                rec.blocking = true
            }
            if (rec.amount.isNotEmpty() && amount == null) {
                rec.notes.add("成交额「${rec.amount}」不是合法数值")
                rec.blocking = true
            }
            if ((rec.price.isNotEmpty() && rec.qty.isEmpty()) || (rec.qty.isNotEmpty() && rec.price.isEmpty())) {
                rec.notes.add("价格/数量配对失败")
                rec.blocking = true
            }
            if (price != null && qty != null && amount != null) {
                val expected = price * abs(qty)
                val diff = abs(amount - expected)
                val rel = if (rec.amountFromNet) template.reconcile.netRelTolerance else template.reconcile.relTolerance
                val tol = max(template.reconcile.absTolerance, rel * abs(amount))
                if (diff > tol) {
                    rec.mismatch = true
                    rec.notes.add("成交额对账不符：${rec.amount} ≠ ${rec.price}×${absText(rec.qty)}（差 ${roundText(diff)}）")
                }
            }
            if (rec.direction.isEmpty()) {
                rec.notes.add("无法判定买卖方向，数量未带符号")
                rec.blocking = true
            }
            if (rec.code.isNotEmpty()) {
                val digits = rec.code.replace(Regex("\\D"), "")
                if (digits.length < opt.codeLength) {
                    rec.notes.add("证券编码仅 ${digits.length} 位（当前口径 ${opt.codeLength} 位），请确认 A 股/港股口径")
                    rec.blocking = true
                }
            }
            if (rec.dateTime != null && rec.dateTime!!.yearInferred) {
                rec.notes.add("成交日期缺年份，已按参考时间推断为 ${rec.dateTime!!.year} 年")
            }
            if (rec.dateTime == null) {
                rec.notes.add("缺少成交日期")
                rec.blocking = true
            }
            if (rec.conf < 0.75) {
                rec.notes.add("OCR 置信度较低")
                rec.blocking = true
            }
        }
        return records
    }

    private val LEADING_SIGN_ANY = Regex("^[-−－+]")

    /** 数量绝对值文本：去掉前导符号与括号 */
    fun absText(qty: String): String {
        val stripped = LEADING_SIGN_ANY.replace(normalizeNumericText(qty), "")
        return PAREN_NEGATIVE.replace(stripped, "$1")
    }

    fun directionForColor(role: String, template: ListTemplate): String = template.colorRoles.firstOrNull { it.role == role }?.direction ?: ""

    fun reviewState(rec: RecordFields): String {
        if (rec.duplicate) {
            return ReviewState.DUPLICATE
        }
        if (rec.mismatch) {
            return ReviewState.MISMATCH
        }
        if (rec.blocking) {
            return ReviewState.PENDING
        }
        if (rec.dateTime != null && rec.dateTime!!.yearInferred) {
            return ReviewState.INFERRED
        }
        return ReviewState.OK
    }

    /** 同一截图内重复记录（去重键：日期时间 / 编码 / 价格 / 数量 / 成交额）→ 标记 duplicate */
    fun markDuplicates(records: List<RecordFields>, template: ListTemplate): Int {
        val seen = mutableListOf<String>()
        var dup = 0
        for (rec in records) {
            val key = template.dedup.fields.joinToString("|") { fieldKey(rec, it) }
            val idx = seen.indexOf(key)
            if (idx >= 0) {
                dup++
                rec.duplicate = true
                rec.notes.add("与第 ${idx + 1} 条记录重复，去重跳过")
            } else {
                seen.add(key)
            }
        }
        return dup
    }

    private fun fieldKey(rec: RecordFields, field: String): String = when (field) {
        "datetime" -> rec.dateTime?.text ?: ""
        "code" -> rec.code
        "price" -> rec.price
        "qty" -> rec.qty
        "amount" -> rec.amount
        "name" -> rec.name
        else -> ""
    }

    // ------------------------------------------------------------------
    // 网格组装
    // ------------------------------------------------------------------

    private fun buildGrid(records: List<RecordFields>, template: ListTemplate, opt: TemplateOptions, conflicts: List<FieldConflict>, warnings: List<String>): TableGrid {
        val fields = template.output.fields.toMutableList()
        if (opt.directionColumn) {
            fields.add("direction")
        }
        val colCount = fields.size
        val cells = mutableListOf<TableCell>()
        val columnKinds = mutableListOf<String>()
        for (c in 0 until colCount) {
            cells.add(TableCell(0, c, 1, 1, if (fields[c] == "direction") "方向" else template.output.header[c], 1.0, false))
            columnKinds.add(kindOf(fields[c]))
        }
        for (r in records.indices) {
            val rec = records[r]
            val st = reviewState(rec)
            val low = st == ReviewState.PENDING || st == ReviewState.MISMATCH
            for (c in 0 until colCount) {
                cells.add(
                    TableCell(
                        row = r + 1, col = c, rowSpan = 1, colSpan = 1, text = outputText(rec, fields[c]), conf = rec.conf, lowConfidence = low,
                        review = st, reviewNote = if (c == 0) rec.notes.joinToString("；") else "", direction = rec.direction
                    )
                )
            }
        }
        return TableGrid(
            rowCount = records.size + 1, colCount = colCount, cells = cells, hasHeader = true, title = "", mode = TableMode.TEMPLATE,
            warnings = warnings.toMutableList(), templateId = template.id, columnKinds = columnKinds, conflicts = conflicts.toMutableList()
        )
    }

    fun kindOf(field: String): String = when (field) {
        "datetime" -> "datetime"
        "code" -> "code"
        "price", "qty", "amount" -> "number"
        else -> "text"
    }

    fun outputText(rec: RecordFields, field: String): String = when (field) {
        "datetime" -> rec.dateTime?.text ?: ""
        "name" -> rec.name
        "code" -> rec.code
        "price" -> rec.price
        "qty" -> signedQty(rec)
        "amount" -> rec.amount
        "direction" -> if (rec.direction == "BUY") "买入" else if (rec.direction == "SELL") "卖出" else ""
        else -> ""
    }

    /** 数量带符号：卖出为负 */
    private fun signedQty(rec: RecordFields): String {
        if (rec.qty.isEmpty()) {
            return ""
        }
        return if (rec.direction == "SELL") "-${absText(rec.qty)}" else absText(rec.qty)
    }

    fun fieldLabel(field: String): String = when (field) {
        "datetime" -> "成交日期"
        "code" -> "证券编码"
        "name" -> "证券名称"
        "price" -> "价格"
        "qty" -> "数量"
        "amount" -> "成交额"
        "netAmount" -> "发生金额"
        "direction" -> "方向"
        else -> field
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private fun joinFieldTexts(texts: List<String>): String {
        var out = ""
        for (t in texts) {
            if (t.isEmpty()) {
                continue
            }
            if (out.isEmpty()) {
                out = t
                continue
            }
            val numericJoin = Regex("^[\\d,.]+$").matches(out) && Regex("^[\\d,.]+$").matches(t)
            out += (if (numericJoin) "" else " ") + t
        }
        return out.trim()
    }

    private fun roundText(n: Double): String {
        val r = Math.round(n * 100).toDouble() / 100
        return if (r == floor(r) && abs(r) < 1e15) r.toLong().toString() else r.toString()
    }

    private fun minOf(values: List<Double>): Double = values.fold(1.0) { m, v -> min(m, v) }

    private fun firstNonEmpty(values: List<String>): String = values.firstOrNull { it.isNotEmpty() } ?: ""

    private fun medianHeight(lines: List<TextLine>): Double {
        val hs = lines.flatMap { ln -> ln.items.map { max(1.0, it.box.y1 - it.box.y0) } }
        return Geom.median(hs)
    }
}
