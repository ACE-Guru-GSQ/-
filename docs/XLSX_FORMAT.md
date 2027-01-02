# XLSX 格式实现（XLSX_FORMAT）

## 一、声明

导出的是**真正的 .xlsx**（ECMA-376 / Office Open XML SpreadsheetML 包），
绝不是 CSV 改后缀。生成器完全自研、零依赖：`core/xlsx/ZipWriter.ets`（ZIP 容器）
+ `core/xlsx/XlsxWriter.ets`（OOXML 部件）。

## 二、包结构

```
[Content_Types].xml        部件类型声明（workbook/sheets/styles/docProps）
_rels/.rels                包级关系
docProps/core.xml          标题/创建者/时间（UTF-8 中文安全）
docProps/app.xml           Application 元数据
xl/workbook.xml            工作簿 + 工作表清单（sheetId/r:id）
xl/_rels/workbook.xml.rels 工作表与样式关系
xl/styles.xml              样式表（见下）
xl/worksheets/sheetN.xml   工作表数据
```

ZIP 容器：PKWARE APPNOTE 标准结构（本地头 + 中央目录 + EOCD），
**STORE 方式**（OOXML 合法），CRC32 完整实现（测试含标准向量 `123456789 → 0xCBF43926`）。

## 三、单元格编码

| 类型 | 编码 | 示例 |
| --- | --- | --- |
| 中文/文本 | `t="inlineStr"` + `<is><t xml:space="preserve">` | 张三 |
| 数值 | `<v>12000</v>`（纯数字，Excel 原生数值类型） | 12,000 |
| 百分比 | 数值 0.15 + numFmt `0.00%`（样式 s=5） | 15% |
| 日期 | Excel 1900 序列值 + numFmt `yyyy-mm-dd`（样式 s=4） | 2024-01-05 → v=45296 |
| 空白 | 仅样式（s=2，保留边框），无值 | 真实空单元格 |

- XML 转义完整（& < > " '）；控制字符按规范剔除；
- 全角数字/货币符号/千分位/括号负数由 ValueParser 归一化；
- 1900 日期系统的闰年缺陷已处理（serial<60 偏移）；拒绝 1900-01-01 前日期（回退文本）。

## 四、样式（styles.xml）

| 样式 | 用途 |
| --- | --- |
| s=1 | 表头：加粗 + 浅蓝填充 + 细边框 + 居中换行 |
| s=2 | 正文文本：细边框 + 垂直居中换行 |
| s=3 | 数字：右对齐 |
| s=4 | 日期 yyyy-mm-dd |
| s=5 | 百分比 0.00% |
| s=6 | 标题行：14pt 蓝色加粗（A1 跨列合并） |

边框颜色 #C4C7C5（Material Design 3 outline），表头填充 #D3E3FD（primaryContainer）。

## 五、布局规则

- 行布局：标题行（可选，跨全部列合并）→ 表头行（可选）→ 数据行；
- mergeCells：标题合并 + 网格识别出的合并单元格（偏移到工作表行号）；
- 列宽：按内容最大视觉宽（CJK=2）自适应，8~50 字符；
- 冻结视图（pane）便于滚动查看。

## 六、兼容性验证（已执行）

**独立实现交叉验证**（Python，与生成器零共享代码）：

1. `zipfile`：CRC 全量校验 + 中央目录解析 ✔
2. `xml.etree`：全部 XML 部件可解析，inlineStr 结构合规 ✔
3. `openpyxl`（独立第三方库）重新打开并断言：
   - 值正确：文本/数字(12000, 9800.5)/日期(datetime 2024-01-05)/百分比(0.15) ✔
   - 数字格式：`0.00%`、`yyyy-mm-dd` ✔
   - 合并区域：`['A1:D1', 'A5:B5']` ✔
   - 空白单元格：`None`（真实空白）✔
   - 工作表数量与名称 ✔

复现：`node tests/run.mjs && python3 scripts/verify_xlsx.py tests/out/*.xlsx`

## 七、待真机验证

Microsoft Excel 移动版 / WPS Office 移动版在目标设备上的实际打开体验
（OOXML 结构已按规范生成并通过独立实现验证，真机冒烟测试列入 TEST_PLAN）。

## 八、v2.0 变更：列类型与日期时间样式

- `WorksheetSpec.columnKinds`（来自 `TableGrid.columnKinds`，模板网格为 `['datetime','text','code','number','number','number']`）：`code` / `text` 列强制 `inlineStr`（证券编码不会被 Excel 转成数字或科学计数），`number` 列必须可解析为数值否则按文本保留并标记复核，`datetime` 列写入 Excel 日期序列值并套用样式 `s=7`。
- `styles.xml`：`numFmts` 新增自定义格式 166 `yyyy-mm-dd hh:mm:ss`，`cellXfs` 共 8 项（第 7 项 = 日期时间）；仅含日期部分时沿用原有 `yyyy-mm-dd` 样式。带时间的单元格（`SheetCell.hasTime`）即使列类型未声明也使用样式 7。
- 导出门禁：存在未解决的列冲突（`TableGrid.conflicts` 非空）时 `ReviewOps.exportBlockers` 返回非空，设备层阻止导出并提示用户先选定列；复核为 `duplicate` 的行默认不导出（`ExportOptions.includeDuplicateRows` 可改）。
- CSV(Excel) 附加导出：UTF-8 BOM + CRLF，与 XLSX 共用同一 `WorksheetSpec`。
