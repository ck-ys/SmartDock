#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s10 · 参考解法：pathlib 逐个改名（按映射表）→ zipfile 打包。

用法：python solve.py <root>（改 <root>/input/files 下 12 个文件名，写 <root>/out/bundle.zip）。
stdout 最后一行是 JSON 统计：{"rows": 打包条目数}。
"""

from __future__ import annotations

import json
import sys
import zipfile
from pathlib import Path


def main(root: Path) -> None:
    input_dir = root / "input"
    files_dir = input_dir / "files"
    rename_map: dict = json.loads(
        (input_dir / "rename_map.json").read_text(encoding="utf-8"))

    for old_name, new_name in rename_map.items():
        source, target = files_dir / old_name, files_dir / new_name
        if not source.is_file():
            print(f"要改名的文件不存在：{source}", file=sys.stderr)
            sys.exit(1)
        source.rename(target)

    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    zip_path = out_dir / "bundle.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as bundle:
        for new_name in sorted(rename_map.values()):
            bundle.write(files_dir / new_name, arcname=new_name)

    print(f"已改名 {len(rename_map)} 个文件并打包 → {zip_path}")
    print(json.dumps({"rows": len(rename_map)}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
