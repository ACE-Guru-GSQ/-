package com.oitx.tableconverter.history

import com.oitx.tableconverter.core.history.HistoryCodec
import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.core.model.TableGrid
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 本地历史存储（应用私有目录，无任何权限）：
 *   filesDir/history/<taskId>/meta.json, table.json, thumbs/<n>.png, sources/<n>.img
 *   filesDir/history/index.json
 *   filesDir/export/ 内的 .xlsx 文件
 * 任务目录自包含；ID 必须为 UUID（防路径穿越）；JSON 读写一律经 HistoryCodec 校验修复。
 * 构造函数注入根目录，便于 JVM 单元测试。
 */
class HistoryStore(private val filesDir: File) {

    val historyDir: File get() = File(filesDir, "history")
    val exportDir: File get() = File(filesDir, "export")

    private fun taskDir(id: String): File? =
        if (HistoryCodec.isValidTaskId(id)) File(historyDir, id) else null

    private fun mustTaskDir(id: String): File = taskDir(id) ?: throw IllegalArgumentException("非法的任务 ID")

    private fun ensureDir(dir: File) {
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) throw IOException("创建目录失败：$dir")
    }

    // ---------- 索引 ----------

    private fun readText(file: File): String? = try {
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (e: IOException) {
        null
    }

    private fun writeText(file: File, text: String) {
        file.parentFile?.let { ensureDir(it) }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            // 个别文件系统不支持覆盖重命名：退化为直接写入
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun loadIndex(): List<HistoryTaskMeta> {
        val text = readText(File(historyDir, "index.json")) ?: return emptyList()
        return HistoryCodec.parseIndex(text)
    }

    private fun saveIndex(list: List<HistoryTaskMeta>) {
        ensureDir(historyDir)
        writeText(File(historyDir, "index.json"), HistoryCodec.serializeIndex(list))
    }

    // ---------- 任务（两阶段） ----------

    fun beginTask(): String {
        val id = UUID.randomUUID().toString()
        ensureDir(File(historyDir, id))
        return id
    }

    fun completeTask(
        id: String,
        names: List<String>,
        grids: List<TableGrid>,
        degraded: List<Boolean>,
        sourcePaths: List<String>,
        thumbPaths: List<String>,
        warnings: List<String>
    ) {
        val dir = mustTaskDir(id)
        ensureDir(dir)
        val meta = HistoryTaskMeta(
            id = id,
            name = names.firstOrNull()?.takeIf { it.isNotEmpty() } ?: "未命名任务",
            createdAt = System.currentTimeMillis(),
            imageCount = names.size,
            sheetCount = grids.size,
            hasXlsx = false
        )
        val payload = HistoryPayload(
            meta = meta,
            grids = grids.toMutableList(),
            names = names.toMutableList(),
            degraded = degraded.toMutableList(),
            sourcePaths = sourcePaths.toMutableList(),
            thumbPaths = thumbPaths.toMutableList(),
            warnings = warnings.toMutableList()
        )
        writeText(File(dir, "meta.json"), metaToJson(meta).toString())
        writeText(File(dir, "table.json"), HistoryCodec.serialize(payload))
        val index = loadIndex().toMutableList()
        index.add(0, meta)
        saveIndex(index)
    }

    fun discardTask(id: String) {
        taskDir(id)?.deleteRecursively()
    }

    fun listTasks(): List<HistoryTaskMeta> = loadIndex()

    fun loadTask(id: String): HistoryPayload? {
        val dir = taskDir(id) ?: return null
        val text = readText(File(dir, "table.json")) ?: return null
        return HistoryCodec.deserialize(text)
    }

    fun updateTask(payload: HistoryPayload) {
        val dir = mustTaskDir(payload.meta.id)
        ensureDir(dir)
        payload.meta.sheetCount = payload.grids.size
        writeText(File(dir, "table.json"), HistoryCodec.serialize(payload))
        writeText(File(dir, "meta.json"), metaToJson(payload.meta).toString())
        val index = loadIndex().toMutableList()
        val idx = index.indexOfFirst { it.id == payload.meta.id }
        if (idx >= 0) index[idx] = payload.meta else index.add(0, payload.meta)
        saveIndex(index)
    }

    fun deleteTask(id: String) {
        val dir = taskDir(id) ?: return
        dir.deleteRecursively()
        saveIndex(loadIndex().filter { it.id != id })
    }

    fun clearAll() {
        historyDir.deleteRecursively()
        ensureDir(historyDir)
        saveIndex(emptyList())
    }

    /** 删除全部原图副本以释放空间（保留表格与缩略图） */
    fun clearSources(): Int {
        var cleared = 0
        for (meta in loadIndex()) {
            val payload = loadTask(meta.id) ?: continue
            if (payload.sourcePaths.any { it.isNotEmpty() }) {
                for (i in payload.sourcePaths.indices) payload.sourcePaths[i] = ""
                cleared++
            }
            updateTask(payload)
            taskDir(meta.id)?.let { File(it, "sources").deleteRecursively() }
        }
        return cleared
    }

    /**
     * 启动时整理：索引损坏/缺失时以各目录 meta.json 重建；仅删除既不在可读索引中、又无有效数据的残留目录。
     * 返回删除的残留目录数。
     */
    fun sweepOrphans(): Int {
        if (!historyDir.isDirectory) return 0
        val names = historyDir.list()?.toList() ?: return 0
        val indexText = readText(File(historyDir, "index.json"))
        val indexList = if (indexText == null) emptyList() else HistoryCodec.parseIndex(indexText)
        val known = indexList.map { it.id }.toMutableSet()
        var removed = 0
        val merged = indexList.toMutableList()
        for (name in names) {
            if (!HistoryCodec.isValidTaskId(name) || name in known) continue
            val meta = readMeta(name)
            if (meta != null) {
                merged.add(meta)
                known.add(name)
            } else if (File(historyDir, name).deleteRecursively()) {
                removed++
            }
        }
        if (indexText == null || merged.size != indexList.size) {
            merged.sortByDescending { it.createdAt }
            saveIndex(merged)
        }
        return removed
    }

    private fun readMeta(id: String): HistoryTaskMeta? {
        val dir = taskDir(id) ?: return null
        if (!File(dir, "table.json").isFile) return null
        val text = readText(File(dir, "meta.json")) ?: return null
        return try {
            metaFromJson(JSONObject(text), id)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- 缩略图 / 原图 / 导出副本 ----------

    fun thumbFile(taskId: String, index: Int): File {
        val dir = File(mustTaskDir(taskId), "thumbs")
        ensureDir(dir)
        return File(dir, "$index.png")
    }

    fun sourceFile(taskId: String, index: Int): File {
        val dir = File(mustTaskDir(taskId), "sources")
        ensureDir(dir)
        return File(dir, "$index.img")
    }

    fun saveExportCopy(taskId: String, fileName: String, bytes: ByteArray): File {
        require(fileName.endsWith(".xlsx") && !fileName.contains('/') && !fileName.contains('\\')) { "非法文件名" }
        ensureDir(exportDir)
        val file = File(exportDir, fileName)
        file.writeBytes(bytes)
        val index = loadIndex().toMutableList()
        for (i in index.indices) if (index[i].id == taskId) index[i].hasXlsx = true
        saveIndex(index)
        return file
    }

    fun listExportFiles(): List<String> =
        exportDir.list()?.filter { it.endsWith(".xlsx") }?.sorted() ?: emptyList()

    fun exportFile(fileName: String): File {
        require(fileName.endsWith(".xlsx") && !fileName.contains('/') && !fileName.contains('\\')) { "非法文件名" }
        return File(exportDir, fileName)
    }

    fun deleteExportFile(fileName: String) {
        if (fileName.contains('/') || fileName.contains('\\')) return
        exportFile(fileName).delete()
    }

    companion object {
        fun metaToJson(m: HistoryTaskMeta): JSONObject = JSONObject()
            .put("id", m.id).put("name", m.name).put("createdAt", m.createdAt)
            .put("imageCount", m.imageCount).put("sheetCount", m.sheetCount).put("hasXlsx", m.hasXlsx)

        fun metaFromJson(o: JSONObject, expectedId: String? = null): HistoryTaskMeta? {
            val id = o.optString("id", "")
            if (!HistoryCodec.isValidTaskId(id)) return null
            if (expectedId != null && expectedId != id) return null
            return HistoryTaskMeta(
                id = id,
                name = o.optString("name", "未命名任务"),
                createdAt = o.optLong("createdAt", 0L),
                imageCount = o.optInt("imageCount", 0),
                sheetCount = o.optInt("sheetCount", 0),
                hasXlsx = o.optBoolean("hasXlsx", false)
            )
        }

        fun metasToJson(list: List<HistoryTaskMeta>): JSONArray = JSONArray().also { a -> list.forEach { a.put(metaToJson(it)) } }
    }
}
