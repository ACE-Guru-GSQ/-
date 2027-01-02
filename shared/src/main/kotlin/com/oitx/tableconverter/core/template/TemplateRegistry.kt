package com.oitx.tableconverter.core.template

import java.util.Calendar
import java.util.Date

/** 表头文本命中的模板列（可能一列别名命中多个语义字段） */
data class HeaderMatch(val field: String, val priority: Int, val kind: String, val alias: String)

/**
 * 模板注册表（纯 Kotlin）。与 HarmonyOS core/template/TemplateRegistry.ets 一致。
 *  - 维护可用的列表型识别模板（默认仅 broker_trades_v1，从 classpath 资源加载）
 *  - 表头文本归一化与别名匹配
 *  - 券商预设识别（按表头命中率）
 *  - 默认解析选项
 */
class TemplateRegistry {
    private val templates = mutableListOf<ListTemplate>()

    /** 默认注册表：内置券商成交模板 */
    fun register(template: ListTemplate) {
        for (i in templates.indices) {
            if (templates[i].id == template.id) {
                templates[i] = template
                return
            }
        }
        templates.add(template)
    }

    fun all(): List<ListTemplate> = templates.toList()

    fun get(id: String): ListTemplate? = templates.firstOrNull { it.id == id }

    fun matchAny(text: String): List<HeaderMatch> = templates.flatMap { matchHeader(text, it) }

    companion object {
        private val WS_RUN = Regex("\\s+")
        private val UNIT_SUFFIX = Regex("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]\\s*$")
        private val TRAILING_COLON = Regex("[：:]\\s*$")

        fun builtin(): TemplateRegistry = TemplateRegistry().apply { register(ListTemplate.builtin()) }

        /** 表头归一化：全角转半角、去空白、剥离计量单位后缀与尾部冒号，如「成交数量(股)」→「成交数量」 */
        fun normalizeHeader(text: String): String {
            var s = toHalfWidth(text)
            s = WS_RUN.replace(s, "")
            s = UNIT_SUFFIX.replace(s, "")
            s = TRAILING_COLON.replace(s, "")
            return s
        }

        /** 表头文本命中的全部模板列（别名精确匹配） */
        fun matchHeader(text: String, template: ListTemplate): List<HeaderMatch> {
            val key = normalizeHeader(text)
            val out = mutableListOf<HeaderMatch>()
            if (key.isEmpty()) {
                return out
            }
            for (col in template.columns) {
                for (alias in col.aliases) {
                    if (normalizeHeader(alias) == key) {
                        out.add(HeaderMatch(col.field, col.priority, col.kind, alias))
                        break
                    }
                }
            }
            return out
        }

        /** 表头命中率最高的券商预设（命中数 < 3 返回 ""） */
        fun presetFor(headerTexts: List<String>, template: ListTemplate): String {
            val keys = headerTexts.map { normalizeHeader(it) }
            var best = ""
            var bestHits = 0
            for (p in template.presets) {
                val hits = p.headers.count { keys.contains(normalizeHeader(it)) }
                if (hits > bestHits) {
                    bestHits = hits
                    best = p.name
                }
            }
            return if (bestHits >= 3) best else ""
        }

        /** 默认解析选项（参考时间取 now，编码口径取模板默认值） */
        fun defaultOptions(now: Date, template: ListTemplate): TemplateOptions {
            val cal = Calendar.getInstance()
            cal.time = now
            return TemplateOptions(
                codeLength = template.code.defaultLength,
                directionColumn = template.output.directionColumn,
                referenceYear = cal.get(Calendar.YEAR),
                referenceMonth = cal.get(Calendar.MONTH) + 1,
                referenceDay = cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        /** 同字段多候选时按优先级选列；最高优先级并列时返回 null（列冲突） */
        fun pickByPriority(matches: List<HeaderMatch>): HeaderMatch? {
            val best = matches.maxByOrNull { it.priority } ?: return null
            val tied = matches.count { it.priority == best.priority }
            return if (tied > 1) null else best
        }

        /** 全角 ASCII 区 → 半角，全角空格 → 空格，零宽字符丢弃（与 TS ValueParserLite.toHalfWidth 一致） */
        fun toHalfWidth(text: String): String {
            val out = StringBuilder(text.length)
            for (ch in text) {
                val code = ch.code
                when {
                    code in 0xFF01..0xFF5E -> out.append((code - 0xFEE0).toChar())
                    code == 0x3000 -> out.append(' ')
                    code == 0x200B || code == 0x200C || code == 0xFEFF -> Unit
                    else -> out.append(ch)
                }
            }
            return out.toString()
        }

        fun isCjk(ch: Char): Boolean {
            val code = ch.code
            return code in 0x2E80..0x9FFF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF
        }
    }
}
