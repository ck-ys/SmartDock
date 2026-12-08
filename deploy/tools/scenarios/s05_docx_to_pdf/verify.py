#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s05 · 校验产物：PDF 存在、页数 > 1（pdfinfo）、pdftotext 抽得出中文原句（证明不是方块）。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":页数,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。
比对口径：pdftotext 抽出的文本把空白全去掉后，必须包含 make 里那两句关键句——
抽不出或抽出来是乱码/方框，都说明字体或转换有问题。
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
from pathlib import Path


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def page_count(pdf_path: Path) -> int:
    pdfinfo = shutil.which("pdfinfo")
    if not pdfinfo:
        fail("没有找到 pdfinfo（poppler-utils）：这条校验只能在工具镜像里跑。")
    proc = subprocess.run([pdfinfo, str(pdf_path)], capture_output=True, text=True, timeout=60)
    match = re.search(r"^Pages:\s+(\d+)", proc.stdout, re.MULTILINE)
    if not match:
        fail(f"pdfinfo 读不到页数：\n{proc.stdout}\n{proc.stderr}")
    return int(match.group(1))


def extract_text(pdf_path: Path) -> str:
    pdftotext = shutil.which("pdftotext")
    if not pdftotext:
        fail("没有找到 pdftotext（poppler-utils）：这条校验只能在工具镜像里跑。")
    proc = subprocess.run([pdftotext, str(pdf_path), "-"],
                          capture_output=True, text=True, timeout=60)
    if proc.returncode != 0:
        fail(f"pdftotext 失败（退出码 {proc.returncode}）：{proc.stderr}")
    return proc.stdout


def main(root: Path) -> None:
    pdf_path = root / "out" / "合同.pdf"
    if not pdf_path.is_file():
        fail(f"产物不存在：{pdf_path}")
    expected = json.loads((root / "input" / "expected.json").read_text(encoding="utf-8"))

    pages = page_count(pdf_path)
    if pages < int(expected["minPages"]):
        fail(f"PDF 只有 {pages} 页，期望不少于 {expected['minPages']} 页")

    text = re.sub(r"\s+", "", extract_text(pdf_path))
    missing = [s for s in expected["sentences"] if re.sub(r"\s+", "", s) not in text]
    if missing:
        fail(f"PDF 里抽不出这些中文原句（多半是字体缺失变方块）：{missing}")

    note = f"PDF 共 {pages} 页（>1），pdftotext 抽出全部 {len(expected['sentences'])} 句中文原文（未变方块）"
    print(json.dumps({"rows": pages, "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
