#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s10 · 校验产物：zip 里 12 个条目、名字全是改过的新名；解出来逐个字节相等。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":12,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。
逐字节口径：zip 每个条目的字节 == input/files/<新名> 文件在磁盘上的字节（改名后的原文件）。
"""

from __future__ import annotations

import json
import sys
import zipfile
from pathlib import Path


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    zip_path = root / "out" / "bundle.zip"
    if not zip_path.is_file():
        fail(f"产物不存在：{zip_path}")
    files_dir = root / "input" / "files"
    rename_map: dict = json.loads(
        (root / "input" / "rename_map.json").read_text(encoding="utf-8"))
    new_names = sorted(rename_map.values())

    with zipfile.ZipFile(zip_path) as bundle:
        names = bundle.namelist()
        if len(names) != len(new_names):
            fail(f"zip 条目数不对：得到 {len(names)}，期望 {len(new_names)}")
        if sorted(names) != new_names:
            leftover = [n for n in names if n not in rename_map.values()]
            missing = [n for n in new_names if n not in names]
            fail(f"zip 条目名不对：多出/残留 {leftover}，缺少 {missing}")

        for name in new_names:
            on_disk = (files_dir / name).read_bytes()
            in_zip = bundle.read(name)
            if in_zip != on_disk:
                fail(f"「{name}」字节不等：zip 里 {len(in_zip)} 字节，磁盘上 {len(on_disk)} 字节")

    old_leftover = [old for old in rename_map if (files_dir / old).exists()]
    if old_leftover:
        fail(f"这些旧名文件还在（没改名或改漏）：{old_leftover}")

    note = (f"zip 含 {len(new_names)} 个条目、名字全是新名（file-01..file-12），"
            f"逐个解出与磁盘文件字节相等；旧名已全部消失")
    print(json.dumps({"rows": len(new_names), "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
