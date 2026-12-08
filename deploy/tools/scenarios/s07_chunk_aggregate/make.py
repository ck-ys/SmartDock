#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s07 · 造输入：10 万行 × 6 列的 CSV（约 12 MB）。

列：订单号 / 门店 / 品类 / 数量 / 单价 / 日期；金额在解法里按 数量×单价 现算（不落数据）。
数据完全确定（固定随机种子）。用法：python make.py <root>（在 <root>/input 下造 sales.csv）。
"""

from __future__ import annotations

import random
import sys
from pathlib import Path

SEED = 20261207
TOTAL_ROWS = 100_000
HEADERS = ["订单号", "门店", "品类", "数量", "单价", "日期"]
STORES = ["西湖店", "观前店", "春熙店", "光谷店", "钟楼店", "台东店", "中山店", "解放碑店"]
CATEGORIES = ["办公家具", "数码配件", "办公耗材", "清洁用品", "食品饮料"]


def main(root: Path) -> None:
    rnd = random.Random(SEED)
    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    target = input_dir / "sales.csv"

    lines = [",".join(HEADERS)]
    for i in range(TOTAL_ROWS):
        lines.append(",".join([
            f"PO-{i:07d}",
            rnd.choice(STORES),
            rnd.choice(CATEGORIES),
            str(rnd.randint(1, 20)),
            f"{rnd.uniform(1.0, 500.0):.2f}",
            f"2026-{rnd.randint(1, 12):02d}-{rnd.randint(1, 28):02d}",
        ]))
    target.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"已造 {TOTAL_ROWS} 行 × {len(HEADERS)} 列（{target.stat().st_size} 字节）→ {target}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
