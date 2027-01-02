package com.oitx.tableconverter.desktop.settings

import com.oitx.tableconverter.core.template.TemplateChoice
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 桌面端本机设置（%LOCALAPPDATA%\OfflineTableConverter\settings.json）：
 *   - 证券编码口径（默认 6 位）
 *   - 是否输出方向列
 *   - 列冲突的用户选定（按表头文字记忆，重新识别时生效）
 *   - 忽略区域（顶部 / 底部占页面高度的百分比，0 = 不忽略）
 *   - 导出时是否包含被判为重复的行（默认否）
 */
data class DesktopSettings(
    var codeLength: Int = 6,
    var directionColumn: Boolean = false,
    var chosen: MutableList<TemplateChoice> = mutableListOf(),
    var ignoreTopPct: Int = 0,
    var ignoreBottomPct: Int = 0,
    var includeDuplicateRows: Boolean = false
) {
    fun toJson(): String {
        val chosenArr = JSONArray()
        for (c in chosen) {
            chosenArr.put(JSONObject().put("field", c.field).put("header", c.header))
        }
        return JSONObject()
            .put("codeLength", codeLength)
            .put("directionColumn", directionColumn)
            .put("chosen", chosenArr)
            .put("ignoreTopPct", ignoreTopPct)
            .put("ignoreBottomPct", ignoreBottomPct)
            .put("includeDuplicateRows", includeDuplicateRows)
            .toString()
    }

    companion object {
        val DEFAULT = DesktopSettings()

        fun fromJson(text: String?): DesktopSettings {
            val s = DesktopSettings()
            if (text.isNullOrBlank()) return s
            val o = try {
                JSONObject(text)
            } catch (e: Exception) {
                return s
            }
            val cl = o.optInt("codeLength", DEFAULT.codeLength)
            s.codeLength = if (cl in 3..6) cl else DEFAULT.codeLength
            s.directionColumn = o.optBoolean("directionColumn", false)
            s.ignoreTopPct = o.optInt("ignoreTopPct", 0).coerceIn(0, 60)
            s.ignoreBottomPct = o.optInt("ignoreBottomPct", 0).coerceIn(0, 60)
            s.includeDuplicateRows = o.optBoolean("includeDuplicateRows", false)
            val arr = o.optJSONArray("chosen") ?: return s
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val field = c.optString("field", "")
                val header = c.optString("header", "")
                if (field.isNotEmpty() && header.isNotEmpty()) s.chosen.add(TemplateChoice(field, header))
            }
            return s
        }

        fun load(file: File): DesktopSettings = try {
            if (file.isFile) fromJson(file.readText(Charsets.UTF_8)) else DesktopSettings()
        } catch (e: Exception) {
            DesktopSettings()
        }

        fun save(file: File, settings: DesktopSettings) {
            file.parentFile?.mkdirs()
            file.writeText(settings.toJson(), Charsets.UTF_8)
        }
    }
}
