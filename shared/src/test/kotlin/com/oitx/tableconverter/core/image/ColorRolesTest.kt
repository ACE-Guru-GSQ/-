package com.oitx.tableconverter.core.image

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.TextItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** 文本颜色角色采样（Kotlin）：与 TS 用例一致 */
class ColorRolesTest {
    @Test
    fun classifyAndDominant() {
        assertEquals("red", ColorRoles.classify(220, 40, 40))
        assertEquals("blue", ColorRoles.classify(30, 60, 220))
        assertEquals("green", ColorRoles.classify(30, 160, 60))
        assertEquals("", ColorRoles.classify(30, 30, 30))
        assertEquals("", ColorRoles.classify(200, 200, 200))
        val w = 8
        val h = 8
        val rgba = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            if (x < 4) {
                rgba[i] = 220.toByte(); rgba[i + 1] = 40.toByte(); rgba[i + 2] = 40.toByte()
            } else {
                rgba[i] = 120.toByte(); rgba[i + 1] = 120.toByte(); rgba[i + 2] = 120.toByte()
            }
            rgba[i + 3] = 255.toByte()
        }
        assertEquals("red", ColorRoles.dominant(rgba, w, h, Box(0.0, 0.0, 4.0, 8.0)))
        assertEquals("", ColorRoles.dominant(rgba, w, h, Box(4.0, 0.0, 8.0, 8.0)))
        assertEquals("", ColorRoles.dominant(rgba, w, h, Box(0.0, 0.0, 0.0, 0.0)))
        val items = listOf(TextItem("a", Box(0.0, 0.0, 4.0, 8.0), 1.0), TextItem("b", Box(4.0, 0.0, 8.0, 8.0), 1.0))
        ColorRoles.apply(rgba, w, h, items)
        assertEquals("red", items[0].colorRole)
        assertEquals("", items[1].colorRole)
    }
}
