#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s05 · 参考解法：soffice 无头转换 docx → PDF。

用法：python solve.py <root>（读 <root>/input/合同.docx，写 <root>/out/合同.pdf）。
stdout 最后一行是 JSON 统计：{"rows": 页数占位（转换阶段还不知道页数，填 null）}。
说明：
- 本脚本只能在装了 LibreOffice 的环境（工具镜像、服务器）里跑；
- -env:UserInstallation 指到 /tmp：小房间根目录只读、HOME=/tmp，LibreOffice 需要一个可写的配置目录。
"""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
from pathlib import Path


def main(root: Path) -> None:
    soffice = shutil.which("soffice")
    if not soffice:
        print("没有找到 soffice（LibreOffice）：这条场景只能在装了 LibreOffice 的镜像里跑。",
              file=sys.stderr)
        sys.exit(1)

    input_dir = root / "input"
    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    doc_path = input_dir / "合同.docx"
    cmd = [
        soffice, "--headless",
        "-env:UserInstallation=file:///tmp/lo_golden_profile",
        "--convert-to", "pdf",
        "--outdir", str(out_dir),
        str(doc_path),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
    pdf_path = out_dir / "合同.pdf"
    if proc.returncode != 0 or not pdf_path.is_file():
        print(f"soffice 转换失败（退出码 {proc.returncode}）：\n{proc.stdout}\n{proc.stderr}",
              file=sys.stderr)
        sys.exit(1)
    print(f"已转换 → {pdf_path}（{pdf_path.stat().st_size} 字节）")
    print(json.dumps({"rows": None}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
