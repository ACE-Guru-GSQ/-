/**
 * 识别页：展示原图缩略图、分阶段进度（预处理/OCR/表格还原）、
 * 支持取消；完成后进入表格编辑页。
 */
import { router } from '@kit.ArkUI';
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { image } from '@kit.ImageKit';
import { fileIo } from '@kit.CoreFileKit';
import { PipelineController } from '../service/PipelineController';
import type { PipelineProgress, PipelineOutput } from '../service/PipelineController';
import type { ImportedPhoto } from '../service/PhotoImportService';
import type { TaskRouteParam } from '../core/model/Types';
import { HistoryStore } from '../service/HistoryStore';
import { palette, M3TopBar, M3FilledButton, M3TextButton, M3Chip } from '../common/UiKit';

interface RouterParam {
  uris: string[];
}

interface RunState {
  name: string;
  phase: string;
  done: boolean;
  failed: boolean;
}

@Entry
@Component
struct Recognize {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @State uris: string[] = [];
  @State states: RunState[] = [];
  @State currentPhase: string = '准备中';
  @State currentName: string = '';
  @State overallPct: number = 0;
  @State running: boolean = true;
  @State warnings: string[] = [];
  @State failed: boolean = false;
  @State thumbRevision: number = 0; // 缩略图加载完成后触发刷新
  private controller: PipelineController = new PipelineController();
  private phases: string[] = ['读取图片', '图像预处理', '本地 OCR 识别', '表格结构还原'];
  private thumbs: (image.PixelMap | null)[] = []; // 每张图仅解码一次，页面销毁时统一释放
  private left: boolean = false;

  aboutToAppear(): void {
    HistoryStore.init(getContext(this) as common.UIAbilityContext);
    const param = router.getParams() as RouterParam | undefined;
    if (param && param.uris && param.uris.length > 0) {
      this.uris = param.uris;
      const init: RunState[] = [];
      for (let i = 0; i < this.uris.length; i++) {
        const s: RunState = { name: this.shortName(this.uris[i]), phase: '等待中', done: false, failed: false };
        init.push(s);
      }
      this.states = init;
      this.thumbs = [];
      for (let i = 0; i < this.uris.length; i++) {
        this.thumbs.push(null);
      }
      this.loadThumbs();
      this.start();
    } else {
      this.running = false;
      this.currentPhase = '未选择图片';
    }
  }

  /** 页面离开（返回键/顶栏返回）：停止识别并释放缩略图，避免完成后跳转覆盖其它页面 */
  aboutToDisappear(): void {
    this.left = true;
    this.controller.cancel();
    for (const pm of this.thumbs) {
      if (pm !== null) {
        pm.release();
      }
    }
    this.thumbs = [];
  }

  async loadThumbs(): Promise<void> {
    for (let i = 0; i < this.uris.length; i++) {
      if (this.left) {
        return;
      }
      this.thumbs[i] = await this.decodeThumb(this.uris[i]);
      this.thumbRevision++;
    }
  }

  async decodeThumb(uri: string): Promise<image.PixelMap | null> {
    try {
      const file = await fileIo.open(uri, fileIo.OpenMode.READ_ONLY);
      try {
        const src = image.createImageSource(file.fd);
        let pm: image.PixelMap | null = null;
        try {
          pm = await src.createPixelMap({
            editable: false,
            desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
            desiredSize: { width: 128, height: 128 }
          } as image.DecodingOptions);
        } finally {
          await src.release();
        }
        return pm;
      } finally {
        await fileIo.close(file.fd);
      }
    } catch (e) {
      return null;
    }
  }

  shortName(uri: string): string {
    const idx = uri.lastIndexOf('/');
    return idx >= 0 ? uri.substring(idx + 1) : uri;
  }

  async start(): Promise<void> {
    const photos: ImportedPhoto[] = this.uris.map((uri: string): ImportedPhoto => {
      return { uri: uri, name: this.shortName(uri) };
    });
    try {
      const output: PipelineOutput = await PipelineController.run(
        getContext(this) as common.UIAbilityContext,
        photos,
        (p: PipelineProgress): boolean => {
          this.currentPhase = p.phase;
          this.currentName = p.name;
          // 总进度 = 已完成图数 + 当前图阶段进度（读取/预处理/OCR/还原 共 4 阶段）
          const phaseIdx = this.phases.indexOf(p.phase);
          // 未知阶段（如"保存历史记录"）：若是最后一张图则视为已完成当前图，避免进度回跳
          const inImage = phaseIdx >= 0 ? (phaseIdx + 1) / this.phases.length : (p.current >= p.total ? 1 : 0);
          this.overallPct = Math.min(99, Math.round(((p.current - 1) + inImage) / Math.max(1, p.total) * 100));
          const idx = p.current - 1;
          if (idx >= 0 && idx < this.states.length) {
            const next = this.states.slice(); // 重新赋值以触发 UI 刷新
            const s = next[idx];
            s.phase = p.phase;
            s.done = false;
            this.states = next;
          }
          return true;
        },
        this.controller
      );
      this.overallPct = 100;
      const done: RunState[] = [];
      for (let i = 0; i < this.states.length; i++) {
        const s = this.states[i];
        s.done = true;
        s.failed = i < output.failed.length && output.failed[i];
        s.phase = s.failed ? '处理失败' : '完成';
        done.push(s);
      }
      this.states = done;
      this.warnings = output.warnings;
      this.running = false;
      if (!this.left) {
        this.goEdit(output.taskId);
      }
    } catch (err) {
      this.running = false;
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.indexOf('取消') >= 0) {
        this.currentPhase = '已取消识别';
        if (!this.left) {
          promptAction.showToast({ message: '已取消识别' });
          router.back();
        }
      } else {
        this.failed = true;
        this.currentPhase = '失败：' + msg;
        promptAction.showToast({ message: '识别失败：' + msg, duration: 3000 });
      }
    }
  }

  /** 进入编辑页（警告已随任务持久化，由编辑页横幅展示） */
  goEdit(taskId: string): void {
    const param: TaskRouteParam = { taskId: taskId };
    router.replaceUrl({ url: 'pages/TableEdit', params: param });
  }

  build() {
    Column() {
      M3TopBar({
        title: this.running ? '识别中' : this.failed ? '识别失败' : '识别完成',
        showBack: true,
        actions: (): void => {},
        onBack: (): void => {
          this.controller.cancel(); // 返回即取消，不再在后台继续占用识别引擎
          router.back();
        }
      })
      // 总进度
      Column({ space: 10 }) {
        Row() {
          Text(this.currentName.length > 0 ? this.currentName : '处理进度')
            .fontSize(14).fontColor(palette().onSurfaceVariant).layoutWeight(1)
            .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
          Text(this.overallPct + '%').fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().primary)
        }.width('100%')
        Progress({ value: this.overallPct, total: 100, type: ProgressType.Linear })
          .color(palette().primary)
          .backgroundColor(palette().surfaceVariant)
          .width('100%')
        if (this.running) {
          Row({ space: 8 }) {
            LoadingProgress().width(18).height(18).color(palette().primary)
            Text(this.currentPhase).fontSize(13).fontColor(palette().onSurfaceVariant).layoutWeight(1)
              .maxLines(3).textOverflow({ overflow: TextOverflow.Ellipsis })
          }
        } else if (this.failed) {
          Text(this.currentPhase).fontSize(13).fontColor(palette().error).maxLines(4).textOverflow({ overflow: TextOverflow.Ellipsis })
        }
      }
      .padding({ left: 20, right: 20, top: 8, bottom: 8 })

      // 图片列表状态
      List({ space: 10 }) {
        ForEach(this.states, (s: RunState, idx: number) => {
          ListItem() {
            Row({ space: 12 }) {
              Column() {
                if (this.thumbRevision >= 0 && idx < this.thumbs.length && this.thumbs[idx] !== null) {
                  Image(this.thumbs[idx] as image.PixelMap).width(64).height(64).borderRadius(10).objectFit(ImageFit.Cover)
                } else {
                  Text('🖼️').fontSize(26).width(64).height(64).textAlign(TextAlign.Center)
                }
              }
              Column({ space: 4 }) {
                Text(s.name).fontSize(15).fontColor(palette().onSurface).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(s.done ? '完成' : s.phase).fontSize(12).fontColor(s.failed ? palette().error : palette().onSurfaceVariant)
              }.alignItems(HorizontalAlign.Start).layoutWeight(1)
              if (s.done) {
                M3Chip({ label: '✔', tone: 1 })
              } else if (this.running) {
                LoadingProgress().width(16).height(16).color(palette().primary)
              }
            }
            .width('100%')
            .padding(12)
            .borderRadius(16)
            .backgroundColor(palette().surfaceContainer)
          }
        }, (s: RunState, idx: number) => idx + '-' + s.phase) // 含下标：同名图片不会冲突；含阶段：状态变化时刷新
      }
      .layoutWeight(1)
      .padding({ left: 20, right: 20 })
      .scrollBar(BarState.Off)

      // 底部操作
      Row({ space: 12 }) {
        if (this.running) {
          M3FilledButton({
            label: '取消识别',
            onPressed: (): void => {
              this.controller.cancel();
            }
          })
        } else {
          M3FilledButton({
            label: '返回首页',
            onPressed: (): void => {
              router.back();
            }
          })
        }
      }
      .width('100%')
      .padding(20)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(palette().background)
  }
}
