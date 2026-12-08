#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s09 · 参考解法：python-docx 读表 → openpyxl 写 xlsx。

用法：python solve.py <root>（读 <root>/input/report.docx，写 <root>/out/table.xlsx）。
stdout 最后一行是 JSON 统计：{"rows": 表格行数}。
单元格一律按文本写入（str），保证与 docx 原文逐格可对账。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from docx import Document
from openpyxl import Workbook


def main(root: Path) -> None:
    doc = Document(root / "input" / "report.docx")
    if len(doc.tables) != 1:
        print(f"输入应含 1 张表，实际 {len(doc.tables)} 张", file=sys.stderr)
        sys.exit(1)
    table = doc.tables[0]

    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "汇总"
    for r, row in enumerate(table.rows):
        for c, cell in enumerate(row.cells):
            sheet.cell(row=r + 1, column=c + 1, value=cell.text)

    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "table.xlsx"
    workbook.save(target)
    print(f"已落表（{len(table.rows)} 行 × {len(table.columns)} 列）→ {target}")
    print(json.dumps({"rows": len(table.rows)}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
