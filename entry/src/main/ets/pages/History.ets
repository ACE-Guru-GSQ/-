/**
 * 历史记录页：本地任务列表、打开、删除。
 */
import { router } from '@kit.ArkUI';
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { HistoryStore } from '../service/HistoryStore';
import { AppState } from '../common/AppState';
import type { HistoryTaskMeta } from '../core/model/Types';
import { palette, M3TopBar, M3Card, M3Chip, M3Empty } from '../common/UiKit';
import type { TaskRouteParam } from '../core/model/Types';

@Entry
@Component
struct History {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @StorageLink('historyVersion') historyVer: number = 0;
  @State tasks: HistoryTaskMeta[] = [];
  @State loaded: boolean = false;

  aboutToAppear(): void {
    HistoryStore.init(getContext(this) as common.UIAbilityContext);
    this.refresh();
  }

  refresh(): void {
    HistoryStore.listTasks().then((list: HistoryTaskMeta[]) => {
      this.tasks = list;
      this.loaded = true;
    }).catch(() => {
      this.tasks = [];
      this.loaded = true;
    });
  }

  fmtTime(ts: number): string {
    const d = new Date(ts);
    const p = (n: number): string => (n < 10 ? '0' + n : String(n));
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes());
  }

  confirmDelete(task: HistoryTaskMeta): void {
    promptAction.showDialog({
      title: '删除任务',
      message: '删除“' + task.name + '”？该任务的历史表格数据将被清除（导出的 Excel 文件不受影响）。',
      buttons: [
        { text: '取消', color: palette().primary },
        { text: '删除', color: palette().error }
      ]
    }).then((result: promptAction.ShowDialogSuccessResponse) => {
      if (result.index === 1) {
        HistoryStore.deleteTask(task.id).then(() => {
          this.refresh();
          AppState.bumpHistory();
          promptAction.showToast({ message: '已删除' });
        });
      }
    });
  }

  build() {
    Column() {
      M3TopBar({ title: '最近转换', showBack: true, actions: (): void => {} })
      if (this.loaded && this.tasks.length === 0) {
        M3Empty({ icon: '🕘', title: '暂无转换记录', desc: '回到首页选择图片开始第一次转换吧' })
      } else {
        List({ space: 12 }) {
          ForEach(this.tasks, (task: HistoryTaskMeta) => {
            ListItem() {
              M3Card({
                paddingV: 14,
                onCardTap: (): void => {
                  const param: TaskRouteParam = { taskId: task.id };
                  router.pushUrl({ url: 'pages/TableEdit', params: param });
                },
                slotContent: (): void => {
                  Row({ space: 12 }) {
                    Text('📄').fontSize(24)
                    Column({ space: 4 }) {
                      Text(task.name).fontSize(15).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
                        .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                      Text(this.fmtTime(task.createdAt) + ' · ' + task.imageCount + ' 张图片 · ' + task.sheetCount + ' 个表格')
                        .fontSize(12).fontColor(palette().onSurfaceVariant)
                    }.alignItems(HorizontalAlign.Start).layoutWeight(1)
                    Row({ space: 8 }) {
                      M3Chip({ label: task.hasXlsx ? '已导出' : '未导出', tone: task.hasXlsx ? 1 : 0 })
                      Text('🗑')
                        .fontSize(16)
                        .padding(8)
                        .onClick(() => {
                          this.confirmDelete(task);
                        })
                    }
                  }.width('100%')
                }
              })
            }
          }, (task: HistoryTaskMeta) => task.id + '-' + this.historyVer)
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
