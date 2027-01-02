# 离线表格转换器 v2.0.0 — 发布说明（HarmonyOS + Android + Windows）

把表格截图**完全离线**转换为可编辑的 Excel（.xlsx）。不联网、不申请任何权限，文字识别在本机完成，所有数据仅保存在应用私有目录。
v2.0.0 新增：券商「历史成交」截图直接整理为六列规范表、导入预览复核、**Windows 桌面版**（解压即用）。

## 本版新增

- **券商成交模板**：识别分支新增 `template` 优先级（空 → 降级 → 模板 → 结构模型 → 有线 → 无框），同花顺 / 东方财富 / 通达信预设（**预设未经真实券商截图验证**）；
  输出六列：成交日期（`yyyy-mm-dd hh:mm:ss` 真日期时间）/ 证券名称 / 证券编码（文本）/ 价格 / 数量（卖出为负）/ 成交额。
- **六条语义规则**：日期时间合并、名称与编码拆分、方向判定（文字 > 颜色红买蓝卖 > 数量符号）、成交额对账（不符标红）、缺年份推断、跨截图去重。
- **导入预览复核**：行状态 待确认 / 不符 / 重复 / 推断；列冲突必须先选定列才能导出；三端 UI 同步接入。
- **Windows 桌面版**：Compose Multiplatform 1.13.0 + RapidOCR4j 1.0.3（Apache-2.0，PP-OCRv4 随包，ONNX Runtime 本地推理）；
  拖拽 / 文件 / 剪贴板导入、忽略区域、单元格编辑、Excel / CSV 导出、本机历史与「清除全部数据」；无网络代码、无更新器 / 遥测 / 账号。
- **单一核心**：Kotlin 核心迁入仓库根 `shared/`，Android 与 Windows 共用同一份源码；ArkTS 核心与 Kotlin 核心以 11 个券商 golden 夹具对拍一致。
- **许可治理**：仅引入 MIT / Apache-2.0 组件（清单与模型 SHA256 见 `licenses/THIRD_PARTY.md`）；构建前审计新增桌面离线扫描、依赖白名单与三端版本一致性检查。

## 版本与环境

| 项 | HarmonyOS | Android | Windows |
| --- | --- | --- | --- |
| 版本 | 2.0.0（versionCode 20000） | 2.0.0（versionCode 20000） | 2.0.0 |
| 产物 | `offline-table-converter-v2.0.0-harmonyos-debug-unsigned.hap` | `offline-table-converter-v2.0.0-android-debug.apk` | `offline-table-converter-v2.0.0-windows-portable.zip`（解压即用）、`…-windows-setup.msi` |
| 构建 | commandline-tools 5.0.5.200 / hvigor / JDK 17，`hvigorw assembleHap` | Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / JDK 17，`assembleDebug` | Gradle 9.9.4 / Kotlin 2.4.20 / JDK 17（jpackage），Windows 运行器 |
| 签名状态 | **未签名**（debug 构建），真机安装需 DevEco 调试签名 | **Debug 签名**（非生产签名） | **未签名**：首次运行 SmartScreen 提示「已保护你的电脑」，需「更多信息 → 仍要运行」 |
| OCR | CoreVisionKit 端侧文字识别 | RapidOCR（OcrLibrary，PP-OCRv3） | RapidOCR4j（PP-OCRv4 det/rec + cls v2.0） |
| 表格结构 | 几何算法 + 券商模板 | SLANet 模型优先（置信度门限）+ 几何回退 + 券商模板 | 同 Android（SLANet，模型 SHA256 校验后加载） |

## 校验值（SHA256）

```
b4fe6ea7ada53ce6f86b6855d09329abbd9e7efd1faf8d0c239c6c0383711935  offline-table-converter-v2.0.0-harmonyos-debug-unsigned.hap
482e5f7da4f8e787531eac62d86317fe0a7acc552ed4813f3f4f29452bf4558a  offline-table-converter-v2.0.0-android-debug.apk
21e1d7e7fd482ce08992df19436f919e847ddd179077981746946ccdd3ccd59d  offline-table-converter-v2.0.0-windows-portable.zip
b993977a447b38a323a0a8764654a637709aa8da266eff1114d3dc951f4954f2  offline-table-converter-v2.0.0-windows-setup.msi
```

## 使用

1. **Windows**：解压便携 zip，运行 `OfflineTableConverter\OfflineTableConverter.exe`（免安装、无需 Java）；把截图拖进窗口或点击「粘贴剪贴板」。
2. **Android**：安装 APK（不申请任何权限）。
3. **HarmonyOS**：用 DevEco Studio 打开本仓库 main 分支配置调试签名后构建安装，或用 hdc 安装未签名包到官方模拟器。

## 已知限制（如实标注）

- 真实券商截图未经批量验证：golden 集为 11 个合成夹具（规格目标 ≥50 张真实截图未达成）。
- Windows 真机验收（断网首次 OCR、拖拽 / 剪贴板交互、MSI 安装）与 RapidOCR4j 的耗时 / 内存未测量；`Windows.Media.Ocr` 兜底引擎未实现。
- Android / HarmonyOS 本轮改动经核心单测与 CI 真实编译，未做真机 / 模拟器运行验证。
- 便携包体积约 273 MB（内含 JRE 运行时、ONNX Runtime、OpenCV 与 OCR / 表格模型），未做体积优化与代码签名。
