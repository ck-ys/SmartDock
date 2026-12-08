#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景 s05 · 造输入：两页 docx，正文含中文标题与段落。

关键句（verify 会用 pdftotext 把它们从 PDF 里抽出来，证明中文没有变方块）：
  第 1 页：「甲方应当在本合同签订之日起三十日内支付全部费用。」
  第 2 页：「乙方应当在验收通过后五个工作日内交付全部源代码与文档。」
用法：python make.py <root>（在 <root>/input 下造 合同.docx 与 expected.json）。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from docx import Document

SENTENCE_1 = "甲方应当在本合同签订之日起三十日内支付全部费用。"
SENTENCE_2 = "乙方应当在验收通过后五个工作日内交付全部源代码与文档。"
PARAGRAPHS_1 = [
    "本合同由甲乙双方在平等自愿的基础上协商订立，自双方签字之日起生效。",
    SENTENCE_1,
    "逾期支付的，每逾期一日按未付金额的千分之五支付违约金。",
]
PARAGRAPHS_2 = [
    "服务内容包括系统设计、开发、测试与上线支持四个阶段。",
    SENTENCE_2,
    "验收标准以双方确认的技术方案附件为准。",
]


def main(root: Path) -> None:
    doc = Document()
    doc.add_heading("技术服务合同", level=1)
    for text in PARAGRAPHS_1:
        doc.add_paragraph(text)
    doc.add_page_break()
    doc.add_heading("服务内容与验收", level=1)
    for text in PARAGRAPHS_2:
        doc.add_paragraph(text)

    input_dir = root / "input"
    input_dir.mkdir(parents=True, exist_ok=True)
    doc_path = input_dir / "合同.docx"
    doc.save(doc_path)
    (input_dir / "expected.json").write_text(
        json.dumps({"file": "合同.docx", "sentences": [SENTENCE_1, SENTENCE_2],
                    "minPages": 2}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"已造两页 docx（含 {len(PARAGRAPHS_1) + len(PARAGRAPHS_2)} 段中文正文）→ {doc_path}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
