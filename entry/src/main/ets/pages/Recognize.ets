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
  private controller: PipelineController = new PipelineController();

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
      this.start();
    } else {
      this.running = false;
      this.currentPhase = '未选择图片';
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
          this.overallPct = Math.round((p.current - 1) / p.total * 100);
          const idx = p.current - 1;
          if (idx >= 0 && idx < this.states.length) {
            const s = this.states[idx];
            s.phase = p.phase;
            s.done = false;
          }
          return true;
        },
        this.controller
      );
      this.overallPct = 100;
      const done: RunState[] = [];
      for (const s of this.states) {
        s.done = true;
        done.push(s);
      }
      this.states = done;
      this.warnings = output.warnings;
      this.running = false;
      // 保存缩略图路径到任务，供历史列表展示
      this.goEdit(output.taskId, output.warnings);
    } catch (err) {
      this.running = false;
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.indexOf('取消') >= 0) {
        promptAction.showToast({ message: '已取消识别' });
        router.back();
      } else {
        this.currentPhase = '失败：' + msg;
        promptAction.showToast({ message: '识别失败：' + msg, duration: 3000 });
      }
    }
  }

  goEdit(taskId: string, warnings: string[]): void {
    let warnMsg = '';
    if (warnings.length > 0) {
      warnMsg = warnings[0].length > 60 ? warnings[0].substring(0, 60) : warnings[0];
    }
    const param: TaskRouteParam = { taskId: taskId };
    router.replaceUrl({ url: 'pages/TableEdit', params: param });
  }

  async loadThumb(uri: string): Promise<image.PixelMap | null> {
    try {
      const file = await fileIo.open(uri, fileIo.OpenMode.READ_ONLY);
      try {
        const src = image.createImageSource(file.fd);
        const pm = await src.createPixelMap({
          desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
          desiredSize: { width: 120, height: 120 }
        } as image.DecodingOptions);
        await src.release();
        return pm;
      } finally {
        await fileIo.close(file.fd);
      }
    } catch (e) {
      return null;
    }
  }

  build() {
    Column() {
      M3TopBar({
        title: this.running ? '识别中' : '识别完成',
        showBack: true,
        actions: (): void => {}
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
            Text(this.currentPhase).fontSize(13).fontColor(palette().onSurfaceVariant)
          }
        }
      }
      .padding({ left: 20, right: 20, top: 8, bottom: 8 })

      // 图片列表状态
      List({ space: 10 }) {
        ForEach(this.states, (s: RunState, idx: number) => {
          ListItem() {
            Row({ space: 12 }) {
              ImagePreview({ uri: this.uris[idx] })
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
        }, (s: RunState) => s.name + s.phase)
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

@Component
struct ImagePreview {
  @Prop uri: string = '';
  @State pm: image.PixelMap | null = null;

  aboutToAppear(): void {
    this.load();
  }

  async load(): Promise<void> {
    try {
      const file = await fileIo.open(this.uri, fileIo.OpenMode.READ_ONLY);
      try {
        const src = image.createImageSource(file.fd);
        const pm = await src.createPixelMap({
          desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
          desiredSize: { width: 120, height: 120 }
        } as image.DecodingOptions);
        await src.release();
        this.pm = pm;
      } finally {
        await fileIo.close(file.fd);
      }
    } catch (e) {
      this.pm = null;
    }
  }

  build() {
    Column() {
      if (this.pm !== null) {
        Image(this.pm).width(64).height(64).borderRadius(10).objectFit(ImageFit.Cover)
      } else {
        Text('🖼️').fontSize(26).width(64).height(64).textAlign(TextAlign.Center)
      }
    }
  }
}
