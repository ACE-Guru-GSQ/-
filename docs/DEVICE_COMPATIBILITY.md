# 设备兼容性矩阵（DEVICE_COMPATIBILITY）

> 原则：区分"理论支持 / 编译通过 / 模拟器验证 / 真机验证"，**不编造验证结果**。

## 一、目标平台

| 项 | 值 | 依据 |
| --- | --- | --- |
| 运行时 | HarmonyOS（NEXT） | build-profile `runtimeOS: "HarmonyOS"` |
| 最低 API | 12（compatibleSdkVersion 5.0.0(12)） | 所用系统 API 的最低版本 |
| 设备 | phone / tablet | module.json5 deviceTypes |
| Stage 模型 | 是 | apiType: stageMode |

## 二、能力矩阵（API 理论支持，均按官方 API 12 文档接入）

| 能力 | API | 理论支持 | 编译通过 | 模拟器验证 | 真机验证 |
| --- | --- | --- | --- | --- | --- |
| PhotoViewPicker 相册选择 | MediaLibraryKit | ✔(API10+) | ✔(CI 编译) | 未验证 | 未验证 |
| cameraPicker 拍照 | CameraKit | ✔(API12+) | ✔(CI 编译) | 未验证 | 未验证 |
| 端侧文字识别 textRecognition | CoreVisionKit | ✔(API12+) | ✔(CI 编译) | 未验证 | 未验证 |
| PixelMap rotate/scale/flip | ImageKit | ✔(API9+) | ✔(CI 编译) | 未验证 | 未验证 |
| DocumentViewPicker.save | CoreFileKit picker | ✔(API10+) | ✔(CI 编译) | 未验证 | 未验证 |
| fileIo 读写/列目录 | CoreFileKit | ✔(API9+) | ✔(CI 编译) | 未验证 | 未验证 |
| preferences/util | ArkData/ArkTS | ✔ | ✔(CI 编译) | 未验证 | 未验证 |
| ArkUI 声明式组件 | ArkUI | ✔ | ✔(CI 编译) | 未验证 | 未验证 |

> **v1.1.0 审计轮状态**：本轮改动（OCR 引擎生命周期、词级坐标归一化、历史存储重构、编辑页渲染等）
> 已通过 81 项 Node 测试、Python 交叉验证、TypeScript 严格静态检查与 200 项离线审计，
> 已于 2027-01-02 在 GitHub Actions 真实编译通过（run 53248656167 / 53249129874，CompileArkTS + PackageHap），并随 Release v1.1.0 发布 HAP（795,604 字节）。模拟器/真机运行仍未验证。

> **v1.2.0 复用改造轮状态**：HarmonyOS 端运行时代码零改动（仍为 CoreVisionKit + 几何表格还原，零权限、零第三方依赖），
> 仅版本号升为 1.2.0（versionCode 10200）；Node 85 项测试与 228 项一致性审计通过，
> 已于 2027-01-02 在 GitHub Actions 真实编译通过（run 53261849684 / 53262410775，CompileArkTS + PackageHap），
> 并随 Release v1.2.0 发布 HAP（795,604 字节，未签名 debug 构建）。
> Android 端 OCR 换用 RapidOCR（onnxruntime 端侧，模型随 APK 打包）、表格结构接入 RapidTable SLANet 模型，
> 模拟器/真机运行两平台均仍未验证（RapidOCR 识别质量与 SLANet 还原效果需真机确认）。

**编译验证状态（v1.0.0，2027-01-02）**：GitHub Actions 云端 Runner 已完成
**真实 hvigor 编译并生成 HAP**（commandline-tools-linux-x64 5.0.5.200，hvigor 5.10.3，
JDK 17；`hvigorw assembleHap` BUILD SUCCESSFUL；产物 entry-default-unsigned.hap
695,971 字节，SHA256 `de88a075…8173`，见 Release v1.0.0）。ArkTS 层 67 项严格编译
错误已全部修复（详见 DELIVERY_REPORT_v1.0.0.md §5 修复历程）。模拟器/真机运行仍未验证。

## 三、真机验证前置条件（需要用户提供）

1. 华为开发者账号（AGC），用于创建项目/应用（bundleName: com.oitx.tableconverter）；
2. 调试设备 UDID 注册 + 调试 Profile/证书（DevEco 自动签名最简）；
3. HarmonyOS NEXT（API 12+）真机一台。

## 四、验证记录（填写区）

真机测试完成后在此记录：设备型号 / 系统版本 / 用例编号（TEST_PLAN §五）/ 结果 / 截图索引。

## 五、已知风险

- OCR 端侧服务在不同设备 ROM 上的字段差异 → 适配器多形态归一化 + 降级路径兜底；
- 大图（>12MP）内存峰值 → 限幅解码 2400 → 缩放 1600 两段式；
- 6 小时长会话构建环境限制 → 与本项目功能无关，见交付报告。
