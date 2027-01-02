/**
 * Material Design 3 风格可复用组件（鸿蒙 ArkUI 原生实现）。
 * 令牌配色来自 Theme.palette()，随深浅色与种子色联动。
 */
import { router } from '@kit.ArkUI';
import { AppTheme } from './Theme';
import type { Palette } from './Theme';

/** 当前页面调色板助手 */
export function palette(): Palette {
  return AppTheme.palette();
}

@Builder
function emptyBuilder() {
}

@Component
export struct M3FilledButton {
  @Prop label: string = '';
  @Prop isEnabled: boolean = true;
  @State pressed: boolean = false;
  onPressed: () => void = () => {};

  build() {
    Text(this.label)
      .fontSize(16)
      .fontWeight(FontWeight.Medium)
      .fontColor(this.isEnabled ? palette().onPrimary : palette().onSurfaceVariant)
      .textAlign(TextAlign.Center)
      .maxLines(1)
      .padding({ left: 24, right: 24, top: 13, bottom: 13 })
      .borderRadius(100)
      .backgroundColor(this.isEnabled ? palette().primary : palette().surfaceVariant)
      .opacity(this.pressed && this.isEnabled ? 0.88 : 1)
      .scale({ x: this.pressed ? 0.98 : 1, y: this.pressed ? 0.98 : 1 })
      .animation({ duration: 130, curve: Curve.EaseOut })
      .onTouch((event: TouchEvent) => {
        if (event.type === TouchType.Down) {
          this.pressed = true;
        } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
          this.pressed = false;
          if (event.type === TouchType.Up && this.isEnabled) {
            this.onPressed();
          }
        }
      })
      .constraintSize({ minWidth: 120 })
  }
}

@Component
export struct M3TonalButton {
  @Prop label: string = '';
  @Prop isEnabled: boolean = true;
  @State pressed: boolean = false;
  onPressed: () => void = () => {};

  build() {
    Text(this.label)
      .fontSize(15)
      .fontWeight(FontWeight.Medium)
      .fontColor(this.isEnabled ? palette().onSecondaryContainer : palette().onSurfaceVariant)
      .padding({ left: 20, right: 20, top: 11, bottom: 11 })
      .borderRadius(100)
      .backgroundColor(this.isEnabled ? palette().secondaryContainer : palette().surfaceVariant)
      .opacity(this.pressed ? 0.9 : 1)
      .scale({ x: this.pressed ? 0.98 : 1, y: this.pressed ? 0.98 : 1 })
      .animation({ duration: 130, curve: Curve.EaseOut })
      .onTouch((event: TouchEvent) => {
        if (event.type === TouchType.Down) {
          this.pressed = true;
        } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
          this.pressed = false;
          if (event.type === TouchType.Up && this.isEnabled) {
            this.onPressed();
          }
        }
      })
  }
}

@Component
export struct M3TextButton {
  @Prop label: string = '';
  onPressed: () => void = () => {};
  @State pressed: boolean = false;

  build() {
    Text(this.label)
      .fontSize(15)
      .fontWeight(FontWeight.Medium)
      .fontColor(palette().primary)
      .padding({ left: 14, right: 14, top: 10, bottom: 10 })
      .borderRadius(100)
      .backgroundColor(this.pressed ? palette().surfaceVariant : Color.Transparent)
      .onTouch((event: TouchEvent) => {
        if (event.type === TouchType.Down) {
          this.pressed = true;
        } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
          this.pressed = false;
          if (event.type === TouchType.Up) {
            this.onPressed();
          }
        }
      })
  }
}

@Component
export struct M3Card {
  @Prop selected: boolean = false;
  @Prop paddingV: number = 16;
  @BuilderParam slotContent: () => void = emptyBuilder;
  onCardTap: () => void = () => {};
  @State pressed: boolean = false;

  build() {
    Column() {
      this.slotContent()
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
    .padding(this.paddingV)
    .borderRadius(20)
    .backgroundColor(this.selected ? palette().primaryContainer : palette().surfaceContainer)
    .border({ width: this.selected ? 2 : 1, color: this.selected ? palette().primary : palette().outlineVariant })
    .opacity(this.pressed ? 0.93 : 1)
    .animation({ duration: 130, curve: Curve.EaseOut })
    .onTouch((event: TouchEvent) => {
      if (event.type === TouchType.Down) {
        this.pressed = true;
      } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
        this.pressed = false;
        if (event.type === TouchType.Up) {
          this.onCardTap();
        }
      }
    })
  }
}

@Component
export struct M3TopBar {
  @Prop title: string = '';
  @Prop showBack: boolean = true;
  @BuilderParam actions: () => void = emptyBuilder;
  onBack: () => void = () => {
    routerBack();
  };

  build() {
    Row({ space: 8 }) {
      if (this.showBack) {
        Text('←')
          .fontSize(24)
          .fontColor(palette().onSurface)
          .width(44)
          .height(44)
          .textAlign(TextAlign.Center)
          .borderRadius(22)
          .backgroundColor(palette().surfaceVariant)
          .onClick(() => {
            this.onBack();
          })
      }
      Text(this.title)
        .fontSize(20)
        .fontWeight(FontWeight.Medium)
        .fontColor(palette().onSurface)
        .layoutWeight(1)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
      this.actions()
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 12, bottom: 12 })
  }
}

@Component
export struct M3Chip {
  @Prop label: string = '';
  @Prop tone: number = 0; // 0 中性 1 主色 2 错误 3 警示
  onChipTap: () => void = () => {};

  build() {
    Text(this.label)
      .fontSize(12)
      .fontWeight(FontWeight.Medium)
      .fontColor(this.tone === 1 ? palette().onPrimaryContainer
        : this.tone === 2 ? palette().error
          : this.tone === 3 ? palette().lowConf : palette().onSurfaceVariant)
      .padding({ left: 10, right: 10, top: 5, bottom: 5 })
      .borderRadius(8)
      .backgroundColor(this.tone === 1 ? palette().primaryContainer
        : this.tone === 2 ? palette().surfaceVariant
          : this.tone === 3 ? palette().lowConfBg : palette().surfaceVariant)
      .onClick(() => {
        this.onChipTap();
      })
  }
}

@Component
export struct M3Empty {
  @Prop icon: string = '📋';
  @Prop title: string = '';
  @Prop desc: string = '';

  build() {
    Column({ space: 10 }) {
      Text(this.icon).fontSize(44)
      Text(this.title).fontSize(17).fontWeight(FontWeight.Medium).fontColor(palette().onSurface)
      Text(this.desc).fontSize(13).fontColor(palette().onSurfaceVariant).textAlign(TextAlign.Center)
    }
    .width('100%')
    .padding({ top: 60, bottom: 60 })
    .alignItems(HorizontalAlign.Center)
  }
}

/** 返回上一页；无上一页时回到首页（所有子页面的顶栏返回按钮共用） */
export function routerBack(): void {
  try {
    router.back();
  } catch (e) {
    // 当前栈无页面可返回时回到首页
    try {
      router.replaceUrl({ url: 'pages/Index' });
    } catch (e2) {
      // 忽略：已处于首页
    }
  }
}
