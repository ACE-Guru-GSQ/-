# 离线表格转换器（Offline Image to Excel）

一款 **完全离线** 的 HarmonyOS 原生应用：把手机相册中的表格图片转换为真正可编辑的 **.xlsx** Excel 文件。

> 核心理念：不是提取图片文字，而是**还原表格结构**——行、列、单元格、合并、空白格全部真实重建。

## 功能

| 能力 | 说明 |
| --- | --- |
| 相册导入 | 调用系统相册选择器（最小权限方式，应用零权限申请），单选/多选 |
| 拍照导入 | 系统相机拍照后直接进入识别流程 |
| 本地 OCR | HarmonyOS：系统端侧文字识别（CoreVisionKit）；Android：**RapidOCR**（onnxruntime 端侧推理，PP-OCRv3 模型随 APK 打包，复用 RapidAI 生态成熟原生实现）。简体中文/英文/数字/日期/金额 |
| 表格结构还原 | Android 优先走 **RapidTable SLANet 端侧模型**（结构与文本匹配后接入既有编辑/导出链路，低置信度自动回退几何算法）；两平台均保留边框网格模式（检测表格线）+ 无框文本流模式（行聚类+列带分析），一图多表、标题、表头、合并单元格、空白格重建 |
| 可编辑表格 | 点选编辑、增删行列、合并/拆分、撤销/恢复、低置信度高亮 |
| XLSX 导出 | 零依赖自研 OOXML 生成器（真正 .xlsx，非 CSV 改后缀），多工作表/合并/数字/日期/百分比样式/自动列宽 |
| 三种导出方式 | 每图一工作表 / 多图合并一表 / 每图单独文件 |
| 本地历史 | 任务记录、重新打开编辑、本地文件管理，全部数据保存在手机 |

## 完全离线承诺

- `module.json5` 中 **`requestPermissions: []`** —— 应用不申请任何权限，包括互联网权限
- OCR 由系统端侧能力本地执行；图片、识别结果、导出文件全部保存在手机本地
- 无账号、无遥测、无崩溃上报、无广告、无第三方运行时依赖（`oh-package.json5` 的 dependencies 为空）
- 详见 [docs/OFFLINE_SECURITY.md](docs/OFFLINE_SECURITY.md)

## 工程结构

```
├── AppScope/                     应用级配置与图标
├── entry/src/main/ets/
│   ├── core/                     核心算法（纯 TypeScript，与 UI 无关，可在 Node 中测试）
│   │   ├── model/Types.ets       数据模型
│   │   ├── util/Geom.ets         几何工具
│   │   ├── text/ValueParser.ets  数字/日期/金额解析 → Excel 序列值
│   │   ├── table/                表格结构还原引擎 / 编辑操作 / 网格转换 / 多图导出规划
│   │   └── xlsx/                 ZIP(STORE+CRC32) + OOXML 写入器
│   ├── service/                  相册/相机导入、图像预处理、OCR 适配、流水线、历史、导出
│   ├── pages/                    首页 / 识别页 / 表格编辑 / 历史 / 本地文件 / 设置
│   └── common/                   Material Design 3 主题与组件库
├── tests/                        Node 单元测试 + 集成测试 + 独立 Python XLSX 交叉验证器
├── scripts/verify_xlsx.py        独立验证器（zipfile + xml.etree + openpyxl）
└── docs/                         产品/架构/安全/算法/测试/兼容性/用户手册等文档
```

## 运行测试（无需鸿蒙环境）

核心算法与 UI 无关，同一份源码既参与鸿蒙编译，也在 Node 中直接运行测试：

```bash
node tests/run.mjs          # 85 项单元/集成测试 + 独立 Python 交叉验证 + 设备层类型检查 + 离线审计
python3 scripts/verify_xlsx.py tests/out/*.xlsx   # 独立验证生成的 XLSX
```

测试覆盖：表格结构还原（有框/无框/一图多表/标题/表头/合并/空白格）、编辑操作、数值/日期解析（含 Excel 1900 序列与闰年缺陷）、ZIP 结构（CRC32 向量）、OOXML 内容，并用 openpyxl 独立重开验证值/类型/合并/空白。

## 构建与安装

**云端构建已验证**：GitHub Actions 每次提交真实执行 `hvigorw assembleHap`（HarmonyOS）与 `gradlew assembleDebug`（Android）并上传产物；正式发布见 [Releases](https://github.com/ACE-Guru-GSQ/-/releases)（HAP + APK + checksums.sha256；v1.2.0 起采用 RapidOCR/RapidTable 复用策略），历史版本 [v1.1.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.1.0)、[v1.0.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.0.0)。

本地构建使用 DevEco Studio（5.0+，API 12 / HarmonyOS NEXT）：

1. `File → Open` 打开本仓库根目录
2. 等待 hvigor 同步（本工程零第三方依赖，无需额外下载包）
3. `Build → Build Hap(s)/APP(s) → Build Hap(s)` 生成 HAP
4. 真机安装需要签名：在 DevEco 中登录华为开发者账号后使用自动签名，或在 AGC 生成调试证书/Profile（见 docs/DEVICE_COMPATIBILITY.md）

## Android 平台（v1.1.0 新增；v1.2.0 改用开源复用）

`android/` 为 Kotlin + Gradle 工程：`core`（纯 Kotlin 核心算法 + RapidTable 移植，97 项 JUnit 测试，含 SLANet 真模型推理差分验证）与 `app`
（相册/拍照导入、**RapidOCR 端侧 OCR**（RapidAI OcrLibrary AAR 原生实现 + onnxruntime）、RapidTable 表格结构模型、编辑、历史、XLSX 导出；14 项 JUnit 测试含 OCR 测试替身）。不申请任何权限。

```bash
cd android && ./gradlew --no-daemon :core:test :app:testDebugUnitTest assembleDebug lint   # JDK 17 + Android SDK 34
```

产物 `app/build/outputs/apk/debug/app-debug.apk`；CI 校验脚本 `scripts/ci_verify_apk.sh`（签名/包名/无网络权限/SHA256）。
第三方组件与模型的署名、许可证与校验清单见 [licenses/THIRD_PARTY.md](licenses/THIRD_PARTY.md)；HarmonyOS 端 ONNX 模型复用研究见 [docs/ONNX_HARMONYOS_RESEARCH.md](docs/ONNX_HARMONYOS_RESEARCH.md)。

## 质量审计

最终双平台交付报告：[docs/FINAL_DELIVERY.md](docs/FINAL_DELIVERY.md)；历史任务验收矩阵：[docs/HISTORY_ACCEPTANCE_MATRIX.md](docs/HISTORY_ACCEPTANCE_MATRIX.md)。

v1.1.0 最终质量审计（历史任务验收矩阵、审查、修复、测试、交付状态）见 [FINAL_AUDIT_REPORT.md](FINAL_AUDIT_REPORT.md)。

## 兼容性与验证状态

最低支持：HarmonyOS NEXT（API 12）。各能力真机验证状态**如实标注**在
[docs/DEVICE_COMPATIBILITY.md](docs/DEVICE_COMPATIBILITY.md)——未经真机验证的项目一律标为"未验证"，不宣称已通过。

## License

MIT

## Windows 桌面版（v2.0 新增）

- 技术栈：Compose Multiplatform Desktop 1.13.0（JVM，Kotlin 2.4.20）+ RapidOCR4j 1.0.3（Apache-2.0，ONNX Runtime 1.18 + OpenCV，PP-OCRv4 模型随包）；核心算法与 Android 共用仓库根 `shared/`（不为桌面单独复制一份核心）。
- 产物：GitHub Release 中的 `offline-table-converter-vX.Y.Z-windows-portable.zip`（**解压即用**：解压后运行 `OfflineTableConverter\OfflineTableConverter.exe`，内含运行时，无需安装 Java）与可选的 `…-windows-setup.msi`；校验值见 `checksums-windows.sha256`。
- 使用：拖拽图片到窗口 / 「导入图片」/ 「粘贴剪贴板」（截图后直接粘贴）→ 自动识别 → 在表格中点击单元格修改、处理列冲突 → 「导出…」选择 Excel（.xlsx）或 CSV。
- 完全离线：无网络栈代码、无更新器 / 遥测 / 账号、不开 HTTP 接口（`node scripts/consistency_check.mjs` 第 13 节对桌面源码做静态扫描）。数据目录 `%LOCALAPPDATA%\OfflineTableConverter\`（历史任务 + 设置），设置页提供「清除全部数据」。
- **未签名**：可执行文件没有代码签名证书，首次运行 Windows SmartScreen 会提示"已保护你的电脑"，需选择「更多信息 → 仍要运行」。这是未购买签名证书的如实结果，不是安全问题的信号。
- 验证边界（如实标注）：CI 在 Windows 运行器上完成真实编译、核心测试（含 SLANet 真实推理）与 RapidOCR4j 推理冒烟测试；**未在真实用户桌面做断网首次 OCR / 安装 / 拖拽交互的人工验收**，RapidOCR4j 的实际耗时与内存占用未测量。
