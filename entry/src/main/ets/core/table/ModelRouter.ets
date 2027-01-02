/**
 * 模型可插拔路由（纯 TypeScript，规格 §3.2）。
 *
 * 思路借鉴 RapidAI/TableStructureRec 的 table_cls：先判断页面是「有线表格 / 无线表格 / 列表卡片」，
 * 再把有线表格路由到对应的结构模型（wired_table_rec_v2 / SLANet 系列），无线表格路由到
 * lineless_table_rec 系列；券商成交列表始终走模板分支，不进入文档表格模型。
 *
 * 本模块只负责「分类 + 路由 + 门限」，不执行推理：
 *   - 端侧把可用的结构模型 id 列表与推理回调注入 ModelRouterConfig；
 *   - 推理结果必须通过 accept()（置信度 ≥ minScore 且有文本单元格占比 ≥ minTextCellRatio）才会被采用，
 *     否则诚实回退几何算法（RecognitionLogic）。
 *
 * 模型升级（SLANet → SLANet-plus / UniTable）属 M0 PoC：TEDS 实测前默认仍为 SLANet，
 * 候选项在此登记来源与 SHA256 占位，便于 consistency_check 与 THIRD_PARTY.md 对齐。
 */
import type { GridLines } from '../model/Types';

export type TableKind = 'wired' | 'lineless' | 'list' | 'unknown';

/** 结构模型登记项 */
export interface StructureModelInfo {
  id: string;
  /** 推理引擎族：slanet（PP-Structure 系列）/ unitable / geometric（无模型，几何算法） */
  engine: string;
  /** 仓库内路径（未随包分发的候选为 ''） */
  path: string;
  /** SHA256（随包分发模型必须登记；候选为 ''） */
  sha256: string;
  source: string;
  note: string;
}

export interface ModelRouterConfig {
  /** 有线表格使用的模型 id（必须在 available 中，否则回退几何算法） */
  wiredModel: string;
  /** 无线表格使用的模型 id */
  linelessModel: string;
  /** 当前运行环境实际可加载的模型 id */
  available: string[];
  /** 采用模型结果所需的最低置信度 */
  minScore: number;
  /** 采用模型结果所需的最低「有文本单元格」占比 */
  minTextCellRatio: number;
}

export interface RouteDecision {
  kind: TableKind;
  /** 实际使用的引擎/模型 id；'geometric' 表示不使用模型 */
  engine: string;
  reason: string;
}

export class ModelRouter {
  static readonly GEOMETRIC: string = 'geometric';

  /** 已随包分发：RapidTable SLANet（Android assets / Windows resources），SHA256 与官方登记值一致 */
  static readonly SLANET: StructureModelInfo = {
    id: 'slanet', engine: 'slanet', path: 'models/table/ch_ppstructure_mobile_v2_SLANet.onnx',
    sha256: 'ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3',
    source: 'RapidAI/RapidTable v2.0.0（ModelScope RapidAI/RapidTable）', note: 'TEDS 0.71654（TableStructureRec 基准口径）'
  };
  /** M0 PoC 候选：不随包分发，登记来源供实测后决定是否引入 */
  static readonly CANDIDATES: StructureModelInfo[] = [
    { id: 'slanet-plus', engine: 'slanet', path: '', sha256: '', source: 'RapidAI/RapidTable（slanet-plus.onnx，6.8M）', note: 'TEDS 0.84481；未随包分发，M0 实测对象' },
    { id: 'unitable', engine: 'unitable', path: '', sha256: '', source: 'RapidAI/RapidTable（unitable）', note: 'TEDS 0.86200；未随包分发，M0 实测对象' }
  ];

  static defaultConfig(): ModelRouterConfig {
    const c: ModelRouterConfig = {
      wiredModel: 'slanet',
      linelessModel: 'slanet',
      available: ['slanet'],
      minScore: 0.9,
      minTextCellRatio: 0.34
    };
    return c;
  }

  /**
   * 版面分类：
   *   templateMatched → list（券商成交列表 / 卡片）
   *   ≥2 条横线且 ≥2 条竖线（非隐式）→ wired
   *   其它 → lineless
   */
  static classify(lines: GridLines, templateMatched: boolean): TableKind {
    if (templateMatched) {
      return 'list';
    }
    const implicit = lines.implicit === true;
    if (!implicit && lines.xs.length >= 2 && lines.ys.length >= 2) {
      return 'wired';
    }
    return 'lineless';
  }

  /** 路由：所需模型不可用 → geometric（诚实回退） */
  static route(kind: TableKind, config: ModelRouterConfig): RouteDecision {
    if (kind === 'list') {
      const d: RouteDecision = { kind: kind, engine: 'template', reason: '券商成交列表走模板分支，不使用文档表格模型' };
      return d;
    }
    if (kind === 'wired') {
      return ModelRouter.pick(config.wiredModel, config, '有线表格');
    }
    if (kind === 'lineless') {
      return ModelRouter.pick(config.linelessModel, config, '无线表格');
    }
    const d: RouteDecision = { kind: kind, engine: ModelRouter.GEOMETRIC, reason: '版面未知，使用几何算法' };
    return d;
  }

  private static pick(modelId: string, config: ModelRouterConfig, label: string): RouteDecision {
    if (modelId.length > 0 && config.available.indexOf(modelId) >= 0) {
      const d: RouteDecision = { kind: label === '有线表格' ? 'wired' : 'lineless', engine: modelId, reason: label + '使用模型 ' + modelId };
      return d;
    }
    const d: RouteDecision = { kind: label === '有线表格' ? 'wired' : 'lineless', engine: ModelRouter.GEOMETRIC, reason: '模型 ' + modelId + ' 不可用，' + label + '回退几何算法' };
    return d;
  }

  /** 模型结果采用门限（与 RapidTableEngine.accept 口径一致）：置信度与有文本单元格占比同时满足 */
  static accept(score: number, textCellRatio: number, config: ModelRouterConfig): boolean {
    return Number.isFinite(score) && score >= config.minScore && textCellRatio >= config.minTextCellRatio;
  }

  /** 登记表（随包分发 + 候选），供文档与审计使用 */
  static registry(): StructureModelInfo[] {
    const all: StructureModelInfo[] = [ModelRouter.SLANET];
    for (const c of ModelRouter.CANDIDATES) {
      all.push(c);
    }
    return all;
  }
}
