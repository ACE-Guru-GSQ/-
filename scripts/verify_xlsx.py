#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
独立 XLSX 验证器（与生成器完全不同实现，作为交叉验证）：
 1. ZIP 结构完整性（CRC 校验、中央目录解析）
 2. OOXML 部件齐全性与 XML 可解析性（xml.etree）
 3. 若可用，使用 openpyxl（独立第三方库）重新打开并读取值
用法: verify_xlsx.py file1.xlsx [file2.xlsx ...] [--expect-strict]
"""
import sys
import zipfile
import xml.etree.ElementTree as ET

MAIN_NS = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'

REQUIRED_PARTS = [
    '[Content_Types].xml',
    '_rels/.rels',
    'xl/workbook.xml',
    'xl/_rels/workbook.xml.rels',
    'xl/styles.xml',
]


def verify_zip(path, errors):
    with zipfile.ZipFile(path) as zf:
        bad = zf.testzip()
        if bad is not None:
            errors.append('%s: CRC 校验失败: %s' % (path, bad))
            return None
        names = zf.namelist()
        for part in REQUIRED_PARTS:
            if part not in names:
                errors.append('%s: 缺少部件 %s' % (path, part))
        return names


def verify_xml(path, errors):
    with zipfile.ZipFile(path) as zf:
        # 所有部件必须是合法 XML
        for name in zf.namelist():
            if name.endswith('.xml') or name.endswith('.rels'):
                try:
                    ET.fromstring(zf.read(name))
                except ET.ParseError as e:
                    errors.append('%s: XML 解析失败 %s: %s' % (path, name, e))
        # workbook 与工作表
        try:
            wb = ET.fromstring(zf.read('xl/workbook.xml'))
            sheets = wb.findall('%ssheets/%ssheet' % (MAIN_NS, MAIN_NS))
            if not sheets:
                errors.append('%s: workbook 无工作表' % path)
            sheet_count = len(sheets)
        except Exception as e:
            errors.append('%s: workbook.xml 读取失败: %s' % (path, e))
            return 0, 0
        cell_total = 0
        for i in range(1, sheet_count + 1):
            try:
                ws = ET.fromstring(zf.read('xl/worksheets/sheet%d.xml' % i))
            except KeyError:
                errors.append('%s: 缺少 sheet%d.xml' % (path, i))
                continue
            cells = ws.findall('.//%sc' % MAIN_NS)
            cell_total += len(cells)
            for c in cells:
                # inlineStr 必须带 <is><t>
                if c.get('t') == 'inlineStr':
                    if c.find('%sis/%st' % (MAIN_NS, MAIN_NS)) is None:
                        errors.append('%s: sheet%d inlineStr 单元格缺少 <is><t>' % (path, i))
                elif c.find('%sv' % MAIN_NS) is None and len(c) == 0 and c.get('s') is None:
                    # 空白样式单元格允许
                    pass
        return sheet_count, cell_total


FORBIDDEN_SHEET_CHARS = set('\\/?*[]:')
STYLES_ORDER = ['numFmts', 'fonts', 'fills', 'borders', 'cellStyleXfs', 'cellXfs', 'cellStyles']


def verify_ooxml_rules(path, errors):
    """独立规则校验：工作表名约束、styles.xml 元素顺序、theme 引用自洽、冻结窗格合法。"""
    with zipfile.ZipFile(path) as zf:
        names = zf.namelist()
        # 1. 工作表名约束（Excel 硬性限制）
        wb = ET.fromstring(zf.read('xl/workbook.xml'))
        seen = set()
        for sh in wb.findall('%ssheets/%ssheet' % (MAIN_NS, MAIN_NS)):
            nm = sh.get('name') or ''
            if not nm:
                errors.append('%s: 存在空工作表名' % path)
            if len(nm) > 31:
                errors.append('%s: 工作表名超过 31 字符: %r' % (path, nm))
            if any(ch in FORBIDDEN_SHEET_CHARS for ch in nm):
                errors.append('%s: 工作表名含非法字符: %r' % (path, nm))
            if nm != nm.strip() or nm.startswith("'") or nm.endswith("'"):
                errors.append('%s: 工作表名首尾为空白或单引号: %r' % (path, nm))
            if nm.lower() == 'history':
                errors.append('%s: 工作表名使用了保留名 History' % path)
            if nm.lower() in seen:
                errors.append('%s: 工作表名重复（不区分大小写）: %r' % (path, nm))
            seen.add(nm.lower())
        # 2. styles.xml 子元素顺序（ECMA-376 CT_Stylesheet 序列）
        styles = ET.fromstring(zf.read('xl/styles.xml'))
        order_idx = []
        for child in styles:
            tag = child.tag.replace(MAIN_NS, '')
            if tag in STYLES_ORDER:
                order_idx.append(STYLES_ORDER.index(tag))
        if order_idx != sorted(order_idx):
            errors.append('%s: styles.xml 子元素顺序不符合规范: %s' % (path, [STYLES_ORDER[i] for i in order_idx]))
        # 3. theme 引用自洽：未打包 theme 则不得引用 theme 颜色
        if not any(n.startswith('xl/theme/') for n in names):
            raw = zf.read('xl/styles.xml')
            if b'theme=' in raw:
                errors.append('%s: 未打包 theme 部件却引用了 theme 颜色' % path)
        # 4. 冻结窗格：split 必须为正，state 不得为 frozen 却无 split
        for name in names:
            if not name.startswith('xl/worksheets/sheet') or not name.endswith('.xml'):
                continue
            ws = ET.fromstring(zf.read(name))
            for pane in ws.findall('.//%spane' % MAIN_NS):
                xs = int(pane.get('xSplit') or 0)
                ys = int(pane.get('ySplit') or 0)
                if xs <= 0 and ys <= 0:
                    errors.append('%s: %s 含无意义的冻结窗格（xSplit/ySplit 均为 0）' % (path, name))


def dump_values(path):
    """用独立实现（xml.etree）读出各工作表单元格值，输出 JSON 供测试交叉比对。"""
    import json
    out = {}
    with zipfile.ZipFile(path) as zf:
        wb = ET.fromstring(zf.read('xl/workbook.xml'))
        sheet_names = [sh.get('name') for sh in wb.findall('%ssheets/%ssheet' % (MAIN_NS, MAIN_NS))]
        for i, nm in enumerate(sheet_names, start=1):
            ws = ET.fromstring(zf.read('xl/worksheets/sheet%d.xml' % i))
            cells = {}
            for c in ws.findall('.//%sc' % MAIN_NS):
                ref = c.get('r')
                t = c.get('t')
                if t == 'inlineStr':
                    el = c.find('%sis/%st' % (MAIN_NS, MAIN_NS))
                    val = el.text if el is not None and el.text is not None else ''
                else:
                    el = c.find('%sv' % MAIN_NS)
                    if el is None or el.text is None:
                        continue
                    txt = el.text
                    try:
                        val = int(txt)
                    except ValueError:
                        try:
                            val = float(txt)
                        except ValueError:
                            val = txt
                cells[ref] = val
            out[nm] = cells
    return json.dumps(out, ensure_ascii=False)


def dump_merges(path):
    """用独立实现读出各工作表合并区域，输出 JSON 供测试交叉比对。"""
    import json
    out = {}
    with zipfile.ZipFile(path) as zf:
        wb = ET.fromstring(zf.read('xl/workbook.xml'))
        sheet_names = [sh.get('name') for sh in wb.findall('%ssheets/%ssheet' % (MAIN_NS, MAIN_NS))]
        for i, nm in enumerate(sheet_names, start=1):
            ws = ET.fromstring(zf.read('xl/worksheets/sheet%d.xml' % i))
            out[nm] = [m.get('ref') for m in ws.findall('.//%smergeCell' % MAIN_NS)]
    return json.dumps(out, ensure_ascii=False)


def verify_openpyxl(path, errors, info):
    try:
        import openpyxl  # noqa
    except ImportError:
        info.append('openpyxl 不可用，跳过第三方库验证')
        return
    try:
        wb = openpyxl.load_workbook(path)
        for ws in wb.worksheets:
            rows = list(ws.iter_rows(values_only=True))
            info.append('openpyxl 打开成功: 工作表 %r 行数=%d 列数=%d' % (ws.title, len(rows), ws.max_column))
    except Exception as e:
        errors.append('%s: openpyxl 无法打开: %s' % (path, e))


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    strict = '--strict' in sys.argv
    if '--dump-values' in sys.argv and len(args) == 1:
        print(dump_values(args[0]))
        sys.exit(0)
    if '--dump-merges' in sys.argv and len(args) == 1:
        print(dump_merges(args[0]))
        sys.exit(0)
    if not args:
        print('用法: verify_xlsx.py file1.xlsx [file2.xlsx ...]')
        sys.exit(2)
    all_errors = []
    info = []
    ok_files = 0
    for path in args:
        errors = []
        names = verify_zip(path, errors)
        if names is not None:
            sheet_count, cell_total = verify_xml(path, errors)
            info.append('%s: 工作表数=%d 单元格总数=%d 部件数=%d' % (path, sheet_count, cell_total, len(names)))
            verify_ooxml_rules(path, errors)
            verify_openpyxl(path, errors, info)
        if errors:
            all_errors.extend(errors)
        else:
            ok_files += 1
    for line in info:
        print('[INFO] ' + line)
    for err in all_errors:
        print('[FAIL] ' + err)
    print('结果: %d/%d 个文件通过验证' % (ok_files, len(args)))
    if all_errors:
        sys.exit(1)
    if strict and ok_files != len(args):
        sys.exit(1)


if __name__ == '__main__':
    main()
