package com.oitx.tableconverter.core.template

import org.json.JSONArray
import org.json.JSONObject

/**
 * 识别模板类型（纯 Kotlin）。与 HarmonyOS core/template/TemplateTypes.ets 一致。
 *
 * 「券商历史成交」类截图不是文档表格，而是带固定语义字段的列表/卡片。
 * 模板以 JSON 资产形式随各端分发（classpath:templates/broker_trades_v1.json，与 ArkTS 常量逐字节一致）。
 */
data class TemplateColumn(
    /** 语义字段：datetime | name | code | price | qty | amount | netAmount | direction | status | ignore */
    val field: String,
    /** 表头别名（归一化后精确匹配） */
    val aliases: List<String>,
    /** 同义候选冲突时的优先级（大者优先；相同优先级视为列冲突） */
    val priority: Int,
    /** 输出单元格类型：text | number | datetime | code */
    val kind: String,
    val required: Boolean
)

data class TemplateDirectionWords(val buy: List<String>, val sell: List<String>)

data class TemplateColorRole(val role: String, val direction: String)

data class TemplatePreset(val name: String, val headers: List<String>, val note: String)

data class TemplateOutput(val header: List<String>, val fields: List<String>, val directionColumn: Boolean)

data class TemplateCodePolicy(val defaultLength: Int, val minLength: Int, val maxLength: Int)

data class TemplateReconcile(val absTolerance: Double, val relTolerance: Double, val netRelTolerance: Double)

data class TemplateDedup(val fields: List<String>)

data class ListTemplate(
    val id: String,
    val version: Int,
    val name: String,
    val description: String,
    val kind: String,
    val minSignals: Int,
    val columns: List<TemplateColumn>,
    val direction: TemplateDirectionWords,
    val colorRoles: List<TemplateColorRole>,
    val statusWords: List<String>,
    val dropRowPatterns: List<String>,
    val output: TemplateOutput,
    val code: TemplateCodePolicy,
    val reconcile: TemplateReconcile,
    val dedup: TemplateDedup,
    val presets: List<TemplatePreset>
) {
    companion object {
        const val RESOURCE = "/templates/broker_trades_v1.json"

        /** 从 JSON 文本解析模板（与 scripts/export_template_json.mjs 生成的资产格式一致） */
        fun fromJson(text: String): ListTemplate {
            val o = JSONObject(text)
            val columns = o.getJSONArray("columns").let { arr ->
                (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    TemplateColumn(c.getString("field"), c.strings("aliases"), c.getInt("priority"), c.getString("kind"), c.getBoolean("required"))
                }
            }
            val dir = o.getJSONObject("direction")
            val out = o.getJSONObject("output")
            val code = o.getJSONObject("code")
            val rec = o.getJSONObject("reconcile")
            return ListTemplate(
                id = o.getString("id"), version = o.getInt("version"), name = o.getString("name"), description = o.getString("description"),
                kind = o.getString("kind"), minSignals = o.getInt("minSignals"), columns = columns,
                direction = TemplateDirectionWords(dir.strings("buy"), dir.strings("sell")),
                colorRoles = o.getJSONArray("colorRoles").let { arr ->
                    (0 until arr.length()).map { i -> val c = arr.getJSONObject(i); TemplateColorRole(c.getString("role"), c.getString("direction")) }
                },
                statusWords = o.strings("statusWords"),
                dropRowPatterns = o.strings("dropRowPatterns"),
                output = TemplateOutput(out.strings("header"), out.strings("fields"), out.getBoolean("directionColumn")),
                code = TemplateCodePolicy(code.getInt("defaultLength"), code.getInt("minLength"), code.getInt("maxLength")),
                reconcile = TemplateReconcile(rec.getDouble("absTolerance"), rec.getDouble("relTolerance"), rec.getDouble("netRelTolerance")),
                dedup = TemplateDedup(o.getJSONObject("dedup").strings("fields")),
                presets = o.getJSONArray("presets").let { arr ->
                    (0 until arr.length()).map { i -> val p = arr.getJSONObject(i); TemplatePreset(p.getString("name"), p.strings("headers"), p.getString("note")) }
                }
            )
        }

        /** 从 classpath 资源加载内置模板 */
        fun builtin(): ListTemplate {
            val stream = ListTemplate::class.java.getResourceAsStream(RESOURCE)
                ?: throw IllegalStateException("缺少模板资源 $RESOURCE")
            return stream.use { fromJson(it.readBytes().toString(Charsets.UTF_8)) }
        }

        private fun JSONObject.strings(key: String): List<String> = getJSONArray(key).let { arr -> (0 until arr.length()).map { arr.getString(it) } }
        private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
    }
}

/** 模板解析选项（由设置页 / 设备层注入） */
data class TemplateOptions(
    /** 证券编码长度口径：默认 6 */
    var codeLength: Int,
    /** 是否输出方向列 */
    var directionColumn: Boolean,
    /** 缺年份时的参考日期；referenceYear 为 0 表示不推断 */
    var referenceYear: Int,
    var referenceMonth: Int,
    var referenceDay: Int,
    /** 用户为列冲突选定的表头文本 */
    var chosen: MutableList<TemplateChoice> = mutableListOf()
)

data class TemplateChoice(val field: String, val header: String)
