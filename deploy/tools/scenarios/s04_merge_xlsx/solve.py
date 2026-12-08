#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s04 · 参考解法：pandas 读三张表 → concat → 另存一张。

用法：python solve.py <root>（读 <root>/input/part*.xlsx，写 <root>/out/merged.xlsx）。
stdout 最后一行是 JSON 统计：{"rows": 合并后行数}。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pandas as pd


def main(root: Path) -> None:
    input_dir = root / "input"
    parts = [
        pd.read_excel(input_dir / name, engine="openpyxl")
        for name in sorted(("part1.xlsx", "part2.xlsx", "part3.xlsx"))
    ]
    merged = pd.concat(parts, ignore_index=True)
    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "merged.xlsx"
    merged.to_excel(target, index=False, engine="openpyxl")
    print(f"已合并 {len(parts)} 张表 → {target}")
    print(json.dumps({"rows": int(len(merged))}, ensure_ascii=False))


if __name__ == "__main__":
    main(Path(sys.argv[1]))
