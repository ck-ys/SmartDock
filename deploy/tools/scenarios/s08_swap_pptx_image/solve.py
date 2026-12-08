#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s08 · 参考解法：python-pptx 换图——记住旧图位置与尺寸，删旧、原位放新。

用法：python solve.py <root>（读 <root>/input/deck.pptx 与 new.png，写 <root>/out/deck.pptx）。
stdout 最后一行是 JSON 统计：{"rows": 换掉的图数}。
实现口径：读出旧图的 left/top/width/height（EMU 整数）→ 删除旧 shape → 同位置同尺寸 add_picture 新图。
同值同参数重放，位置尺寸理应分毫不差（校验容差 0 EMU）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from pptx import Presentation
from pptx.enum.shapes import MSO_SHAPE_TYPE


def main(root: Path) -> None:
    input_dir = root / "input"
    deck = Presentation(input_dir / "deck.pptx")
    if len(deck.slides) != 1:
        print(f"输入应为 1 页，实际 {len(deck.slides)} 页", file=sys.stderr)
        sys.exit(1)

    slide = deck.slides[0]
    pictures = [shape for shape in slide.shapes
                if shape.shape_type == MSO_SHAPE_TYPE.PICTURE]
    if len(pictures) != 1:
        print(f"输入应有 1 张图，实际 {len(pictures)} 张", file=sys.stderr)
        sys.exit(1)

    old = pictures[0]
    left, top, width, height = old.left, old.top, old.width, old.height
    element = old._element
    element.getparent().remove(element)
    slide.shapes.add_picture(str(input_dir / "new.png"), left, top, width, height)

    out_dir = root / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "deck.pptx"
    deck.save(target)
    print(f"已换图（原位 {left}:{top}，尺寸 {width}×{height} EMU）→ {target}")
    print(json.dumps({"rows": 1}, ensure_ascii=False))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]))
