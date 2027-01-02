package com.oitx.tableconverter.desktop.history

import com.oitx.tableconverter.core.history.HistoryCodec
import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import org.json.JSONObject
import java.io.File

/**
 * 本机历史存储（全部数据保存在 %LOCALAPPDATA%\OfflineTableConverter\，不联网、不外传）：
 *   history/<taskId>/meta.json     任务元信息
 *   history/<taskId>/table.json    表格网格数据
 *   history/index.json             索引
 * 原图不复制：sourcePaths 记录导入时的绝对路径（文件被移动后"重新识别"不可用，表格数据不受影响）。
 * 编解码与校验复用 shared 的 HistoryCodec（与 Android / HarmonyOS 同一格式），ID 必须为 UUID，杜绝路径穿越。
 */
class DesktopHistoryStore(private val dataDir: File) {
    private val historyDir: File
        get() = File(dataDir, "history")

    fun list(): MutableList<HistoryTaskMeta> {
        val index = File(historyDir, "index.json")
        if (!index.isFile) return mutableListOf()
        return try {
            HistoryCodec.parseIndex(index.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    /** 保存（新建或覆盖）任务：写 meta.json / table.json 并更新索引 */
    fun save(payload: HistoryPayload) {
        val id = payload.meta.id
        require(HistoryCodec.isValidTaskId(id)) { "非法的任务 ID" }
        val dir = File(historyDir, id)
        dir.mkdirs()
        File(dir, "table.json").writeText(HistoryCodec.serialize(payload), Charsets.UTF_8)
        val m = payload.meta
        val meta = JSONObject()
            .put("id", m.id).put("name", m.name).put("createdAt", m.createdAt)
            .put("imageCount", m.imageCount).put("sheetCount", m.sheetCount).put("hasXlsx", m.hasXlsx)
        File(dir, "meta.json").writeText(meta.toString(), Charsets.UTF_8)
        val index = list().filter { it.id != id }.toMutableList()
        index.add(0, payload.meta)
        index.sortByDescending { it.createdAt }
        File(historyDir, "index.json").writeText(HistoryCodec.serializeIndex(index), Charsets.UTF_8)
    }

    fun load(id: String): HistoryPayload? {
        if (!HistoryCodec.isValidTaskId(id)) return null
        val f = File(File(historyDir, id), "table.json")
        if (!f.isFile) return null
        return try {
            HistoryCodec.deserialize(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    fun delete(id: String) {
        if (!HistoryCodec.isValidTaskId(id)) return
        File(historyDir, id).deleteRecursively()
        File(historyDir, "index.json").writeText(HistoryCodec.serializeIndex(list().filter { it.id != id }), Charsets.UTF_8)
    }

    /** 清除全部历史任务（表格数据与元信息），不触碰设置以外的任何目录 */
    fun clearAll() {
        historyDir.deleteRecursively()
        historyDir.mkdirs()
        File(historyDir, "index.json").writeText(HistoryCodec.serializeIndex(mutableListOf()), Charsets.UTF_8)
    }
}
