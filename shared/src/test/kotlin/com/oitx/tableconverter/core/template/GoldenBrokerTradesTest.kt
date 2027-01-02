package com.oitx.tableconverter.core.template

import com.oitx.tableconverter.core.model.TextItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 券商成交 golden 集对拍（Kotlin 侧）：与 tests/unit/GoldenBroker.test.ts 读取同一批夹具
 * （tests/golden/broker_trades 目录下的 *.json），输出行 / 复核状态 / 方向 / 列冲突必须与 expected 完全一致，
 * 以保证 TS 与 Kotlin 双核心行为一致。夹具目录由系统属性 oitx.goldenDir 指定（Gradle 配置为仓库内目录）。
 */
class GoldenBrokerTradesTest {
    private val template = ListTemplate.builtin()
    private val dir = File(System.getProperty("oitx.goldenDir") ?: "tests/golden/broker_trades")

    private fun item(o: JSONObject): TextItem {
        val b = o.getJSONArray("box")
        val role = o.optString("colorRole", "")
        return TextItem(o.getString("text"), com.oitx.tableconverter.core.model.Box(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3)), o.optDouble("conf", 1.0), role)
    }

    private fun options(o: JSONObject): TemplateOptions {
        val chosen = mutableListOf<TemplateChoice>()
        o.optJSONArray("chosen")?.let { arr -> for (i in 0 until arr.length()) { val c = arr.getJSONObject(i); chosen.add(TemplateChoice(c.getString("field"), c.getString("header"))) } }
        return TemplateOptions(o.getInt("codeLength"), o.getBoolean("directionColumn"), o.getInt("referenceYear"), o.getInt("referenceMonth"), o.getInt("referenceDay"), chosen)
    }

    private fun load(name: String): JSONObject = JSONObject(File(dir, "$name.json").readText(Charsets.UTF_8))

    @Test
    fun goldenSetHasAtLeastTenFixtures() {
        assertTrue(dir.listFiles { f -> f.name.endsWith(".json") }!!.size >= 10)
    }

    @Test
    fun everyFixtureMatchesExpectedOutput() {
        val files = dir.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        val mismatches = mutableListOf<String>()
        for (f in files) {
            val fixture = JSONObject(f.readText(Charsets.UTF_8))
            val items = JSONArray(fixture.getJSONArray("items").toString()).let { arr -> (0 until arr.length()).map { item(arr.getJSONObject(it)) } }
            val res = ListLayoutParser.parse(items, template, options(fixture.getJSONObject("options")))
            val expected = fixture.getJSONObject("expected")
            if (res.matched != expected.getBoolean("matched")) {
                mismatches.add("${f.name}: matched ${res.matched} != ${expected.getBoolean("matched")} (${res.reason})")
                continue
            }
            if (!res.matched) {
                continue
            }
            val grid = res.grid!!
            if (res.preset != expected.getString("preset")) {
                mismatches.add("${f.name}: preset ${res.preset} != ${expected.getString("preset")}")
            }
            val expConflicts = expected.getJSONArray("conflicts")
            if (grid.conflicts.size != expConflicts.length()) {
                mismatches.add("${f.name}: conflicts ${grid.conflicts} != $expConflicts")
            }
            val expRows = expected.getJSONArray("rows")
            val actualRows = grid.rowCount - 1
            if (actualRows != expRows.length()) {
                mismatches.add("${f.name}: rows $actualRows != ${expRows.length()}")
                continue
            }
            for (r in 1 until grid.rowCount) {
                val exp = expRows.getJSONObject(r - 1)
                val expCells = exp.getJSONArray("cells")
                val cells = (0 until grid.colCount).map { c -> grid.cells.firstOrNull { it.row == r && it.col == c }?.text ?: "" }
                for (c in cells.indices) {
                    if (cells[c] != expCells.getString(c)) {
                        mismatches.add("${f.name}: row $r col $c '${cells[c]}' != '${expCells.getString(c)}'")
                    }
                }
                val first = grid.cells.first { it.row == r && it.col == 0 }
                if (first.review != exp.getString("review")) {
                    mismatches.add("${f.name}: row $r review ${first.review} != ${exp.getString("review")}")
                }
                if (first.direction != exp.getString("direction")) {
                    mismatches.add("${f.name}: row $r direction ${first.direction} != ${exp.getString("direction")}")
                }
            }
        }
        assertTrue("golden 不一致:\n" + mismatches.joinToString("\n"), mismatches.isEmpty())
    }

    @Test
    fun templateResourceMatchesArkTsAsset() {
        val repo = File(System.getProperty("oitx.goldenDir") ?: "tests/golden/broker_trades").parentFile.parentFile.parentFile
        val asset = File(repo, "entry/src/main/ets/core/template/assets/broker_trades_v1.json")
        val resource = File(repo, "shared/src/main/resources/templates/broker_trades_v1.json")
        assertTrue("缺少 ArkTS 模板资产 $asset", asset.exists())
        assertEquals("Kotlin 资源必须与 ArkTS 模板资产逐字节一致", asset.readText(Charsets.UTF_8), resource.readText(Charsets.UTF_8))
        val loaded = ListTemplate.fromJson(asset.readText(Charsets.UTF_8))
        assertEquals("broker_trades_v1", loaded.id)
        assertEquals(6, loaded.output.header.size)
        assertEquals("同花顺", loaded.presets[0].name)
    }
}
