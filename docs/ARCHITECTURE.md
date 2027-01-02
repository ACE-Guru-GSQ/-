# 架构设计（ARCHITECTURE）

## 一、总体架构

```
┌────────────────────────── ArkUI 层（Material Design 3）──────────────────────────┐
│  Index │ Recognize │ TableEdit │ History │ Files │ Settings                      │
└──────────────────────────────────┬───────────────────────────────────────────────┘
                                   │
┌──────────────────────────────────▼───────────────────────────────────────────────┐
│  服务层（device-only，@kit API）                                                   │
│  PhotoImportService  CameraImportService                                          │
│  ImagePreprocessor（方向/缩放/去斜/灰度/Otsu/线条检测）                              │
│  OcrService（CoreVisionKit 适配）   PipelineController（编排/取消/进度）             │
│  HistoryStore（沙箱持久化）          ExportService（保存）                          │
└──────────────────────────────────┬───────────────────────────────────────────────┘
                                   │
┌──────────────────────────────────▼───────────────────────────────────────────────┐
│  core/ 核心算法层（纯 TypeScript，零依赖，零平台 API —— 同一份源码可跑 Node 测试）    │
│  TableStructureEngine │ EditOps │ GridConverter │ MultiImagePlanner               │
│  ValueParser │ Geom │ ZipWriter(STORE+CRC32) │ XlsxWriter(OOXML)                  │
└───────────────────────────────────────────────────────────────────────────────────┘
```

## 二、分层原则

1. **OCR 与表格结构分析严格解耦**：OcrService 只产出 `TextItem[]`（文本+框+置信度），
   表格结构由 TableStructureEngine 独立完成。换 OCR 引擎不影响结构算法。
2. **核心算法零平台依赖**：`core/` 不 import 任何 `@kit`/`@ohos` 模块，语法采用
   "可擦除 TS"（无 enum/namespace），既被 ArkTS 工程编译，也被 Node 直接执行测试——
   **测试的代码就是交付的代码**。
3. **UI 无逻辑**：页面仅做状态编排与渲染，结构操作全部走 `EditOps` 纯函数（不可变更新）。

## 三、识别流水线（PipelineController）

```
beginTask（分配任务目录）→ 读取 URI 字节 → 原图副本存入任务目录
→ 解码(≤2400, editable) → EXIF 方向校正（8 种，先旋转后镜像）→ 缩放(≤1600)
→ 倾斜估计(-6°~6° 投影方差) → 去斜 → 灰度 → Otsu 二值 → 表格线检测（以内容包围盒为基准）
→ OCR（CoreVisionKit：init → recognizeText；词级 cornerPoints → OcrResultNormalizer）
→ RecognitionLogic.buildPageGrid（唯一决策入口）：
   C. OCR 无坐标             → 诚实降级（按行重建，degraded 标记，UI 提示）
   A. OCR 有坐标 + 检测到线  → buildFromLines（网格归属 + 合并识别），失败回退 B
   B. OCR 有坐标 + 无线      → buildFromFlow（行聚类 + 列带分析），附"请核对"提示
   D. 无文本                 → 空网格 + 引导提示
→ 一图多表堆叠 → 缩略图存入任务目录 → completeTask（元信息/网格/警告/索引）
```

单图失败不阻断批次（占位空表 + 警告 + failed 标记）；任意阶段可取消或整体失败 → `discardTask` 整体删除任务目录；
启动时 `sweepOrphans` 清理上次中途退出的孤立目录。图像算法全部位于纯模块 `core/image/ImageAlgorithms.ets`。

## 四、表格结构还原算法

详见 [TABLE_RECOGNITION.md](TABLE_RECOGNITION.md)。要点：
- lines 模式：以检测到的 h/v 线为分割，文本按 **55% 重叠带归属**，跨带即合并单元格；
- flow 模式：行聚类（y 重叠 ≥50%）→ 按行间隙自适应阈值拆表（2.2×行高 与 2.6×典型间隙取大）
  → 列带分析（≥0.6×字高 的纵向空白切分）→ 覆盖矩阵裁剪冲突跨格 → 空白格显式重建；
- 表头启发式：首行数字占比 < 34% 且后行 ≥ 34%。

## 五、XLSX 生成

详见 [XLSX_FORMAT.md](XLSX_FORMAT.md)。零依赖自研：CRC32 + STORE zip + OOXML
（workbook/sheet/styles/rels/docProps），inlineStr 中文、1900 序列日期、百分比格式、
mergeCells、自动列宽。

## 六、数据与持久化

```
filesDir/
├── history/index.json        索引（HistoryTaskMeta[]，经 HistoryCodec.parseIndex 校验）
├── history/<uuid>/meta.json  任务元信息
├── history/<uuid>/table.json 完整网格数据（HistoryPayload：grids/names/warnings/…，经 HistoryCodec 校验修复）
├── history/<uuid>/thumbs/<n>.png   缩略图（随任务删除）
├── history/<uuid>/sources/<n>.img  原图副本（随任务删除；v1.0.0 旧版位于 history/thumbs|sources，删除任务时按记录清理）
└── export/*.xlsx             导出副本
```

全部位于应用沙箱内；卸载即清除。无任何云端同步。

## 七、UI 主题系统（Material Design 3）

- `Theme.ets`：4 种子色 × 浅色/深色完整令牌（primary/onPrimary/container/surface/…）
- EntryAbility.onConfigurationUpdate 监听系统深浅色；设置页可强制覆盖（setColorMode）
- `UiKit.ets`：M3FilledButton / M3TonalButton / M3TextButton / M3Card / M3TopBar /
  M3Chip / M3Empty —— 全部原生 ArkUI 实现，无 Google 商标资源

## 八、技术选型与约束

| 决策 | 理由 |
| --- | --- |
| 不引入第三方运行时依赖 | 离线审计简单、供应链风险为零、包体最小 |
| ZIP 用 STORE 而非 DEFLATE | OOXML 允许 STORE；表格文件小，避免自研压缩算法的正确性风险 |
| OCR 用系统端侧能力 | 无需在安装包内置模型、包体小；以适配器隔离，必要时可替换 |
| 核心层纯 TS | 让算法可被 Node 真实测试（无模拟），同时保持 ArkTS 兼容 |

## 九、v2.0：shared/ 核心、券商成交模板分支与 Windows 桌面端

### 9.1 模块布局（单一核心）
- `shared/`（纯 JVM Kotlin 模块，由 `android/core/` 迁入仓库根）：Android 以 `:core` 引入（`android/settings.gradle.kts` → `../shared`），Windows 桌面以 `:shared` 引入（`desktop/settings.gradle.kts` → `../shared`）。同一份源码分别由 Kotlin 1.9.24（Android 工程）与 Kotlin 2.4.20（桌面工程）编译，因此 `shared/` 只使用两套编译器都支持的语法。
- `entry/src/main/ets/core/**`（ArkTS，擦除语法 TS）继续作为 HarmonyOS 核心；两套核心以 `tests/golden/broker_trades/*.json` 为共同基准（TS 与 Kotlin 对同一夹具输出必须一致）。
- 模板定义单一来源：`core/template/BrokerTradesV1.ets` 的常量经 `scripts/export_template_json.mjs` 导出为 `entry/.../assets/broker_trades_v1.json` 与 `shared/src/main/resources/templates/broker_trades_v1.json`（逐字节一致，构建前校验）。

### 9.2 识别分支优先级（RecognitionLogic.buildPageGrid）
`empty → degraded → template → model（注入回调）→ lines → flow`
- `template`：`ListLayoutParser` 按券商模板解析（有表头：别名 + 优先级 + 锚点列区域；无表头卡片：日期/时间行闭合一个记录块 + 数值槽位穷举分配）。疑似成交列表但未命中时把原因写入 `warnings` 并回退通用还原。
- `model`：`ModelRouter` 先按线框 / 无框 / 列表分类，仅对 wired 表格走 SLANet；`accept(score ≥ 0.9, 文本单元格占比 ≥ 0.34)` 不过则回退几何算法。
- 无框增强：`ImageAlgorithms.inferImplicitGrid`（留白投影推断隐式网格）与 `TableStructureEngine` 的右对齐数值列修正。

### 9.3 桌面端（desktop/）
`Main.kt`（窗口 / 拖拽 / 命令行参数）→ `AppState`（用例编排，单后台线程）→ `DesktopPipeline`（预处理 → RapidOCR4j → 归一化 → 忽略区域 → 颜色采样 → `RecognitionLogic.buildPageGrid`）→ `Exporter`（`MultiImagePlanner` → `XlsxWriter` / `CsvWriter`）。`DesktopHistoryStore` 复用 `HistoryCodec`，数据保存在 `%LOCALAPPDATA%\OfflineTableConverter\`。
