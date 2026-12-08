#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s07 · 参考解法：分块读（chunksize）逐块求各品类金额合计，内存用量写进统计。

用法：python solve.py <root>（读 <root>/input/sales.csv，写 <root>/out/category_totals.csv）。
stdout 最后一行是 JSON 统计：{"rows": 真实处理行数, "maxRssMb": 峰值内存（Windows 上拿不到则为 null）}。
峰值内存口径：Linux（镜像里）用 resource.getrusage(RUSAGE_SELF).ru_maxrss（KB）换算 MB；
Windows 没有 resource 模块，填 null（这条只能在镜像里量出真数）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pandas as pd

CHUNK_ROWS = 10_000
CATEGORY, QTY, PRICE = "品类", "数量", "单价"


def peak_rss_mb():
    try:
        import resource  # 仅 Unix（镜像里）有
        return round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 1)
    except Exception:
        return None


def main(root: Path) -> None:
    totals: dict[str, float] = {}
    rows_seen = 0
    reader = pd.read_csv(root / "input" / "sales.csv", chunksize=CHUNK_ROWS)
    for chunk in reader:
        rows_seen += int(len(chunk))
        by_category = (chunk[QTY] * chunk[PRICE]).groupby(chunk[CATEGORY]).sum()
        for category, amount in by_category.items():
            totals[str(category)] = totals.get(str(category), 0.0) + float(amount)

    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "category_totals.csv"
    lines = ["品类,合计金额"]
    lines += [f"{name},{amount:.2f}" for name, amount in sorted(totals.items())]
    target.write_text("\n".join(lines) + "\n", encoding="utf-8")

    max_rss = peak_rss_mb()
    print(f"已分块统计 {rows_seen} 行（每块 {CHUNK_ROWS} 行）→ {target}")
    print(json.dumps({"rows": rows_seen, "maxRssMb": max_rss}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
