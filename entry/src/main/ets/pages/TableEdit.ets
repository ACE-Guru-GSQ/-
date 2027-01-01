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
import type { TableGrid, HistoryPayload, ExportMode, TaskRouteParam } from '../core/model/Types';
import { palette, M3TopBar, M3FilledButton, M3TextButton, M3Chip } from '../common/UiKit';

interface RouterParam {
  taskId: string;
}

interface UndoEntry {
  gridIndex: number;
  snapshot: string;
}

interface CellViewInfo {
  text: string;
  low: boolean;
  spanR: number;
  spanC: number;
}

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

  async persist(): Promise<void> {
    const payload = await HistoryStore.loadTask(this.taskId);
    if (payload === null) {
      return;
    }
    payload.grids = this.grids;
    await HistoryStore.updateTask(payload);
    AppState.bumpHistory();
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
    if (src === undefined || src.length === 0) {
      ExportService.toast('该图片没有本地原图副本，无法重新识别');
      return;
    }
    this.busy = true;
    try {
      const next = await PipelineController.reRecognizeSingle(src);
      this.pushUndo();
      this.applyGrid(this.current, next);
      await this.persist();
      ExportService.toast('已重新识别当前图片');
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      ExportService.toast('重新识别失败：' + msg);
    } finally {
      this.busy = false;
    }
  }

  async doExport(): Promise<void> {
    if (this.busy) {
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
      const result = await ExportService.exportWorkbooks(this.taskId, workbooks);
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

  cellAt(g: TableGrid, r: number, c: number): CellViewInfo | null {
    const cell = EditOps.coveringCell(g, r, c);
    if (cell === null) {
      return null;
    }
    return { text: cell.text, low: cell.lowConfidence, spanR: cell.rowSpan, spanC: cell.colSpan };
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
              }, (name: string) => name + this.current)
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

        // 表格主体
        Scroll() {
          Scroll() {
            Column() {
              ForEach(this.rowIndices(this.grid()), (r: number) => {
                Row() {
                  ForEach(this.colIndices(this.grid()), (c: number) => {
                    this.renderCell(this.grid(), r, c)
                  }, (c: number) => c + '-' + this.revision)
                }
              }, (r: number) => r + '-' + this.revision)
            }
            .padding(12)
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Auto)
          .width('100%')
          .layoutWeight(1)
        }
        .scrollable(ScrollDirection.Vertical)
        .scrollBar(BarState.Auto)
        .layoutWeight(1)

        // 底部操作
        Row({ space: 12 }) {
          M3TextButton({ label: '重新保存', onPressed: (): void => {
            this.persist().then(() => ExportService.toast('已保存到历史记录'));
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
  renderCell(g: TableGrid, r: number, c: number) {
    Column() {
      Text(this.displayText(g, r, c))
        .fontSize(this.isHeaderRow(g, r) ? 14 : 13)
        .fontWeight(this.isHeaderRow(g, r) ? FontWeight.Bold : FontWeight.Normal)
        .fontColor(palette().onSurface)
        .maxLines(2)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .padding(6)
    }
    .justifyContent(FlexAlign.Center)
    .width(this.cellWidthSpan(g, r, c))
    .height(this.cellHeightSpan(g, r, c))
    .border({ width: 1, color: palette().outlineVariant })
    .backgroundColor(this.cellBg(g, r, c))
    .onClick(() => {
      this.tapCell(r, c);
    })
  }

  displayText(g: TableGrid, r: number, c: number): string {
    const cell = this.cellAt(g, r, c);
    if (cell === null) {
      return '';
    }
    // 仅合并块原点显示文本
    const origin = EditOps.coveringCell(g, r, c);
    if (origin !== null && (origin.row !== r || origin.col !== c)) {
      return '';
    }
    return cell.text;
  }

  cellWidthSpan(g: TableGrid, r: number, c: number): number {
    let w = 0;
    for (let i = c; i < g.colCount; i++) {
      w += this.colWidth(g, i);
      if (this.isSpanOriginEnd(g, r, c, 'x', i)) {
        break;
      }
    }
    return Math.max(1, w);
  }

  cellHeightSpan(g: TableGrid, r: number, c: number): number {
    return 42;
  }

  isSpanOriginEnd(g: TableGrid, r: number, c: number, axis: string, at: number): boolean {
    const cell = EditOps.coveringCell(g, r, c);
    if (cell === null) {
      return true;
    }
    if (axis === 'x') {
      return at === cell.col + cell.colSpan - 1;
    }
    return at === cell.row + cell.rowSpan - 1;
  }

  cellBg(g: TableGrid, r: number, c: number): string {
    if (this.inSelection(r, c)) {
      return palette().primaryContainer;
    }
    const cell = EditOps.coveringCell(g, r, c);
    if (cell !== null && cell.lowConfidence) {
      return palette().lowConfBg;
    }
    if (this.isHeaderRow(g, r)) {
      return palette().surfaceVariant;
    }
    return palette().surface;
  }

  rowIndices(g: TableGrid): number[] {
    const out: number[] = [];
    for (let r = 0; r < g.rowCount; r++) {
      out.push(r);
    }
    return out;
  }

  colIndices(g: TableGrid): number[] {
    const out: number[] = [];
    for (let c = 0; c < g.colCount; c++) {
      out.push(c);
    }
    return out;
  }
}
