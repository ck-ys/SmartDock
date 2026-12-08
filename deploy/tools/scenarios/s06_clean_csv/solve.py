#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s06 · 参考解法：pandas 清洗（去重、删空值行、日期统一 YYYY-MM-DD）。

用法：python solve.py <root>（读 <root>/input/rows.csv，写 <root>/out/clean.csv）。
stdout 最后一行是 JSON 统计：{"rows": 清洗后行数}。
全程按字符串处理（dtype=str、不把空串当 NaN 之外的东西），保证逐格可对账。
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import pandas as pd


def normalize_date(text: str) -> str:
    m = re.fullmatch(r"(\d{4})[-/](\d{1,2})[-/](\d{1,2})", text)
    if not m:
        raise ValueError(f"日期写法不在预期两种之内：{text!r}")
    return f"{int(m.group(1)):04d}-{int(m.group(2)):02d}-{int(m.group(3)):02d}"


def main(root: Path) -> None:
    frame = pd.read_csv(root / "input" / "rows.csv", dtype=str, keep_default_na=False)
    cleaned = frame.drop_duplicates().copy()
    cleaned = cleaned[cleaned["城市"] != ""]
    cleaned["入职日期"] = cleaned["入职日期"].map(normalize_date)

    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "clean.csv"
    cleaned.to_csv(target, index=False, encoding="utf-8")
    print(f"已清洗 → {target}")
    print(json.dumps({"rows": int(len(cleaned))}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
