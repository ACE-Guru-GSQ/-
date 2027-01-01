/**
 * 全局应用状态（AppStorage 键约定与助手）。
 */
export class AppState {
  static setRunning(running: boolean): void {
    AppStorage.setOrCreate('recognizeRunning', running);
  }

  static isRunning(): boolean {
    return AppStorage.get<boolean>('recognizeRunning') ?? false;
  }

  /** 历史数据版本号，用于跨页刷新 */
  static bumpHistory(): void {
    AppStorage.setOrCreate('historyVersion', (AppStorage.get<number>('historyVersion') ?? 0) + 1);
  }

  static historyVersion(): number {
    return AppStorage.get<number>('historyVersion') ?? 0;
  }
}
