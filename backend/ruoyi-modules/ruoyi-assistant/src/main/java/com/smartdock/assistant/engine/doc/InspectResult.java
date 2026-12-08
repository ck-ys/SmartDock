package com.smartdock.assistant.engine.doc;

import java.util.List;

/**
 * inspect 的结果：字段按格式四选一地填——
 * xlsx 填 sheets／docx 填 outline 与 paragraphs／pptx 填 slides 与 outline／pdf 填 pages；
 * sample 是给人看的摘要行，cells 只有 xlsx 有（全部工作表的单元格总数）。
 */
public record InspectResult(DocumentEngine.Format format, List<SheetView> sheets, List<String> outline,
                            int pages, int slides, int paragraphs, long cells, List<String> sample) {
}
