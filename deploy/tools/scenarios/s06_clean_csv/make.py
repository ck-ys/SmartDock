#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s06 · 造输入：5000 行 CSV，含重复行 300、空值行 200、日期两种写法。

构造口径（expected.json 按同一口径出答案，verify 拿它对账）：
  4700 条唯一记录 ＋ 复制其中前 300 条（重复行）＝ 5000 行；
  另挑第 300–499 条（正好 200 条，与复制的不相交）把「城市」挖空；
  入职日期两种写法按行交替：YYYY/M/D（不补零）与 YYYY-MM-DD；
  行序打乱后写 rows.csv。
  清洗预期 = 去重（-300）+ 删空值行（-200）= 4500 行，日期统一 YYYY-MM-DD。
用法：python make.py <root>（在 <root>/input 下造 rows.csv 与 expected.json）。
"""

from __future__ import annotations

import json
import random
import re
import sys
from pathlib import Path

SEED = 20261206
HEADERS = ["工号", "姓名", "城市", "部门", "入职日期", "销售额"]
SURNAMES = ["王", "李", "张", "刘", "陈", "杨", "赵", "周", "吴", "郑"]
GIVEN = ["伟", "芳", "娜", "敏", "静", "磊", "军", "洋", "勇", "艳",
         "杰", "涛", "明", "超", "秀英"]
CITIES = ["杭州", "苏州", "成都", "武汉", "西安", "青岛"]
DEPARTMENTS = ["研发部", "市场部", "客户成功部", "财务部", "行政部"]
UNIQUE_ROWS = 4700
DUPLICATED = 300
BLANKED = 200


def normalize_date(text: str) -> str:
    m = re.fullmatch(r"(\d{4})[-/](\d{1,2})[-/](\d{1,2})", text)
    if not m:
        raise ValueError(f"日期写法不在预期两种之内：{text!r}")
    return f"{int(m.group(1)):04d}-{int(m.group(2)):02d}-{int(m.group(3)):02d}"


def main(root: Path) -> None:
    rnd = random.Random(SEED)
    unique = []
    for i in range(UNIQUE_ROWS):
        year, month, day = rnd.randint(2020, 2025), rnd.randint(1, 12), rnd.randint(1, 28)
        if i % 2 == 0:
            date_text = f"{year}/{month}/{day}"           # 写法一：YYYY/M/D（不补零）
        else:
            date_text = f"{year}-{month:02d}-{day:02d}"   # 写法二：YYYY-MM-DD
        unique.append([
            f"E{i:05d}",
            rnd.choice(SURNAMES) + rnd.choice(GIVEN),
            rnd.choice(CITIES),
            rnd.choice(DEPARTMENTS),
            date_text,
            f"{rnd.uniform(500.0, 50000.0):.2f}",
        ])

    # 先在唯一记录上挖空 200 行（第 300–499 条，与复制的 300 条不相交），再拼全集——
    # 顺序不能反：反了挖空落不到全集里，输入里就没有空值行了（本包吃过这个亏）
    for row in unique[DUPLICATED:DUPLICATED + BLANKED]:
        row[2] = ""
    all_rows = [row[:] for row in unique] + [row[:] for row in unique[:DUPLICATED]]
    assert sum(1 for row in all_rows if row[2] == "") == BLANKED, "空值行数必须恰好 200"
    assert len(all_rows) == UNIQUE_ROWS + DUPLICATED, "全集行数必须 5000"
    rnd.shuffle(all_rows)

    # 出答案：按打乱后的行序走一遍清洗规则（保序：去重保留首次出现；删含空值关键列的行）
    expected_rows = []
    seen = set()
    for row in all_rows:
        key = tuple(row)
        if key in seen:
            continue
        seen.add(key)
        if row[2] == "":
            continue
        expected_rows.append([row[0], row[1], row[2], row[3], normalize_date(row[4]), row[5]])

    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    csv_path = input_dir / "rows.csv"
    lines = [",".join(HEADERS)]
    lines += [",".join(row) for row in all_rows]
    csv_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    (input_dir / "expected.json").write_text(
        json.dumps({
            "inputRows": len(all_rows),
            "rows": len(expected_rows),
            "rowsData": expected_rows,
            "headers": HEADERS,
        }, ensure_ascii=False),
        encoding="utf-8",
    )
    print(f"已造 {len(all_rows)} 行（重复 300 / 空值行 200 / 日期两种写法）→ {csv_path}"
          f"；清洗预期 {len(expected_rows)} 行")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
