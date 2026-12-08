#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s10 · 造输入：一个目录里 12 个文件，名字带空格与中文，内容各不相同。

改名映射（rename_map.json）：旧名 → 新名 file-01.txt … file-12.txt（按旧名列表顺序编号），
12 个名字里都有空格与中文（解法要逐一改名，不能只挑好改的）。
用法：python make.py <root>（在 <root>/input/files 下造 12 个文件与 rename_map.json）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

OLD_NAMES = [
    "2026 年度总结 第01篇.txt",
    "会议纪要 11月02日.txt",
    "客户反馈 汇总 第3版.txt",
    "项目计划 最终版 v2.txt",
    "培训资料 新员工 入职.txt",
    "预算表 四季度 修订.txt",
    "值班安排 12月.txt",
    "采购清单 设备部分.txt",
    "周报 第48周 研发组.txt",
    "活动方案 年会 初稿.txt",
    "合同台账 2026 汇总.txt",
    "知识库 目录 索引.txt",
]


def main(root: Path) -> None:
    files_dir = root / "input" / "files"
    files_dir.mkdir(parents=True, exist_ok=True)

    rename_map = {}
    for i, old_name in enumerate(OLD_NAMES, start=1):
        new_name = f"file-{i:02d}.txt"
        rename_map[old_name] = new_name
        content = (
            f"文件：{old_name}\n序号：{i:02d}\n"
            + ("这一行的内容每个文件都不一样。" * i) + "\n"
            + f"校验指纹：{i * 7919}\n"
        )
        (files_dir / old_name).write_text(content, encoding="utf-8")

    (root / "input" / "rename_map.json").write_text(
        json.dumps(rename_map, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"已造 {len(OLD_NAMES)} 个中文名文件（名字全带空格）→ {files_dir}；"
          f"改名映射 {len(rename_map)} 条")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
