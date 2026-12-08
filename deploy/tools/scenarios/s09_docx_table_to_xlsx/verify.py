#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s09 · 校验产物：行列数一致；逐格相等（对 make 出的 expected.json 全量对账）。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":6,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。xlsx 读回一律按字符串比（None 当空串处理）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from openpyxl import load_workbook


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    xlsx_path = root / "out" / "table.xlsx"
    if not xlsx_path.is_file():
        fail(f"产物不存在：{xlsx_path}")
    expected = json.loads((root / "input" / "expected.json").read_text(encoding="utf-8"))

    sheet = load_workbook(xlsx_path, read_only=True).active
    got = [[("" if cell is None else str(cell)) for cell in row]
           for row in sheet.iter_rows(values_only=True)]

    if len(got) != int(expected["rows"]):
        fail(f"行数不一致：得到 {len(got)}，期望 {expected['rows']}")
    for r, row in enumerate(got):
        if len(row) != int(expected["cols"]):
            fail(f"第 {r} 行列数不一致：得到 {len(row)}，期望 {expected['cols']}")

    for r in range(int(expected["rows"])):
        for c in range(int(expected["cols"])):
            if got[r][c] != expected["cells"][r][c]:
                fail(f"第 {r} 行第 {c} 列逐格比对不等：得到 {got[r][c]!r}，"
                     f"期望 {expected['cells'][r][c]!r}")

    note = (f"{expected['rows']} 行 × {expected['cols']} 列一致，"
            f"{int(expected['rows']) * int(expected['cols'])} 个格子逐格相等")
    print(json.dumps({"rows": int(expected["rows"]), "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
