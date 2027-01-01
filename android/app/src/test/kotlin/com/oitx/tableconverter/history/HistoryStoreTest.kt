package com.oitx.tableconverter.history

import com.oitx.tableconverter.core.ocr.RecognitionLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 历史存储：两阶段任务、索引重建、路径穿越防护、删除与清理 */
class HistoryStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun grid() = RecognitionLogic.emptyGrid()

    @Test
    fun completeThenLoadRoundTrip() {
        val store = HistoryStore(tmp.newFolder())
        val id = store.beginTask()
        store.completeTask(id, listOf("a.jpg"), listOf(grid()), listOf(false), listOf(""), listOf(""), listOf("w"))
        val p = store.loadTask(id)
        assertNotNull(p)
        assertEquals("a.jpg", p!!.meta.name)
        assertEquals(listOf("w"), p.warnings.toList())
        assertEquals(1, store.listTasks().size)
    }

    @Test
    fun invalidIdIsRejected() {
        val store = HistoryStore(tmp.newFolder())
        assertNull(store.loadTask("../../etc"))
        store.deleteTask("../../etc") // no-op, must not throw
        assertTrue(tmp.root.walkTopDown().none { it.name == "etc" })
    }

    @Test
    fun corruptIndexIsRebuiltFromMetaNotDeleted() {
        val store = HistoryStore(tmp.newFolder())
        val id = store.beginTask()
        store.completeTask(id, listOf("a.jpg"), listOf(grid()), listOf(false), listOf(""), listOf(""), listOf())
        File(store.historyDir, "index.json").writeText("") // 损坏：空文件
        assertEquals(0, store.listTasks().size)
        val removed = store.sweepOrphans()
        assertEquals(0, removed)
        assertEquals(1, store.listTasks().size)
        assertNotNull(store.loadTask(id))
    }

    @Test
    fun incompleteDirectoryIsSweptButIndexedTasksKept() {
        val store = HistoryStore(tmp.newFolder())
        val id = store.beginTask()
        store.completeTask(id, listOf("a.jpg"), listOf(grid()), listOf(false), listOf(""), listOf(""), listOf())
        val orphan = java.util.UUID.randomUUID().toString()
        File(store.historyDir, orphan).mkdirs()
        assertEquals(1, store.sweepOrphans())
        assertFalse(File(store.historyDir, orphan).exists())
        assertNotNull(store.loadTask(id))
    }

    @Test
    fun deleteAndClearSources() {
        val store = HistoryStore(tmp.newFolder())
        val id = store.beginTask()
        val src = store.sourceFile(id, 0)
        src.writeBytes(byteArrayOf(1, 2, 3))
        store.completeTask(id, listOf("a.jpg"), listOf(grid()), listOf(false), listOf(src.absolutePath), listOf(""), listOf())
        assertEquals(1, store.clearSources())
        assertEquals("", store.loadTask(id)!!.sourcePaths[0])
        assertFalse(src.exists())
        store.deleteTask(id)
        assertNull(store.loadTask(id))
        assertEquals(0, store.listTasks().size)
    }
}
