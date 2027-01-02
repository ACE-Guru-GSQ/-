/**
 * 设置页：外观（深浅色/主题色）、数据管理、关于与离线声明。
 */
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { HistoryStore } from '../service/HistoryStore';
import { AppTheme } from '../common/Theme';
import type { SeedOption } from '../common/Theme';
import { palette, M3TopBar } from '../common/UiKit';
import { TemplateSettings } from '../service/TemplateSettings';
import type { PersistedTemplateSettings } from '../service/TemplateSettings';

@Entry
@Component
struct Settings {
  @StorageLink('appThemeVersion') themeVersion: number = 0;
  @StorageLink('appSeed') seed: string = 'blue';
  @StorageLink('forceColorMode') colorMode: number = 0;
  @State codeLength: number = 6;
  @State directionColumn: boolean = false;

  aboutToAppear(): void {
    const ctx = getContext(this) as common.UIAbilityContext;
    HistoryStore.init(ctx);
    TemplateSettings.load(ctx).then((saved: PersistedTemplateSettings) => {
      this.codeLength = saved.codeLength;
      this.directionColumn = saved.directionColumn;
    });
  }

  saveTemplate(codeLength: number, directionColumn: boolean, clearChosen: boolean): void {
    const ctx = getContext(this) as common.UIAbilityContext;
    TemplateSettings.load(ctx).then((saved: PersistedTemplateSettings) => {
      const next: PersistedTemplateSettings = {
        codeLength: codeLength,
        directionColumn: directionColumn,
        chosen: clearChosen ? [] : saved.chosen
      };
      TemplateSettings.save(ctx, next).then(() => {
        this.codeLength = codeLength;
        this.directionColumn = directionColumn;
      });
    });
  }

  setSeed(key: string): void {
    AppTheme.setSeed(key);
  }

  setColorMode(mode: number): void {
    AppTheme.applyColorModeSetting(getContext(this) as common.UIAbilityContext, mode);
  }

  confirmClearHistory(): void {
    promptAction.showDialog({
      title: '清除全部历史',
      message: '所有转换任务的历史数据（表格、缩略图、原图副本）将被删除。已导出到手机其他位置的 Excel 文件不受影响。',
      buttons: [
        { text: '取消', color: palette().primary },
        { text: '清除', color: palette().error }
      ]
    }).then((result: promptAction.ShowDialogSuccessResponse) => {
      if (result.index === 1) {
        HistoryStore.clearAll().then(() => {
          promptAction.showToast({ message: '历史记录已清除' });
        });
      }
    });
  }

  clearTemp(): void {
    HistoryStore.clearTemp().then(() => {
      promptAction.showToast({ message: '临时文件已清理' });
    }).catch(() => {
      promptAction.showToast({ message: '没有需要清理的临时文件' });
    });
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        M3TopBar({ title: '设置', showBack: true, actions: (): void => {} })

        // 外观
        Column({ space: 12 }) {
          Text('外观').fontSize(15).fontWeight(FontWeight.Medium).fontColor(palette().primary)
          Row() {
            Text('深色模式').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
          }
          Row({ space: 8 }) {
            this.modeOption(0, '跟随系统')
            this.modeOption(1, '浅色')
            this.modeOption(2, '深色')
          }
          Row() {
            Text('主题色').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
          }
          Row({ space: 14 }) {
            ForEach(AppTheme.SEEDS, (s: SeedOption) => {
              Circle({ width: 34, height: 34 })
                .fill(this.seedColor(s.key))
                .stroke(this.seed === s.key ? palette().onSurface : Color.Transparent)
                .strokeWidth(3)
                .onClick(() => {
                  this.setSeed(s.key);
                })
            }, (s: SeedOption) => s.key)
          }
        }
        .width('100%')
        .padding(16)
        .borderRadius(18)
        .backgroundColor(palette().surfaceContainer)

        // 券商成交模板
        Column({ space: 12 }) {
          Text('券商成交模板').fontSize(15).fontWeight(FontWeight.Medium).fontColor(palette().primary)
          Text('券商 App「历史成交」截图按模板还原为六列（成交日期 / 证券名称 / 证券编码 / 价格 / 数量 / 成交额）。表头预设（同花顺 / 东方财富 / 通达信）仅作匹配候选，未经真实券商截图逐一验证，请核对复核队列。')
            .fontSize(12).fontColor(palette().onSurfaceVariant)
          Row() {
            Text('证券编码口径').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
          }
          Row({ space: 8 }) {
            this.codeLengthOption(6, '6 位（A 股）')
            this.codeLengthOption(5, '5 位')
            this.codeLengthOption(4, '4 位')
            this.codeLengthOption(3, '3 位')
          }
          Row({ space: 8 }) {
            Text('输出方向列').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
            Text(this.directionColumn ? '开' : '关').fontSize(13).fontColor(palette().onSurfaceVariant)
            Toggle({ type: ToggleType.Switch, isOn: this.directionColumn })
              .selectedColor(palette().primary)
              .onChange((on: boolean) => {
                this.saveTemplate(this.codeLength, on, false);
              })
          }
          Text(this.directionColumn ? '额外输出「方向」列（买入 / 卖出）' : '不输出方向列，卖出数量以负数表达')
            .fontSize(12).fontColor(palette().onSurfaceVariant)
          Row() {
            Text('清除列冲突的记忆选择').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
            Text('清除').fontSize(13).fontColor(palette().primary)
              .onClick(() => {
                this.saveTemplate(this.codeLength, this.directionColumn, true);
                promptAction.showToast({ message: '已清除，重新识别后生效' });
              })
          }
          .height(44)
        }
        .width('100%')
        .padding(16)
        .borderRadius(18)
        .backgroundColor(palette().surfaceContainer)

        // 数据
        Column({ space: 12 }) {
          Text('数据（全部保存在本机）').fontSize(15).fontWeight(FontWeight.Medium).fontColor(palette().primary)
          Row() {
            Text('清除历史记录').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
            Text('›').fontSize(16).fontColor(palette().onSurfaceVariant)
              .onClick(() => {
                this.confirmClearHistory();
              })
          }
          .height(44)
          .onClick(() => {
            this.confirmClearHistory();
          })
          Divider().color(palette().outlineVariant)
          Row() {
            Text('清理临时文件（原图副本）').fontSize(15).fontColor(palette().onSurface).layoutWeight(1)
            Text('›').fontSize(16).fontColor(palette().onSurfaceVariant)
          }
          .height(44)
          .onClick(() => {
            this.clearTemp();
          })
        }
        .width('100%')
        .padding(16)
        .borderRadius(18)
        .backgroundColor(palette().surfaceContainer)

        // 关于 / 离线声明
        Column({ space: 10 }) {
          Text('关于').fontSize(15).fontWeight(FontWeight.Medium).fontColor(palette().primary)
          Text('离线表格转换器 v2.0.0')
            .fontSize(15).fontColor(palette().onSurface)
          Text('一款完全离线的鸿蒙原生应用：把相册中的表格图片转换为可编辑的 Excel 文件。')
            .fontSize(13).fontColor(palette().onSurfaceVariant)
          Column({ space: 6 }) {
            Text('🛡 离线与隐私声明').fontSize(14).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
            Text('· 应用未申请任何权限（requestPermissions 为空，无互联网权限）').fontSize(12).fontColor(palette().onSurfaceVariant)
            Text('· OCR 由系统端侧能力本地执行，全程不联网').fontSize(12).fontColor(palette().onSurfaceVariant)
            Text('· 券商成交截图按模板还原，复核队列标注待处理 / 对账不符 / 重复记录，不静默改数').fontSize(12).fontColor(palette().onSurfaceVariant)
            Text('· 图片、识别结果、Excel 文件仅保存在手机本地').fontSize(12).fontColor(palette().onSurfaceVariant)
            Text('· 无账号体系、无遥测、无崩溃上报、无广告').fontSize(12).fontColor(palette().onSurfaceVariant)
          }
          .padding(12)
          .borderRadius(12)
          .backgroundColor(palette().primaryContainer)
        }
        .width('100%')
        .padding(16)
        .borderRadius(18)
        .backgroundColor(palette().surfaceContainer)
      }
      .padding({ left: 16, right: 16, bottom: 40 })
      .width('100%')
    }
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .backgroundColor(palette().background)
  }

  @Builder
  codeLengthOption(length: number, label: string) {
    Text(label)
      .fontSize(13)
      .fontColor(this.codeLength === length ? palette().onPrimaryContainer : palette().onSurfaceVariant)
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .borderRadius(100)
      .backgroundColor(this.codeLength === length ? palette().primaryContainer : palette().surfaceVariant)
      .onClick(() => {
        this.saveTemplate(length, this.directionColumn, false);
        promptAction.showToast({ message: '已保存，重新识别后生效' });
      })
  }

  @Builder
  modeOption(mode: number, label: string) {
    Text(label)
      .fontSize(13)
      .fontColor(this.colorMode === mode ? palette().onPrimaryContainer : palette().onSurfaceVariant)
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .borderRadius(100)
      .backgroundColor(this.colorMode === mode ? palette().primaryContainer : palette().surfaceVariant)
      .onClick(() => {
        this.setColorMode(mode);
      })
  }

  seedColor(key: string): string {
    if (key === 'blue') {
      return '#0B57D0';
    }
    if (key === 'green') {
      return '#146C2E';
    }
    if (key === 'purple') {
      return '#5B4FCF';
    }
    return '#00707E';
  }
}
