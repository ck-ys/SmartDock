#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s08 · 校验产物：新图在幻灯片里、图字节 = 新图文件字节、位置尺寸与旧图一致（容差 0 EMU）。

用法：python verify.py <root>。全过退出 0（stdout 恰一行 JSON：{"rows":1,"note":"人话"}）；
失败退出 1（stderr 写人话原因）。
容差写明：EMU 整数完全相等（容差 0）——参考解法是「记住原值、原位重放」，理应分毫不差；
若将来有解法做缩放微调，必须先改这条说明再改容差，不许悄悄放宽。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from pptx import Presentation
from pptx.enum.shapes import MSO_SHAPE_TYPE


def fail(message: str) -> None:
    print(message, file=sys.stderr)
    sys.exit(1)


def main(root: Path) -> None:
    out_path = root / "out" / "deck.pptx"
    if not out_path.is_file():
        fail(f"产物不存在：{out_path}")
    expected = json.loads((root / "input" / "expected.json").read_text(encoding="utf-8"))
    new_bytes = (root / "input" / expected["newImageFile"]).read_bytes()

    deck = Presentation(out_path)
    if len(deck.slides) != 1:
        fail(f"产物应为 1 页，实际 {len(deck.slides)} 页")
    pictures = [shape for shape in deck.slides[0].shapes
                if shape.shape_type == MSO_SHAPE_TYPE.PICTURE]
    if len(pictures) != 1:
        fail(f"幻灯片里应有恰好 1 张图，实际 {len(pictures)} 张（旧图没删干净或新图没放进去）")

    picture = pictures[0]
    if picture.image.blob != new_bytes:
        fail(f"图内容不是新图：得到 {len(picture.image.blob)} 字节，"
             f"期望与 new.png 完全一致（{len(new_bytes)} 字节）")

    got = {"left": int(picture.left), "top": int(picture.top),
           "width": int(picture.width), "height": int(picture.height)}
    for key in ("left", "top", "width", "height"):
        if got[key] != int(expected[key]):
            fail(f"{key} 不等（容差 0 EMU）：得到 {got[key]}，期望 {expected[key]}")

    note = ("新图已在幻灯片里（字节与 new.png 完全一致，"
            f"{len(new_bytes)} 字节），位置尺寸与旧图分毫不差："
            f"{got['left']}:{got['top']}，{got['width']}×{got['height']} EMU（容差 0）")
    print(json.dumps({"rows": 1, "note": note}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
