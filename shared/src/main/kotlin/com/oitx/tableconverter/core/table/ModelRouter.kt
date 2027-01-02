package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.GridLines

/** 版面类型 */
enum class TableKind { WIRED, LINELESS, LIST, UNKNOWN }

/** 结构模型登记项 */
data class StructureModelInfo(
    val id: String,
    /** 推理引擎族：slanet（PP-Structure 系列）/ unitable / geometric */
    val engine: String,
    /** 仓库内路径（未随包分发的候选为 ""） */
    val path: String,
    /** SHA256（随包分发模型必须登记；候选为 ""） */
    val sha256: String,
    val source: String,
    val note: String
)

/** 路由配置 */
class ModelRouterConfig(
    /** 有线表格使用的模型 id（必须在 available 中，否则回退几何算法） */
    var wiredModel: String = "slanet",
    /** 无线表格使用的模型 id */
    var linelessModel: String = "slanet",
    /** 当前运行环境实际可加载的模型 id */
    var available: MutableList<String> = mutableListOf("slanet"),
    /** 采用模型结果所需的最低置信度 */
    var minScore: Double = 0.9,
    /** 采用模型结果所需的最低「有文本单元格」占比 */
    var minTextCellRatio: Double = 0.34
)

/** 路由决策 */
data class RouteDecision(val kind: TableKind, val engine: String, val reason: String)

/**
 * 模型可插拔路由（纯 Kotlin）。与 HarmonyOS core/table/ModelRouter.ets 一致。
 * 只负责「分类 + 路由 + 门限」，不执行推理；推理结果未过门限时诚实回退几何算法。
 * 模型升级（SLANet → SLANet-plus / UniTable）属 M0 PoC，候选在此登记来源。
 */
object ModelRouter {
    const val GEOMETRIC = "geometric"

    val SLANET = StructureModelInfo(
        id = "slanet", engine = "slanet", path = "models/table/ch_ppstructure_mobile_v2_SLANet.onnx",
        sha256 = "ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3",
        source = "RapidAI/RapidTable v2.0.0（ModelScope RapidAI/RapidTable）", note = "TEDS 0.71654（TableStructureRec 基准口径）"
    )

    val CANDIDATES = listOf(
        StructureModelInfo("slanet-plus", "slanet", "", "", "RapidAI/RapidTable（slanet-plus.onnx，6.8M）", "TEDS 0.84481；未随包分发，M0 实测对象"),
        StructureModelInfo("unitable", "unitable", "", "", "RapidAI/RapidTable（unitable）", "TEDS 0.86200；未随包分发，M0 实测对象")
    )

    fun defaultConfig(): ModelRouterConfig = ModelRouterConfig()

    /** 版面分类：模板 → LIST；≥2 横线且 ≥2 竖线（非隐式）→ WIRED；其它 → LINELESS */
    fun classify(lines: GridLines, templateMatched: Boolean): TableKind {
        if (templateMatched) {
            return TableKind.LIST
        }
        if (!lines.implicit && lines.xs.size >= 2 && lines.ys.size >= 2) {
            return TableKind.WIRED
        }
        return TableKind.LINELESS
    }

    /** 路由：所需模型不可用 → geometric（诚实回退） */
    fun route(kind: TableKind, config: ModelRouterConfig): RouteDecision {
        return when (kind) {
            TableKind.LIST -> RouteDecision(kind, "template", "券商成交列表走模板分支，不使用文档表格模型")
            TableKind.WIRED -> pick(config.wiredModel, config, TableKind.WIRED, "有线表格")
            TableKind.LINELESS -> pick(config.linelessModel, config, TableKind.LINELESS, "无线表格")
            else -> RouteDecision(kind, GEOMETRIC, "版面未知，使用几何算法")
        }
    }

    private fun pick(modelId: String, config: ModelRouterConfig, kind: TableKind, label: String): RouteDecision {
        return if (modelId.isNotEmpty() && config.available.contains(modelId)) {
            RouteDecision(kind, modelId, "$label 使用模型 $modelId")
        } else {
            RouteDecision(kind, GEOMETRIC, "模型 $modelId 不可用，$label 回退几何算法")
        }
    }

    /** 模型结果采用门限（与 RapidTableEngine.accept 口径一致） */
    fun accept(score: Double, textCellRatio: Double, config: ModelRouterConfig): Boolean {
        return score.isFinite() && score >= config.minScore && textCellRatio >= config.minTextCellRatio
    }

    /** 登记表（随包分发 + 候选） */
    fun registry(): List<StructureModelInfo> = listOf(SLANET) + CANDIDATES
}
