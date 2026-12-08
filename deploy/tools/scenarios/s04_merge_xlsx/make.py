#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s04 · 造输入：三张列头相同、行数不同的 xlsx（1200 / 800 / 500 行）。

数据完全确定（固定随机种子）；用法：python make.py <root>（在 <root>/input 下造三个文件）。
"""

from __future__ import annotations

import random
import sys
from pathlib import Path

import pandas as pd

SEED = 20261204
HEADERS = ["订单号", "客户", "城市", "金额", "备注"]
CUSTOMERS = ["华信集团", "蓝湾科技", "恒星传媒", "绿洲农业", "天成物流",
             "启明教育", "远大医疗", "恒信建材", "青云软件", "中科仪器"]
CITIES = ["杭州", "苏州", "成都", "武汉", "西安", "青岛"]
REMARKS = ["", "加急", "含运费", "月结", "指定收货人"]
PART_ROWS = {"part1.xlsx": 1200, "part2.xlsx": 800, "part3.xlsx": 500}


def main(root: Path) -> None:
    rnd = random.Random(SEED)
    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    order = 0
    for filename, rows in PART_ROWS.items():
        records = []
        for _ in range(rows):
            order += 1
            records.append({
                "订单号": f"SO-{order:06d}",
                "客户": rnd.choice(CUSTOMERS),
                "城市": rnd.choice(CITIES),
                "金额": round(rnd.uniform(10.0, 10000.0), 2),
                "备注": rnd.choice(REMARKS),
            })
        frame = pd.DataFrame(records, columns=HEADERS)
        frame.to_excel(input_dir / filename, index=False, engine="openpyxl")
    print(f"已造 3 张表：{list(PART_ROWS.values())} 行，共 {order} 行 → {input_dir}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
