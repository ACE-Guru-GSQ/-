/**
 * Material Design 3 主题系统（鸿蒙 ArkUI 实现）。
 *
 * 提供 Google Material Design 3 风格的色彩令牌（浅色/深色两套）与
 * 4 种种子色。跟随系统深色模式，可在设置中覆盖。
 */
import { Configuration, ConfigurationConstant } from '@kit.AbilityKit';
import { common } from '@kit.AbilityKit';

export interface Palette {
  primary: string;
  onPrimary: string;
  primaryContainer: string;
  onPrimaryContainer: string;
  secondaryContainer: string;
  onSecondaryContainer: string;
  surface: string;
  onSurface: string;
  surfaceContainer: string;
  surfaceVariant: string;
  onSurfaceVariant: string;
  outline: string;
  outlineVariant: string;
  background: string;
  error: string;
  lowConf: string;
  lowConfBg: string;
  /** v2.0 复核状态：对账不符行底色 */
  errorContainer: string;
}

export interface SeedOption {
  key: string;
  label: string;
  light: Palette;
  dark: Palette;
}

export class AppTheme {
  private static dark: boolean = false;
  private static seedKey: string = 'blue';

  static init(config: Configuration | undefined): void {
    if (config && config.colorMode === ConfigurationConstant.ColorMode.COLOR_MODE_DARK) {
      AppTheme.dark = true;
    } else {
      AppTheme.dark = false;
    }
    AppTheme.sync();
  }

  static onConfigChange(config: Configuration): void {
    const forced = AppStorage.get<number>('forceColorMode');
    if (forced === undefined || forced === 0) {
      AppTheme.dark = config.colorMode === ConfigurationConstant.ColorMode.COLOR_MODE_DARK;
      AppTheme.sync();
    }
  }

  static setDark(dark: boolean): void {
    AppTheme.dark = dark;
    AppTheme.sync();
  }

  static isDark(): boolean {
    return AppTheme.dark;
  }

  static setSeed(key: string): void {
    AppTheme.seedKey = key;
    AppTheme.sync();
  }

  static currentSeed(): string {
    return AppTheme.seedKey;
  }

  private static sync(): void {
    AppStorage.setOrCreate('appIsDark', AppTheme.dark);
    AppStorage.setOrCreate('appSeed', AppTheme.seedKey);
    AppStorage.setOrCreate('appThemeVersion', (AppStorage.get<number>('appThemeVersion') ?? 0) + 1);
  }

  /** 用户强制深浅色（设置页）：0 跟随系统 / 1 浅色 / 2 深色 */
  static applyColorModeSetting(context: common.UIAbilityContext, mode: number): void {
    AppStorage.setOrCreate('forceColorMode', mode);
    const appCtx = context.getApplicationContext();
    if (mode === 1) {
      appCtx.setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_LIGHT);
      AppTheme.setDark(false);
    } else if (mode === 2) {
      appCtx.setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_DARK);
      AppTheme.setDark(true);
    } else {
      appCtx.setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET);
      const ctx = context as common.UIAbilityContext;
      const cfg = ctx.config;
      AppTheme.setDark(cfg !== undefined && cfg.colorMode === ConfigurationConstant.ColorMode.COLOR_MODE_DARK);
    }
  }

  static palette(): Palette {
    for (const seed of AppTheme.SEEDS) {
      if (seed.key === AppTheme.seedKey) {
        return AppTheme.dark ? seed.dark : seed.light;
      }
    }
    return AppTheme.dark ? AppTheme.SEEDS[0].dark : AppTheme.SEEDS[0].light;
  }

  // 4 种种子色 × 浅色/深色（Material Design 3 风格令牌）
  static readonly SEEDS: SeedOption[] = [
    {
      key: 'blue',
      label: '蓝',
      light: {
        primary: '#0B57D0', onPrimary: '#FFFFFF', primaryContainer: '#D3E3FD', onPrimaryContainer: '#041E49',
        secondaryContainer: '#E1E8F5', onSecondaryContainer: '#1A1C1E',
        surface: '#FFFFFF', onSurface: '#1F1F1F', surfaceContainer: '#F0F4F9',
        surfaceVariant: '#EEF1F5', onSurfaceVariant: '#444746',
        outline: '#C4C7C5', outlineVariant: '#E2E3E1', background: '#F8FAFD',
        error: '#B3261E', lowConf: '#B45309', lowConfBg: '#FEF3C7', errorContainer: '#F9DEDC'
      },
      dark: {
        primary: '#A8C7FA', onPrimary: '#062E6F', primaryContainer: '#0842A0', onPrimaryContainer: '#D3E3FD',
        secondaryContainer: '#2D3140', onSecondaryContainer: '#E2E8F1',
        surface: '#131314', onSurface: '#E3E3E3', surfaceContainer: '#1B1B1D',
        surfaceVariant: '#222225', onSurfaceVariant: '#C4C7C5',
        outline: '#8E918F', outlineVariant: '#444746', background: '#0F0F10',
        error: '#F2B8B5', lowConf: '#FBBF24', lowConfBg: '#3A2E10', errorContainer: '#410E0B'
      }
    },
    {
      key: 'green',
      label: '绿',
      light: {
        primary: '#146C2E', onPrimary: '#FFFFFF', primaryContainer: '#C4EED0', onPrimaryContainer: '#072711',
        secondaryContainer: '#DFE7DC', onSecondaryContainer: '#1A1C1A',
        surface: '#FFFFFF', onSurface: '#1B1C1A', surfaceContainer: '#F1F4EF',
        surfaceVariant: '#EDEFEA', onSurfaceVariant: '#444744',
        outline: '#C5C8C2', outlineVariant: '#E3E4DF', background: '#F7FAF5',
        error: '#B3261E', lowConf: '#B45309', lowConfBg: '#FEF3C7', errorContainer: '#F9DEDC'
      },
      dark: {
        primary: '#97D495', onPrimary: '#0E3818', primaryContainer: '#1B5123', onPrimaryContainer: '#C4EED0',
        secondaryContainer: '#333730', onSecondaryContainer: '#E1E4DC',
        surface: '#131412', onSurface: '#E3E4E0', surfaceContainer: '#1B1D1A',
        surfaceVariant: '#222420', onSurfaceVariant: '#C5C8C2',
        outline: '#8F928C', outlineVariant: '#444744', background: '#0F100E',
        error: '#F2B8B5', lowConf: '#FBBF24', lowConfBg: '#3A2E10', errorContainer: '#410E0B'
      }
    },
    {
      key: 'purple',
      label: '紫',
      light: {
        primary: '#5B4FCF', onPrimary: '#FFFFFF', primaryContainer: '#E3DEFF', onPrimaryContainer: '#17056B',
        secondaryContainer: '#E7E3F6', onSecondaryContainer: '#1B1B1F',
        surface: '#FFFFFF', onSurface: '#1C1B1F', surfaceContainer: '#F3F1FA',
        surfaceVariant: '#EFEDF5', onSurfaceVariant: '#46464F',
        outline: '#C7C5D0', outlineVariant: '#E4E2EB', background: '#F9F8FC',
        error: '#B3261E', lowConf: '#B45309', lowConfBg: '#FEF3C7', errorContainer: '#F9DEDC'
      },
      dark: {
        primary: '#C3BCFF', onPrimary: '#241273', primaryContainer: '#3D31B0', onPrimaryContainer: '#E3DEFF',
        secondaryContainer: '#32303C', onSecondaryContainer: '#E4E1EE',
        surface: '#141318', onSurface: '#E5E1E9', surfaceContainer: '#1C1A21',
        surfaceVariant: '#232228', onSurfaceVariant: '#C7C5D0',
        outline: '#918F9A', outlineVariant: '#46464F', background: '#100F14',
        error: '#F2B8B5', lowConf: '#FBBF24', lowConfBg: '#3A2E10', errorContainer: '#410E0B'
      }
    },
    {
      key: 'teal',
      label: '青',
      light: {
        primary: '#00707E', onPrimary: '#FFFFFF', primaryContainer: '#B4EBFF', onPrimaryContainer: '#001F26',
        secondaryContainer: '#DCE8EA', onSecondaryContainer: '#191C1D',
        surface: '#FFFFFF', onSurface: '#1A1C1D', surfaceContainer: '#EFF4F5',
        surfaceVariant: '#ECF0F1', onSurfaceVariant: '#43474A',
        outline: '#C3C8CB', outlineVariant: '#E1E4E6', background: '#F7FAFB',
        error: '#B3261E', lowConf: '#B45309', lowConfBg: '#FEF3C7', errorContainer: '#F9DEDC'
      },
      dark: {
        primary: '#5AD5EC', onPrimary: '#003642', primaryContainer: '#005061', onPrimaryContainer: '#B4EBFF',
        secondaryContainer: '#2E3234', onSecondaryContainer: '#DFE5E7',
        surface: '#121415', onSurface: '#E2E4E5', surfaceContainer: '#1A1C1E',
        surfaceVariant: '#212426', onSurfaceVariant: '#C3C8CB',
        outline: '#8D9295', outlineVariant: '#43474A', background: '#0E1011',
        error: '#F2B8B5', lowConf: '#FBBF24', lowConfBg: '#3A2E10', errorContainer: '#410E0B'
      }
    }
  ];
}
