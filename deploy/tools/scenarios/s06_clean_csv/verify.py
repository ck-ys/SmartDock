#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s06 · 校验产物：行数 = 预期；无空值；日期全部统一 YYYY-MM-DD；抽 5 行核对（另做全量逐格比对）。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":4500,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。答案以 make 出的 expected.json 为准（出题人写答案，阅卷人对答案）。
"""

from __future__ import annotations

import csv
import json
import random
import re
import sys
from pathlib import Path

DATE_PATTERN = re.compile(r"^\d{4}-\d{2}-\d{2}$")
SAMPLE = 5


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    clean_path = root / "out" / "clean.csv"
    if not clean_path.is_file():
        fail(f"产物不存在：{clean_path}")
    expected = json.loads((root / "input" / "expected.json").read_text(encoding="utf-8"))

    with clean_path.open(encoding="utf-8", newline="") as handle:
        table = list(csv.reader(handle))
    headers, data = table[0], table[1:]

    if headers != expected["headers"]:
        fail(f"列头不对：得到 {headers}，期望 {expected['headers']}")
    if len(data) != expected["rows"]:
        fail(f"清洗后行数不对：得到 {len(data)}，期望 {expected['rows']}"
             f"（5000 − 重复 300 − 空值行 200）")

    date_col = expected["headers"].index("入职日期")
    bad_dates = [row[date_col] for row in data if not DATE_PATTERN.match(row[date_col])]
    if bad_dates:
        fail(f"日期没有统一成 YYYY-MM-DD（前几个：{bad_dates[:5]}）")

    empty_cells = [(i, j) for i, row in enumerate(data) for j, cell in enumerate(row) if cell == ""]
    if empty_cells:
        fail(f"还有空值（前几个 行/列：{empty_cells[:5]}）")

    if data != expected["rowsData"]:
        # 全量不等时给出第一处差异，便于定位
        for i, (got, want) in enumerate(zip(data, expected["rowsData"])):
            if got != want:
                fail(f"全量逐格比对第一处差异在第 {i} 行：得到 {got}，期望 {want}")
        fail(f"行数一致但内容集合不同（得到 {len(data)} 行 vs 期望 {len(expected['rowsData'])} 行）")

    sampled = sorted(random.Random(20261206).sample(range(len(data)), SAMPLE))
    note = (
        f"清洗后 {len(data)} 行（5000−重复300−空值200），无空值，日期全部 YYYY-MM-DD，"
        f"全量逐格比对一致；抽样 {SAMPLE} 行（第 {sampled} 行）复核通过"
    )
    print(json.dumps({"rows": len(data), "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
