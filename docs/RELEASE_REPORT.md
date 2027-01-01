# 离线表格转换器 v1.1.0 — 发布说明（HarmonyOS + Android）

把相册或拍照得到的表格图片**完全离线**转换为可编辑的 Excel（.xlsx）。不联网、不申请任何权限，文字识别在本机完成，所有数据仅保存在应用私有目录。

## 本版新增
- **Android 平台**（新）：相册/拍照导入 → 预处理 → ML Kit 端侧 OCR（中文模型随安装包打包）→ 表格还原 → 编辑 → 历史 → XLSX 导出，功能与 HarmonyOS 对等。
- 双平台 CI：PR 同时真实编译 HAP 与 APK，并校验产物；Release 附带 `checksums.sha256`。

## 本版修复（HarmonyOS，详见 `FINAL_AUDIT_REPORT.md`）
- OCR 引擎未初始化导致识别失败；坐标只在词级导致有框/无框表格还原从未生效（两项 P0）。
- 导出每张表多一行空白、EXIF 方向映射错误、工作表名不符合 Excel 限制、1900 年日期序列值、返回按钮无响应、合并单元格错位、历史数据缺少路径校验与损坏修复等。

## 版本与环境
| 项 | HarmonyOS | Android |
| --- | --- | --- |
| 版本 | 1.1.0（versionCode 10100） | 1.1.0（versionCode 10100） |
| 产物 | `offline-table-converter-v1.1.0-harmonyos-debug-unsigned.hap` | `offline-table-converter-v1.1.0-android-debug.apk` |
| 构建 | commandline-tools 5.0.5.200 / hvigor 5.10.3 / JDK 17，`hvigorw assembleHap` | Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / JDK 17，`gradlew assembleDebug` |
| 最低系统 | HarmonyOS NEXT（API 12） | Android 7.0（API 24） |
| 签名状态 | **未签名（debug 构建）**：安装真机需在 DevEco Studio 配置调试签名 | **Debug 签名**（CI 自动生成的调试密钥）：可直接安装，非生产签名 |
| OCR | CoreVisionKit 端侧文字识别（系统服务） | ML Kit 端侧文字识别，模型随 APK 打包 |
| 权限 | 无（`requestPermissions: []`） | 无（Manifest 不申请任何权限，已移除依赖隐式合并的网络权限） |

## 安装与使用
### Android
1. 下载 `offline-table-converter-v1.1.0-android-debug.apk` 与 `checksums.sha256`，校验：`sha256sum -c checksums.sha256`。
2. 将 APK 传到手机，点击安装，按系统提示允许"安装未知来源应用"（安装来源，不是应用权限）。
3. 打开应用 → "选择图片"或"拍照" → 自动识别 → 在编辑页核对/修改 → "导出 Excel" → 选择保存位置。
4. 历史记录、本地文件（导出副本）、设置（清空历史/释放原图）均可离线使用。

### HarmonyOS
1. 下载 HAP 与 `checksums.sha256` 并校验。
2. DevEco Studio 打开源码（main 分支），配置调试签名后构建签名包安装；或用 hdc 安装未签名包到官方模拟器验证。

## 已知问题与限制
- 真机/模拟器运行尚未验证（无设备环境），识别质量因图片清晰度而异；无框表格的列归属可能需要手动核对，编辑页会给出提示。
- 系统不提供文字坐标时会降级为单列并提示。
- Android 安装包约 50 MB（含 OCR 模型）。
- HAP 未签名，不能直接安装到普通真机。

🤖 Generated with [Z CLI](https://app.z.ai)
