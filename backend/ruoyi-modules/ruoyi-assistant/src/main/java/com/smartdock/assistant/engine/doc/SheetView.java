package com.smartdock.assistant.engine.doc;

import java.util.List;

/**
 * xlsx 单张工作表的概览；行号 / 列数都是 Excel 里 1 起算的口径。
 * headers ＝ 第一张有内容的行的前 50 列文本（不足就短）。
 */
public record SheetView(String name, int firstRow, int lastRow, int cols, List<String> headers) {
}
