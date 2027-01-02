/**
 * 表格编辑页：真实可编辑网格。
 *  - 单元格点选编辑、行列增删、合并/拆分、表头/标题修改
 *  - 撤销/恢复（快照栈）
 *  - 低置信度单元格高亮提示
 *  - 三种导出方式（每图一表 / 合并一表 / 分文件）
 *  - 重新识别（读取任务原图）
 */
import { router } from '@kit.ArkUI';
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { HistoryStore } from '../service/HistoryStore';
import { ExportService } from '../service/ExportService';
import { PipelineController } from '../service/PipelineController';
import { AppState } from '../common/AppState';
import { EditOps } from '../core/table/EditOps';
import { MultiImagePlanner } from '../core/table/MultiImagePlanner';
import { ReviewOps } from '../core/table/ReviewOps';
import { TemplateSettings } from '../service/TemplateSettings';
import type { PersistedTemplateSettings } from '../service/TemplateSettings';
import { RecognitionLogic } from '../core/ocr/RecognitionLogic';
import type { TableGrid, HistoryPayload, ExportMode, TaskRouteParam } from '../core/model/Types';
import { palette, M3TopBar, M3FilledButton, M3TextButton, M3Chip } from '../common/UiKit';

interface UndoEntry {
  gridIndex: number;
  snapshot: string;
}

/** 渲染用单元格视图（绝对定位：合并块只渲染原点，覆盖格不渲染） */
interface CellView {
  key: string;
  r: number;
  c: number;
  x: number;
  y: number;
  w: number;
  h: number;
  text: string;
  low: boolean;
  header: boolean;
}

const ROW_HEIGHT: number = 42;

@Entry
@Component
struct TableEdit {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @State taskId: string = '';
  @State grids: TableGrid[] = [];
  @State names: string[] = [];
  @State current: number = 0;
  @State revision: number = 0; // 触发表格重绘
  @State selStart: number[] = [-1, -1]; // [r,c]
  @State selEnd: number[] = [-1, -1];
  @State editing: boolean = false;
  @State editText: string = '';
  @State editPos: number[] = [-1, -1];
  @State showExport: boolean = false;
  @State exportMode: number = 0; // 0 每图一表 1 合并一表 2 分文件
  @State exportName: string = '表格转换';
  @State lowConfCount: number = 0;
  @State busy: boolean = false;
  @State warnings: string[] = [];
  @State warnExpanded: boolean = false;
  @State reviewText: string = '';
  @State reviewTone: number = 0; // 0 正常 1 警示
  private undoStack: UndoEntry[] = [];
  private redoStack: UndoEntry[] = [];

  aboutToAppear(): void {
    HistoryStore.init(getContext(this) as common.UIAbilityContext);
    const param = router.getParams() as TaskRouteParam | undefined;
    if (param && param.taskId) {
      this.taskId = param.taskId;
      this.load();
    }
  }

  async load(): Promise<void> {
    const payload = await HistoryStore.loadTask(this.taskId);
    if (payload === null) {
      ExportService.toast('任务数据读取失败');
      return;
    }
    this.grids = payload.grids;
    this.names = payload.names;
    this.warnings = payload.warnings.slice();
    this.current = 0;
    this.undoStack = [];
    this.redoStack = [];
    this.updateLowConf();
    this.revision++;
  }

  updateLowConf(): void {
    let n = 0;
    for (const g of this.grids) {
      for (const c of g.cells) {
        if (c.lowConfidence) {
          n++;
        }
      }
    }
    this.lowConfCount = n;
  }

  grid(): TableGrid {
    if (this.current >= 0 && this.current < this.grids.length) {
      return this.grids[this.current];
    }
    const g: TableGrid = { rowCount: 0, colCount: 0, cells: [], hasHeader: false, title: '', mode: 'flow', warnings: [] };
    return g;
  }

  pushUndo(): void {
    this.undoStack.push({ gridIndex: this.current, snapshot: JSON.stringify(this.grid()) });
    if (this.undoStack.length > 60) {
      this.undoStack.shift();
    }
    this.redoStack = [];
  }

  applyGrid(index: number, next: TableGrid): void {
    const grids: TableGrid[] = [];
    for (const g of this.grids) {
      grids.push(g);
    }
    grids[index] = next;
    this.grids = grids;
    this.updateLowConf();
    this.revision++;
  }

  undo(): void {
    if (this.undoStack.length === 0) {
      ExportService.toast('没有可撤销的操作');
      return;
    }
    const entry = this.undoStack.pop();
    if (entry === undefined) {
      return;
    }
    this.redoStack.push({ gridIndex: entry.gridIndex, snapshot: JSON.stringify(this.grids[entry.gridIndex]) });
    const restored = JSON.parse(entry.snapshot) as TableGrid;
    this.current = entry.gridIndex; // 撤销/恢复作用于被编辑的那张图，并切换到它
    this.applyGrid(entry.gridIndex, restored);
    this.clearSel();
  }

  redo(): void {
    if (this.redoStack.length === 0) {
      ExportService.toast('没有可恢复的操作');
      return;
    }
    const entry = this.redoStack.pop();
    if (entry === undefined) {
      return;
    }
    this.undoStack.push({ gridIndex: entry.gridIndex, snapshot: JSON.stringify(this.grids[entry.gridIndex]) });
    const restored = JSON.parse(entry.snapshot) as TableGrid;
    this.current = entry.gridIndex;
    this.applyGrid(entry.gridIndex, restored);
    this.clearSel();
  }

  // ---------------- 选择与编辑 ----------------

  clearSel(): void {
    this.selStart = [-1, -1];
    this.selEnd = [-1, -1];
    this.revision++;
  }

  tapCell(r: number, c: number): void {
    if (this.selStart[0] < 0) {
      this.selStart = [r, c];
      this.selEnd = [r, c];
    } else if (this.selEnd[0] === r && this.selEnd[1] === c && this.selStart[0] === r && this.selStart[1] === c) {
      // 再次点击同一格 → 直接编辑
      this.openEditor(r, c);
    } else {
      this.selEnd = [r, c];
    }
    this.revision++;
  }

  openEditor(r: number, c: number): void {
    const g = this.grid();
    const cell = EditOps.coveringCell(g, r, c);
    this.editPos = [r, c];
    this.editText = cell !== null ? cell.text : '';
    this.editing = true;
  }

  applyEdit(): void {
    if (this.editPos[0] < 0) {
      this.editing = false;
      return;
    }
    this.pushUndo();
    const next = EditOps.setCellText(this.grid(), this.editPos[0], this.editPos[1], this.editText);
    this.applyGrid(this.current, next);
    this.editing = false;
  }

  // ---------------- 行列与结构操作 ----------------

  withUndo(op: (g: TableGrid) => TableGrid): void {
    this.pushUndo();
    const next = op(this.grid());
    this.applyGrid(this.current, next);
    this.revision++;
  }

  mergeSelection(): void {
    if (this.selStart[0] < 0 || this.selEnd[0] < 0) {
      ExportService.toast('请先选中要合并的单元格范围');
      return;
    }
    this.withUndo((g: TableGrid) => EditOps.mergeRange(g, this.selStart[0], this.selStart[1], this.selEnd[0], this.selEnd[1]));
    this.clearSel();
  }

  splitSelection(): void {
    if (this.selStart[0] < 0) {
      ExportService.toast('请先点击要拆分的单元格');
      return;
    }
    this.withUndo((g: TableGrid) => EditOps.splitCell(g, this.selStart[0], this.selStart[1]));
    this.clearSel();
  }

  // ---------------- 保存与导出 ----------------

  /** 保存到历史记录；返回是否真正写入 */
  async persist(): Promise<boolean> {
    const payload = await HistoryStore.loadTask(this.taskId);
    if (payload === null) {
      return false;
    }
    payload.grids = this.grids;
    payload.warnings = this.warnings.slice();
    await HistoryStore.updateTask(payload);
    AppState.bumpHistory();
    return true;
  }

  /** 重新识别当前图片（基于任务内原图副本） */
  async reRecognize(): Promise<void> {
    if (this.busy) {
      return;
    }
    const payload = await HistoryStore.loadTask(this.taskId);
    if (payload === null) {
      ExportService.toast('任务数据读取失败');
      return;
    }
    const src = payload.sourcePaths && payload.sourcePaths.length > this.current ? payload.sourcePaths[this.current] : '';
    if (src.length === 0) {
      ExportService.toast('该图片没有本地原图副本，无法重新识别');
      return;
    }
    this.busy = true;
    try {
      const page = await PipelineController.reRecognizeSingle(src);
      this.pushUndo();
      this.applyGrid(this.current, page.grid);
      // 刷新该图的页面级警告
      const kept = this.warnings.filter((w: string): boolean => !w.startsWith(this.gridName() + '：'));
      for (const w of page.warnings) {
        kept.push(this.gridName() + '：' + w);
      }
      this.warnings = kept;
      const saved = await this.persist();
      ExportService.toast(!saved ? '识别完成，但保存失败' : page.mode === 'empty' ? '未识别到文字，已保留空表，可手动编辑' : '已重新识别当前图片');
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      ExportService.toast('重新识别失败：' + msg);
    } finally {
      this.busy = false;
    }
  }

  gridName(): string {
    return this.current < this.names.length && this.names[this.current].length > 0 ? this.names[this.current] : '图片' + (this.current + 1);
  }

  /** 空表（识别失败/未识别到内容）→ 创建 3×3 空白表格供手动录入 */
  seedBlank(): void {
    this.pushUndo();
    let g = this.grid();
    for (let i = 0; i < 3; i++) {
      g = EditOps.insertCol(g, g.colCount);
    }
    for (let i = 0; i < 3; i++) {
      g = EditOps.insertRow(g, g.rowCount);
    }
    this.applyGrid(this.current, g);
  }

  /** 当前展示的警告 = 任务级警告 ∪ 当前网格警告（去重） */
  allWarnings(): string[] {
    const out: string[] = [];
    for (const w of this.warnings) {
      if (w.length > 0 && out.indexOf(w) < 0) {
        out.push(w);
      }
    }
    for (const w of this.grid().warnings) {
      if (w.length > 0 && out.indexOf(w) < 0) {
        out.push(w);
      }
    }
    return out;
  }

  /** v2.0 导入门禁：列冲突未解决不得导出 */
  exportBlockers(): string[] {
    return ReviewOps.exportBlockers(this.grids);
  }

  /** v2.0 导入预览态：复核队列横幅 */
  reviewSummary(): string {
    const g = this.grid();
    if (g.mode !== 'template') {
      this.reviewText = '';
      return '';
    }
    const c = ReviewOps.counts(g);
    const parts: string[] = [];
    if (c.pending > 0) {
      parts.push('待处理 ' + c.pending);
    }
    if (c.mismatch > 0) {
      parts.push('对账不符 ' + c.mismatch);
    }
    if (c.duplicate > 0) {
      parts.push('去重跳过 ' + c.duplicate);
    }
    if (c.inferred > 0) {
      parts.push('年份推断 ' + c.inferred);
    }
    const blockers = this.exportBlockers();
    this.reviewTone = blockers.length > 0 || c.mismatch > 0 ? 1 : 0;
    return (blockers.length > 0 ? '⚠ ' + blockers.join('\n') + '\n' : '') + '复核队列：' + (parts.length === 0 ? '全部正常' : parts.join(' · ')) + '（点击查看）';
  }

  /** 复核面板：列出需人工处理的行；列冲突可在此选定一列 */
  async showReviewSheet(): Promise<void> {
    const g = this.grid();
    const conflict = g.conflicts !== undefined && g.conflicts.length > 0 ? g.conflicts[0] : null;
    if (conflict !== null && conflict.candidates.length >= 2) {
      const flat: promptAction.Button[] = [];
      for (const cand of conflict.candidates) {
        const b: promptAction.Button = {
          text: cand,
          color: palette().primary
        };
        flat.push(b);
      }
      flat.push({ text: '取消', color: palette().onSurfaceVariant } as promptAction.Button);
      const ctx = getContext(this) as common.UIAbilityContext;
      try {
        const res = await promptAction.showActionMenu({
          title: '列冲突：请为「' + ReviewOps.fieldLabel(conflict.field) + '」选定一列',
          buttons: menuButtons(flat)
        });
        if (res.index < 0 || res.index >= conflict.candidates.length) {
          return;
        }
        const chosen = conflict.candidates[res.index];
        const resolved = ReviewOps.resolveConflict(g, conflict.field, chosen);
        this.withUndo((_g: TableGrid): TableGrid => resolved.grid);
        const saved = await TemplateSettings.load(ctx);
        const kept: PersistedTemplateSettings = {
          codeLength: saved.codeLength,
          directionColumn: saved.directionColumn,
          chosen: saved.chosen.filter((c) => c.field !== conflict.field).concat([{ field: conflict.field, header: chosen }])
        };
        await TemplateSettings.save(ctx, kept);
        ExportService.toast('已选定「' + chosen + '」，重新识别后按该列解析');
      } catch (e) {
        // 用户取消
      }
      return;
    }
    const rows: string[] = [];
    const start = g.hasHeader ? 1 : 0;
    for (let r = start; r < g.rowCount; r++) {
      const st = ReviewOps.rowState(g, r);
      if (st.length === 0 || st === 'ok') {
        continue;
      }
      const first = EditOps.coveringCell(g, r, 0);
      rows.push('第 ' + (r + 1) + ' 行 · ' + ReviewOps.reviewLabel(st) + (first !== null && first.reviewNote !== undefined && first.reviewNote.length > 0 ? '：' + first.reviewNote : ''));
    }
    promptAction.showDialog({
      title: rows.length === 0 ? '复核队列' : '需人工核对 ' + rows.length + ' 行',
      message: rows.length === 0 ? '全部记录正常，无需复核。' : rows.join('\n\n'),
      buttons: [{ text: '确定', color: palette().primary }]
    });
  }

  async doExport(): Promise<void> {
    if (this.busy) {
      return;
    }
    const blockers = this.exportBlockers();
    if (blockers.length > 0) {
      ExportService.toast(blockers[0]);
      this.showReviewSheet();
      return;
    }
    this.busy = true;
    try {
      await this.persist();
      const modes: ExportMode[] = ['perImageSheets', 'mergedSheet', 'separateFiles'];
      const workbooks = MultiImagePlanner.plan(this.grids, this.names, {
        mode: modes[this.exportMode],
        baseName: this.exportName
      });
      const result = await ExportService.exportWorkbooks(getContext(this) as common.Context, this.taskId, workbooks);
      this.showExport = false;
      let msg = '导出完成';
      if (result.savedUris.length > 0) {
        msg = '已保存 ' + result.savedUris.length + ' 个文件';
      } else if (result.copies.length > 0) {
        msg = '已保留应用内副本 ' + result.copies.length + ' 个（本地文件页可查看）';
      }
      if (result.warnings.length > 0) {
        msg += '；' + result.warnings[0];
      }
      promptAction.showToast({ message: msg, duration: 3200 });
      AppState.bumpHistory();
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      ExportService.toast('导出失败：' + msg);
    } finally {
      this.busy = false;
    }
  }

  // ---------------- 渲染 ----------------

  colWidth(g: TableGrid, c: number): number {
    let maxLen = 3;
    for (const cell of g.cells) {
      if (cell.col === c) {
        const len = EditOps.visualLen(cell.text);
        if (len > maxLen) {
          maxLen = len;
        }
      }
    }
    return Math.max(64, Math.min(240, maxLen * 12 + 26));
  }

  colOffsets(g: TableGrid): number[] {
    const offsets: number[] = [];
    let x = 0;
    for (let c = 0; c < g.colCount; c++) {
      offsets.push(x);
      x += this.colWidth(g, c);
    }
    return offsets;
  }

  gridWidth(g: TableGrid): number {
    const offsets = this.colOffsets(g);
    return g.colCount === 0 ? 0 : offsets[g.colCount - 1] + this.colWidth(g, g.colCount - 1);
  }

  /**
   * 生成渲染视图：每个合并块只产生一个视图（原点位置、尺寸 = 跨度 × 行高/列宽），
   * 被覆盖的格子不渲染；无内容的空白格仍渲染为可点选的空框。
   */
  cellViews(g: TableGrid): CellView[] {
    const views: CellView[] = [];
    if (g.rowCount <= 0 || g.colCount <= 0) {
      return views;
    }
    const offsets = this.colOffsets(g);
    const covered = new Set<string>();
    for (const cell of g.cells) {
      for (let rr = cell.row; rr < cell.row + cell.rowSpan; rr++) {
        for (let cc = cell.col; cc < cell.col + cell.colSpan; cc++) {
          if (rr !== cell.row || cc !== cell.col) {
            covered.add(rr + ',' + cc);
          }
        }
      }
    }
    for (let r = 0; r < g.rowCount; r++) {
      for (let c = 0; c < g.colCount; c++) {
        if (covered.has(r + ',' + c)) {
          continue;
        }
        const cell = EditOps.coveringCell(g, r, c);
        const spanR = cell !== null ? Math.max(1, Math.min(cell.rowSpan, g.rowCount - r)) : 1;
        const spanC = cell !== null ? Math.max(1, Math.min(cell.colSpan, g.colCount - c)) : 1;
        let w = 0;
        for (let i = c; i < c + spanC && i < g.colCount; i++) {
          w += this.colWidth(g, i);
        }
        const v: CellView = {
          key: r + '-' + c,
          r: r,
          c: c,
          x: offsets[c],
          y: r * ROW_HEIGHT,
          w: Math.max(1, w),
          h: ROW_HEIGHT * spanR,
          text: cell !== null ? cell.text : '',
          low: cell !== null && cell.lowConfidence,
          header: this.isHeaderRow(g, r)
        };
        views.push(v);
      }
    }
    return views;
  }

  isHeaderRow(g: TableGrid, r: number): boolean {
    return g.hasHeader && r === 0;
  }

  inSelection(r: number, c: number): boolean {
    if (this.selStart[0] < 0 || this.selEnd[0] < 0) {
      return false;
    }
    const r1 = Math.min(this.selStart[0], this.selEnd[0]);
    const r2 = Math.max(this.selStart[0], this.selEnd[0]);
    const c1 = Math.min(this.selStart[1], this.selEnd[1]);
    const c2 = Math.max(this.selStart[1], this.selEnd[1]);
    return r >= r1 && r <= r2 && c >= c1 && c <= c2;
  }

  build() {
    Stack() {
      Column() {
        M3TopBar({
          title: '编辑表格 ' + (this.grids.length > 1 ? (this.current + 1) + '/' + this.grids.length : ''),
          showBack: true,
          actions: (): void => {}
        })

        // 图片切换（多图任务）
        if (this.grids.length > 1) {
          Scroll() {
            Row({ space: 8 }) {
              ForEach(this.names, (name: string, idx: number) => {
                M3Chip({
                  label: (idx + 1) + '·' + name,
                  tone: idx === this.current ? 1 : 0,
                  onChipTap: (): void => {
                    this.current = idx;
                    this.clearSel();
                  }
                })
              }, (name: string, idx: number) => idx + '-' + name)
            }.padding({ left: 16, right: 16 })
          }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
        }

        // 工具行
        Scroll() {
          Row({ space: 6 }) {
            M3TextButton({ label: '↶', onPressed: (): void => this.undo() })
            M3TextButton({ label: '↷', onPressed: (): void => this.redo() })
            Divider().height(18).vertical(true).color(palette().outlineVariant)
            M3TextButton({ label: '+行', onPressed: (): void => this.withUndo((g: TableGrid) => EditOps.insertRow(g, this.selEnd[0] < 0 ? g.rowCount : this.selEnd[0] + 1)) })
            M3TextButton({ label: '-行', onPressed: (): void => this.withUndo((g: TableGrid) => EditOps.deleteRow(g, this.selEnd[0] < 0 ? g.rowCount - 1 : this.selEnd[0])) })
            M3TextButton({ label: '+列', onPressed: (): void => this.withUndo((g: TableGrid) => EditOps.insertCol(g, this.selEnd[1] < 0 ? g.colCount : this.selEnd[1] + 1)) })
            M3TextButton({ label: '-列', onPressed: (): void => this.withUndo((g: TableGrid) => EditOps.deleteCol(g, this.selEnd[1] < 0 ? g.colCount - 1 : this.selEnd[1])) })
            Divider().height(18).vertical(true).color(palette().outlineVariant)
            M3TextButton({ label: '合并', onPressed: (): void => this.mergeSelection() })
            M3TextButton({ label: '拆分', onPressed: (): void => this.splitSelection() })
            M3TextButton({ label: '表头', onPressed: (): void => this.withUndo((g: TableGrid) => EditOps.toggleHeader(g)) })
            M3TextButton({ label: '清空', onPressed: (): void => {
              if (this.selStart[0] >= 0) {
                this.withUndo((g: TableGrid) => EditOps.clearCell(g, this.selStart[0], this.selStart[1]));
                this.clearSel();
              } else {
                ExportService.toast('请先点击要清空的单元格');
              }
            } })
          }.padding({ left: 12, right: 12 })
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')

        // 低置信提示
        if (this.lowConfCount > 0) {
          Row({ space: 8 }) {
            Text('⚠').fontSize(14).fontColor(palette().lowConf)
            Text('有 ' + this.lowConfCount + ' 个低置信度单元格（黄色高亮），导出前请点击核对')
              .fontSize(12).fontColor(palette().lowConf).layoutWeight(1)
          }
          .padding({ left: 16, right: 16, top: 6, bottom: 6 })
          .backgroundColor(palette().lowConfBg)
          .borderRadius(10)
          .margin({ left: 16, right: 16 })
        }

        // 识别警告（降级 / 无框还原 / 多表 / 低置信度 / 处理失败）
        if (this.allWarnings().length > 0) {
          Row({ space: 8 }) {
            Text('ℹ').fontSize(14).fontColor(palette().primary)
            Text(this.allWarnings().join('\n'))
              .fontSize(12).fontColor(palette().onSurfaceVariant).layoutWeight(1)
              .maxLines(this.warnExpanded ? 50 : 2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            M3TextButton({ label: this.warnExpanded ? '收起' : '全部', onPressed: (): void => {
              this.warnExpanded = !this.warnExpanded;
            } })
          }
          .padding({ left: 16, right: 8, top: 6, bottom: 6 })
          .backgroundColor(palette().surfaceContainer)
          .borderRadius(10)
          .margin({ left: 16, right: 16, top: 4 })
          .alignItems(VerticalAlign.Top)
        }

        // v2.0 导入预览态：复核队列横幅（模板网格）
        if (this.grid().mode === 'template') {
          Row({ space: 8 }) {
            Text(this.reviewTone === 1 ? '⚠' : '✓').fontSize(14).fontColor(this.reviewTone === 1 ? palette().error : palette().primary)
            Text(this.reviewSummary()).fontSize(12).fontColor(this.reviewTone === 1 ? palette().error : palette().onSurfaceVariant)
              .layoutWeight(1).maxLines(3).textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .padding({ left: 16, right: 16, top: 6, bottom: 6 })
          .backgroundColor(this.reviewTone === 1 ? palette().lowConfBg : palette().surfaceContainer)
          .borderRadius(10)
          .margin({ left: 16, right: 16, top: 4 })
          .alignItems(VerticalAlign.Top)
          .onClick(() => {
            this.showReviewSheet();
          })
        }

        // 表格主体（绝对定位网格：合并块以原点尺寸渲染，覆盖格留空）
        if (this.grid().rowCount === 0 || this.grid().colCount === 0) {
          Column({ space: 12 }) {
            Text('未识别到表格内容').fontSize(16).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
            Text('可以创建空白表格后手动录入，或返回重新拍摄更清晰的图片')
              .fontSize(13).fontColor(palette().onSurfaceVariant).textAlign(TextAlign.Center)
            M3FilledButton({ label: '创建空白表格', onPressed: (): void => this.seedBlank() })
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
          .padding(24)
        } else {
          Scroll() {
            Scroll() {
              Stack({ alignContent: Alignment.TopStart }) {
                ForEach(this.cellViews(this.grid()), (v: CellView) => {
                  this.renderCellView(v)
                }, (v: CellView) => v.key + '-' + this.revision)
              }
              .width(this.gridWidth(this.grid()) + 24)
              .height(this.grid().rowCount * ROW_HEIGHT + 24)
            }
            .scrollable(ScrollDirection.Horizontal)
            .scrollBar(BarState.Auto)
            .width('100%')
          }
          .scrollable(ScrollDirection.Vertical)
          .scrollBar(BarState.Auto)
          .width('100%')
          .layoutWeight(1)
        }

        // 底部操作
        Row({ space: 12 }) {
          M3TextButton({ label: '重新保存', onPressed: (): void => {
            this.persist().then((ok: boolean) => ExportService.toast(ok ? '已保存到历史记录' : '保存失败：任务数据不可读'));
          } })
          M3TextButton({ label: '重新识别', onPressed: (): void => {
            this.reRecognize();
          } })
          Blank()
          M3FilledButton({
            label: this.busy ? '导出中…' : '导出 Excel',
            isEnabled: !this.busy,
            onPressed: (): void => {
              this.showExport = true;
            }
          })
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 10, bottom: 14 })
      }
      .width('100%')
      .height('100%')
      .backgroundColor(palette().background)

      // 单元格编辑器
      if (this.editing) {
        Column() {
          Blank().onClick(() => {
            this.editing = false;
          })
          Column({ space: 12 }) {
            Text('编辑单元格 R' + (this.editPos[0] + 1) + 'C' + (this.editPos[1] + 1))
              .fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().onSurfaceVariant)
            TextArea({ text: this.editText, placeholder: '输入内容，留空即清空' })
              .fontSize(16)
              .fontColor(palette().onSurface)
              .backgroundColor(palette().surfaceVariant)
              .borderRadius(12)
              .height(96)
              .onChange((value: string) => {
                this.editText = value;
              })
            Row({ space: 12 }) {
              M3TextButton({ label: '清空内容', onPressed: (): void => {
                this.editText = '';
              } })
              Blank()
              M3TextButton({ label: '取消', onPressed: (): void => {
                this.editing = false;
              } })
              M3FilledButton({ label: '确定', onPressed: (): void => this.applyEdit() })
            }.width('100%')
          }
          .padding(20)
          .borderRadius({ topLeft: 24, topRight: 24 })
          .backgroundColor(palette().surface)
        }
        .width('100%')
        .height('100%')
        .backgroundColor('rgba(0,0,0,0.35)')
        .alignItems(HorizontalAlign.Start)
      }

      // 导出选项
      if (this.showExport) {
        Column() {
          Blank().onClick(() => {
            this.showExport = false;
          })
          Column({ space: 14 }) {
            Text('导出为 Excel（.xlsx）').fontSize(17).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
            TextInput({ text: this.exportName, placeholder: '文件名' })
              .fontSize(15)
              .backgroundColor(palette().surfaceVariant)
              .borderRadius(12)
              .onChange((v: string) => {
                this.exportName = v;
              })
            Column({ space: 10 }) {
              this.exportOption(0, '每张图片一个工作表（推荐）', '所有图片放入一个 xlsx 文件')
              this.exportOption(1, '多图合并为一个工作表', '列数不一致时自动回退为分表')
              this.exportOption(2, '每张图片单独一个文件', '生成多个独立 xlsx')
            }.width('100%')
            Row({ space: 12 }) {
              M3TextButton({ label: '取消', onPressed: (): void => {
                this.showExport = false;
              } })
              Blank()
              M3FilledButton({ label: this.busy ? '导出中…' : '开始导出', isEnabled: !this.busy, onPressed: (): void => { this.doExport() } })
            }.width('100%')
          }
          .padding(22)
          .borderRadius({ topLeft: 24, topRight: 24 })
          .backgroundColor(palette().surface)
        }
        .width('100%')
        .height('100%')
        .backgroundColor('rgba(0,0,0,0.35)')
        .alignItems(HorizontalAlign.Start)
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  exportOption(idx: number, title: string, desc: string) {
    Row({ space: 12 }) {
      Circle({ width: 18, height: 18 })
        .fill(this.exportMode === idx ? palette().primary : Color.Transparent)
        .stroke(palette().primary)
        .strokeWidth(2)
      Column({ space: 2 }) {
        Text(title).fontSize(15).fontColor(palette().onSurface)
        Text(desc).fontSize(12).fontColor(palette().onSurfaceVariant)
      }.alignItems(HorizontalAlign.Start).layoutWeight(1)
    }
    .width('100%')
    .padding(10)
    .borderRadius(12)
    .backgroundColor(this.exportMode === idx ? palette().primaryContainer : palette().surfaceVariant)
    .onClick(() => {
      this.exportMode = idx;
    })
  }

  @Builder
  renderCellView(v: CellView) {
    Column() {
      Text(v.text)
        .fontSize(v.header ? 14 : 13)
        .fontWeight(v.header ? FontWeight.Bold : FontWeight.Normal)
        .fontColor(palette().onSurface)
        .maxLines(Math.max(1, Math.floor(v.h / 20)))
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .padding(6)
    }
    .justifyContent(FlexAlign.Center)
    .width(v.w)
    .height(v.h)
    .border({ width: 1, color: palette().outlineVariant })
    .backgroundColor(this.cellBgFor(v.r, v.c, v.low, v.header))
    .position({ x: v.x + 12, y: v.y + 12 })
    .onClick(() => {
      this.tapCell(v.r, v.c);
    })
  }

  cellBgFor(r: number, c: number, low: boolean, header: boolean): string {
    if (this.inSelection(r, c)) {
      return palette().primaryContainer;
    }
    // v2.0 导入预览态：对账不符（红）/ 待处理（黄）/ 去重跳过（灰）
    const st = ReviewOps.rowState(this.grid(), r);
    if (st === 'mismatch') {
      return palette().errorContainer;
    }
    if (st === 'duplicate') {
      return palette().surfaceVariant;
    }
    if (low) {
      return palette().lowConfBg;
    }
    if (header) {
      return palette().surfaceVariant;
    }
    return palette().surface;
  }
}

/** 把按钮列表裁成 API 12 showActionMenu 要求的元组（最多 6 个；超出部分丢弃） */
function menuButtons(list: promptAction.Button[]): [promptAction.Button, promptAction.Button?, promptAction.Button?,
  promptAction.Button?, promptAction.Button?, promptAction.Button?] {
  const b: promptAction.Button[] = list.length > 6 ? list.slice(0, 6) : list;
  if (b.length >= 6) {
    return [b[0], b[1], b[2], b[3], b[4], b[5]];
  }
  if (b.length === 5) {
    return [b[0], b[1], b[2], b[3], b[4]];
  }
  if (b.length === 4) {
    return [b[0], b[1], b[2], b[3]];
  }
  if (b.length === 3) {
    return [b[0], b[1], b[2]];
  }
  if (b.length === 2) {
    return [b[0], b[1]];
  }
  return [b[0]];
}
