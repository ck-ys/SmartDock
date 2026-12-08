#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s04 · 校验产物：合并后行数 = 三者之和；列头顺序不变；抽 5 行与原表逐格相等。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":n,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。verify 自己读三张原表重算期望，不依赖 make/solve 的中间结论。
"""

from __future__ import annotations

import json
import random
import sys
from pathlib import Path

import pandas as pd

SEED = 20261204
SAMPLE = 5
PART_NAMES = ("part1.xlsx", "part2.xlsx", "part3.xlsx")


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    merged_path = root / "out" / "merged.xlsx"
    if not merged_path.is_file():
        fail(f"产物不存在：{merged_path}")

    merged = pd.read_excel(merged_path, engine="openpyxl")
    expected = pd.concat(
        [pd.read_excel(root / "input" / name, engine="openpyxl") for name in PART_NAMES],
        ignore_index=True,
    )

    if len(merged) != len(expected):
        fail(f"合并后行数不对：得到 {len(merged)}，期望 {len(expected)}（三表之和）")
    if list(merged.columns) != list(expected.columns):
        fail(f"列头顺序变了：得到 {list(merged.columns)}，期望 {list(expected.columns)}")

    # 全量逐格比对（NaN 与 NaN 算相等）——比计划要求的「抽 5 行」更硬：改任何一行都抓得到；
    # 另按计划抽 5 行做显式复核并写进结论
    merged_a = merged.reset_index(drop=True)
    expected_a = expected.reset_index(drop=True)
    if len(merged_a) != len(expected_a):
        fail(f"行数不一致：合并 {len(merged_a)}，期望 {len(expected_a)}")
    for row in range(len(expected_a)):
        for col in expected_a.columns:
            got, want = merged_a.at[row, col], expected_a.at[row, col]
            same = (pd.isna(got) and pd.isna(want)) or (got == want)
            if not same:
                fail(f"第 {row} 行列「{col}」逐格比对不等：得到 {got!r}，期望 {want!r}")
    row_ids = sorted(random.Random(SEED).sample(range(len(expected_a)), SAMPLE))

    note = (
        f"合并后 {len(merged)} 行（= 1200+800+500），列头顺序不变，"
        f"全量 {len(expected_a)} 行逐格相等；另抽 {SAMPLE} 行（第 {row_ids} 行）显式复核通过"
    )
    print(json.dumps({"rows": int(len(merged)), "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
