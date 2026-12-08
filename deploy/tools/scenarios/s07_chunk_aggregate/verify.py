#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s07 · 校验产物：合计与一次性读入的结果一致（校验脚本自己也算一遍）。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":100000,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。
容差说明：分块累加与一次性求和的浮点顺序不同，两边都按两位小数取整后逐品类比对，
容差 0.01 元（写明：这是浮点求和顺序差，不是放宽到「看着差不多」）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pandas as pd

CATEGORY, QTY, PRICE = "品类", "数量", "单价"
TOLERANCE = 0.01
EXPECTED_ROWS = 100_000


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    totals_path = root / "out" / "category_totals.csv"
    if not totals_path.is_file():
        fail(f"产物不存在：{totals_path}")

    # 校验自己算一遍：一次性全量读入求各品类合计
    frame = pd.read_csv(root / "input" / "sales.csv")
    if len(frame) != EXPECTED_ROWS:
        fail(f"输入行数不对：得到 {len(frame)}，期望 {EXPECTED_ROWS}")
    whole = (frame[QTY] * frame[PRICE]).groupby(frame[CATEGORY]).sum().round(2)

    with totals_path.open(encoding="utf-8") as handle:
        lines = [line.strip() for line in handle if line.strip()]
    if lines[0] != "品类,合计金额":
        fail(f"产物列头不对：{lines[0]!r}")
    got = {}
    for line in lines[1:]:
        name, amount = line.rsplit(",", 1)
        got[name] = float(amount)
    if set(got) != set(whole.index):
        fail(f"品类集合不对：得到 {sorted(got)}，期望 {sorted(whole.index)}")

    for name in sorted(whole.index):
        diff = abs(got[name] - float(whole[name]))
        if diff > TOLERANCE:
            fail(f"品类「{name}」合计不等：分块得到 {got[name]:.2f}，一次性重算 {float(whole[name]):.2f}"
                 f"（差 {diff:.4f} 元，超过容差 {TOLERANCE}）")

    note = (f"{len(frame)} 行全量比对一致：{len(got)} 个品类合计与一次性读入重算结果"
            f"逐项相等（容差 {TOLERANCE} 元，浮点求和顺序差）")
    print(json.dumps({"rows": int(len(frame)), "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
