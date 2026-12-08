#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s08 · 造输入：一页 pptx，上面有一张占位图（另备一张要换上去的新图）。

两张图都用纯标准库现场编码（zlib/struct 手写 PNG，不依赖 Pillow 也不带二进制进仓）：
  old.png 蓝底白条纹 200×150（占位图，add_picture 放上幻灯片）；
  new.png 红底绿方块 220×160（参考解法要换上去的新图）。
expected.json 记下旧图的位置与尺寸（EMU 整数）：校验点之一是「换图后位置尺寸分毫不差」。
用法：python make.py <root>（在 <root>/input 下造 old.png / new.png / deck.pptx / expected.json）。
"""

from __future__ import annotations

import json
import struct
import sys
import zlib
from pathlib import Path

from pptx import Presentation
from pptx.util import Emu, Inches

EMU_PER_INCH = 914400
LEFT, TOP, WIDTH, HEIGHT = (Inches(1), Inches(1.5), Inches(3), Inches(2.25))


def png_bytes(width: int, height: int, pixel_fn) -> bytes:
    """手写 PNG（8 位 RGB，filter 0）。pixel_fn(x, y) -> (r, g, b)。"""
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw += bytes(pixel_fn(x, y))

    def chunk(tag: bytes, data: bytes) -> bytes:
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b""))


def old_pixel(x: int, y: int):
    return (255, 255, 255) if (y // 10) % 2 == 0 else (30, 90, 200)   # 白蓝条纹


def new_pixel(x: int, y: int):
    if 40 <= x < 180 and 30 <= y < 130:
        return (20, 160, 60)                                          # 中间绿方块
    return (200, 40, 40)                                              # 红底


def main(root: Path) -> None:
    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    old_path = input_dir / "old.png"
    new_path = input_dir / "new.png"
    old_path.write_bytes(png_bytes(200, 150, old_pixel))
    new_path.write_bytes(png_bytes(220, 160, new_pixel))

    deck = Presentation()
    slide = deck.slides.add_slide(deck.slide_layouts[6])   # 空白版式
    slide.shapes.add_picture(str(old_path), LEFT, TOP, WIDTH, HEIGHT)
    deck_path = input_dir / "deck.pptx"
    deck.save(deck_path)

    expected = {
        "left": int(LEFT), "top": int(TOP),
        "width": int(WIDTH), "height": int(HEIGHT),
        "newImageFile": "new.png",
        "newImageBytes": new_path.stat().st_size,
    }
    (input_dir / "expected.json").write_text(
        json.dumps(expected, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"已造一页 pptx（占位图 200×150，位置 {expected['left']}:{expected['top']}，"
          f"尺寸 {expected['width']}×{expected['height']} EMU）→ {deck_path}；备好新图 new.png")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
