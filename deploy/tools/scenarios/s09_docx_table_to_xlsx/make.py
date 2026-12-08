#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s09 · 造输入：一份 docx，里面一张 6 行 × 4 列的表（1 行表头 + 5 行数据）。

答案（expected.json）由出题人写下：6×4 的全部单元格文本，verify 拿它对 xlsx 逐格对账。
单元格内容全按字符串写（docx 单元格本来就是文本；xlsx 读回来按字符串比，避免数字格式化差异）。
用法：python make.py <root>（在 <root>/input 下造 report.docx 与 expected.json）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from docx import Document

HEADERS = ["部门", "人数", "季度预算(万元)", "负责人"]
DATA = [
    ["研发中心", "86", "420.50", "周明"],
    ["市场部", "34", "260.00", "李静"],
    ["客户成功部", "45", "180.25", "王勇"],
    ["财务部", "12", "95.80", "赵敏"],
    ["行政部", "16", "88.00", "陈芳"],
]
TABLE_ROWS = 1 + len(DATA)   # 表头 + 5 行数据 = 6 行


def main(root: Path) -> None:
    doc = Document()
    doc.add_heading("部门季度汇总", level=1)
    doc.add_paragraph("下表为本季度各部门人数、预算与负责人一览（共 5 个部门）。")
    table = doc.add_table(rows=TABLE_ROWS, cols=len(HEADERS))
    cells = [HEADERS] + DATA
    for r, row_values in enumerate(cells):
        for c, value in enumerate(row_values):
            table.cell(r, c).text = value

    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    doc_path = input_dir / "report.docx"
    doc.save(doc_path)
    (input_dir / "expected.json").write_text(
        json.dumps({"rows": TABLE_ROWS, "cols": len(HEADERS), "cells": cells},
                   ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"已造 docx（含 {TABLE_ROWS} 行 × {len(HEADERS)} 列表格）→ {doc_path}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
