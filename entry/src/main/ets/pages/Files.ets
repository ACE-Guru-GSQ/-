/**
 * 本地文件页：管理应用内导出的 Excel 文件
 * （打开方式：用系统其他应用打开；支持删除与清空）。
 */
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { fileIo } from '@kit.CoreFileKit';
import { fileUri } from '@kit.CoreFileKit';
import { Want } from '@kit.AbilityKit';
import { HistoryStore } from '../service/HistoryStore';
import { palette, M3TopBar, M3Card, M3Empty } from '../common/UiKit';
import { promptAction } from '@kit.ArkUI';

interface FileItem {
  name: string;
  sizeKb: number;
  modified: string;
}

@Entry
@Component
struct Files {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @State files: FileItem[] = [];
  @State loaded: boolean = false;

  aboutToAppear(): void {
    HistoryStore.init(getContext(this) as common.UIAbilityContext);
    this.refresh();
  }

  onPageShow(): void {
    this.refresh();
  }

  async refresh(): Promise<void> {
    const names = await HistoryStore.listExportFiles();
    const items: FileItem[] = [];
    for (const n of names) {
      const path = HistoryStore.exportDir() + '/' + n;
      try {
        const stat = await fileIo.stat(path);
        const d = new Date(stat.mtime);
        const p = (x: number): string => (x < 10 ? '0' + x : String(x));
        items.push({
          name: n,
          sizeKb: Math.max(1, Math.round(stat.size / 1024)),
          modified: d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes())
        });
      } catch (e) {
        items.push({ name: n, sizeKb: 0, modified: '' });
      }
    }
    this.files = items;
    this.loaded = true;
  }

  async openWith(fileName: string): Promise<void> {
    try {
      const ctx = getContext(this) as common.UIAbilityContext;
      const path = HistoryStore.exportDir() + '/' + fileName;
      const uri = fileUri.getUriFromPath(path);
      const want: Want = {
        action: 'ohos.want.action.viewData',
        uri: uri,
        type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
      };
      await ctx.startAbility(want);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      promptAction.showToast({ message: '未找到可打开 xlsx 的应用。文件仍在应用内保留。', duration: 2600 });
    }
  }

  confirmDelete(fileName: string): void {
    promptAction.showDialog({
      title: '删除文件',
      message: '删除“' + fileName + '”？',
      buttons: [
        { text: '取消', color: palette().primary },
        { text: '删除', color: palette().error }
      ]
    }).then((result: promptAction.ShowDialogSuccessResponse) => {
      if (result.index === 1) {
        HistoryStore.deleteExportFile(fileName).then(() => {
          this.refresh();
          promptAction.showToast({ message: '已删除' });
        });
      }
    });
  }

  build() {
    Column() {
      M3TopBar({ title: '本地文件', showBack: true, actions: (): void => {} })
      if (this.loaded && this.files.length === 0) {
        M3Empty({ icon: '📁', title: '暂无导出文件', desc: '导出 Excel 时会自动在应用内保留副本' })
      } else {
        List({ space: 10 }) {
          ForEach(this.files, (f: FileItem) => {
            ListItem() {
              M3Card({
                paddingV: 14,
                onCardTap: (): void => {
                  this.openWith(f.name);
                },
                slotContent: (): void => {
                  Row({ space: 12 }) {
                    Text('📊').fontSize(22)
                    Column({ space: 4 }) {
                      Text(f.name).fontSize(14).fontColor(palette().onSurface).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                      Text(f.modified + ' · ' + f.sizeKb + ' KB').fontSize(12).fontColor(palette().onSurfaceVariant)
                    }.alignItems(HorizontalAlign.Start).layoutWeight(1)
                    Text('打开 ›').fontSize(13).fontColor(palette().primary)
                      .onClick(() => {
                        this.openWith(f.name);
                      })
                    Text('🗑').fontSize(15).padding(8)
                      .onClick(() => {
                        this.confirmDelete(f.name);
                      })
                  }.width('100%')
                }
              })
            }
          }, (f: FileItem) => f.name + this.files.length)
        }
        .width('100%')
        .layoutWeight(1)
        .padding({ left: 16, right: 16 })
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(palette().background)
  }
}
