/**
 * 首页（Material Design 3）：
 * 主入口「选择图片」+ 拍照识别 + 批量转换 + 最近记录/本地文件/设置。
 */
import { router } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { PhotoImportService } from '../service/PhotoImportService';
import type { ImportedPhoto } from '../service/PhotoImportService';
import { CameraImportService } from '../service/CameraImportService';
import { HistoryStore } from '../service/HistoryStore';
import { ExportService } from '../service/ExportService';
import type { HistoryTaskMeta, TaskRouteParam } from '../core/model/Types';
import { AppState } from '../common/AppState';
import { palette, M3FilledButton, M3TonalButton, M3Card, M3Chip } from '../common/UiKit';

interface RouterParam {
  uris: string[];
}

@Entry
@Component
struct Index {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @StorageLink('historyVersion') historyVer: number = 0;
  @State picking: boolean = false;
  @State recent: HistoryTaskMeta[] = [];

  aboutToAppear(): void {
    HistoryStore.init(getContext(this) as common.UIAbilityContext);
    this.refreshRecent();
  }

  refreshRecent(): void {
    HistoryStore.listTasks().then(list => {
      this.recent = list.slice(0, 3);
    }).catch(() => {
      this.recent = [];
    });
  }

  async pick(maxCount: number): Promise<void> {
    if (this.picking) {
      return;
    }
    this.picking = true;
    try {
      const photos: ImportedPhoto[] = await PhotoImportService.pickImages(maxCount);
      if (photos.length === 0) {
        return;
      }
      const uris: string[] = [];
      for (const p of photos) {
        uris.push(p.uri);
      }
      const param: RouterParam = { uris: uris };
      router.pushUrl({ url: 'pages/Recognize', params: param });
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      ExportService.toast('选择图片失败：' + msg);
    } finally {
      this.picking = false;
    }
  }

  async takePhoto(): Promise<void> {
    if (this.picking) {
      return;
    }
    this.picking = true;
    try {
      const uri = await CameraImportService.takePhoto(getContext(this) as common.UIAbilityContext);
      if (uri.length === 0) {
        return;
      }
      const param: RouterParam = { uris: [uri] };
      router.pushUrl({ url: 'pages/Recognize', params: param });
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      ExportService.toast('拍照失败：' + msg);
    } finally {
      this.picking = false;
    }
  }

  fmtTime(ts: number): string {
    const d = new Date(ts);
    const p = (n: number): string => (n < 10 ? '0' + n : String(n));
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes());
  }

  build() {
    Stack() {
      Column() {
        Scroll() {
          Column({ space: 16 }) {
            // 顶部标题区
            Column({ space: 6 }) {
              Text('离线表格转换器')
                .fontSize(30)
                .fontWeight(FontWeight.Bold)
                .fontColor(palette().onSurface)
              Row({ space: 8 }) {
                Text('完全离线').fontSize(13).fontColor(palette().onSurfaceVariant)
                Text('·').fontSize(13).fontColor(palette().outline)
                Text('数据不外传').fontSize(13).fontColor(palette().onSurfaceVariant)
                Text('·').fontSize(13).fontColor(palette().outline)
                Text('图片表格 → Excel').fontSize(13).fontColor(palette().onSurfaceVariant)
              }
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .margin({ top: 24 })

            // 主行动卡
            Column({ space: 14 }) {
              Text('把相册里的表格图片变成可编辑的 Excel')
                .fontSize(15)
                .fontColor(palette().onSurfaceVariant)
              M3FilledButton({
                label: this.picking ? '处理中…' : '选择图片',
                isEnabled: !this.picking,
                onPressed: (): void => {
                  this.pick(30);
                }
              })
              Row({ space: 12 }) {
                M3TonalButton({
                  label: '拍照识别',
                  onPressed: (): void => {
                    this.takePhoto();
                  }
                })
                M3TonalButton({
                  label: '批量转换',
                  onPressed: (): void => {
                    this.pick(50);
                  }
                })
              }
            }
            .width('100%')
            .padding(20)
            .borderRadius(24)
            .alignItems(HorizontalAlign.Center)
            .backgroundColor(palette().primaryContainer)

            // 功能入口
            Row({ space: 12 }) {
              M3Card({
                paddingV: 16,
                onCardTap: (): void => {
                  router.pushUrl({ url: 'pages/History' });
                },
                slotContent: (): void => {
                  Column({ space: 6 }) {
                    Text('🕘').fontSize(22)
                    Text('最近转换').fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
                  }.alignItems(HorizontalAlign.Center)
                }
              })
              M3Card({
                paddingV: 16,
                onCardTap: (): void => {
                  router.pushUrl({ url: 'pages/Files' });
                },
                slotContent: (): void => {
                  Column({ space: 6 }) {
                    Text('📁').fontSize(22)
                    Text('本地文件').fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
                  }.alignItems(HorizontalAlign.Center)
                }
              })
              M3Card({
                paddingV: 16,
                onCardTap: (): void => {
                  router.pushUrl({ url: 'pages/Settings' });
                },
                slotContent: (): void => {
                  Column({ space: 6 }) {
                    Text('⚙️').fontSize(22)
                    Text('设置').fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
                  }.alignItems(HorizontalAlign.Center)
                }
              })
            }
            .width('100%')

            // 最近记录
            if (this.recent.length > 0) {
              Row() {
                Text('最近转换').fontSize(16).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
                Blank()
                Text('查看全部 ›').fontSize(13).fontColor(palette().primary)
                  .onClick(() => {
                    router.pushUrl({ url: 'pages/History' });
                  })
              }.width('100%')
              ForEach(this.recent, (task: HistoryTaskMeta) => {
                M3Card({
                  paddingV: 14,
                  onCardTap: (): void => {
                    const param: TaskRouteParam = { taskId: task.id };
                    router.pushUrl({ url: 'pages/TableEdit', params: param });
                  },
                  slotContent: (): void => {
                    Row({ space: 10 }) {
                      Text('📄').fontSize(20)
                      Column({ space: 3 }) {
                        Text(task.name).fontSize(15).fontColor(palette().onSurface).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                        Text(this.fmtTime(task.createdAt) + ' · ' + task.imageCount + ' 张图片')
                          .fontSize(12).fontColor(palette().onSurfaceVariant)
                      }.alignItems(HorizontalAlign.Start).layoutWeight(1)
                      M3Chip({ label: task.hasXlsx ? '已导出' : '未导出', tone: task.hasXlsx ? 1 : 0 })
                    }.width('100%')
                  }
                })
              }, (task: HistoryTaskMeta) => task.id + this.historyVer)
            }
          }
          .padding({ left: 20, right: 20, bottom: 40 })
          .width('100%')
        }
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
      .width('100%')
      .height('100%')
      .backgroundColor(palette().background)
    }
    .width('100%')
    .height('100%')
  }
}
