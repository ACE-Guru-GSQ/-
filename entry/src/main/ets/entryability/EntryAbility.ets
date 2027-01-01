import { AbilityConstant, Configuration, ConfigurationConstant, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { UIAbility } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { AppTheme } from '../common/Theme';

const DOMAIN: number = 0x0100;
const TAG: string = 'OITX';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
    // 初始化主题（读取系统深浅色）
    AppTheme.init(this.context.config);
    hilog.info(DOMAIN, TAG, '应用启动（完全离线模式，无任何网络权限）');
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(DOMAIN, TAG, '首页加载失败: %{public}s', JSON.stringify(err));
        return;
      }
      hilog.info(DOMAIN, TAG, '首页加载完成');
    });
  }

  /** 系统 配置变化（深浅色切换等）→ 同步主题 */
  onConfigurationUpdate(newConfig: Configuration): void {
    AppTheme.onConfigChange(newConfig);
  }
}
