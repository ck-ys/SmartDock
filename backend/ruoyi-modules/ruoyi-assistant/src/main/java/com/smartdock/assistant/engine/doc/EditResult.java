package com.smartdock.assistant.engine.doc;

import java.util.List;

/**
 * 编辑类动作（setColumn / replaceText / saveAs / markdownToWord）的产物：
 * bytes 是新文件的字节，fileName 是产出文件名，changed / skipped 是改动与跳过的计数，
 * preview 是给人看的摘要行（setColumn 里是改完那张表的前 8 行，其它动作不一定有）。
 *
 * @param note 要调用方转告用户的提示（null = 没有），现有两种：①表头那一行在目标列上的格子里是数字——
 *             它可能是数字表头（年份），也可能这张表根本没有表头；引擎按表头处理、没有动它，话里要说清下一步；
 *             ②表格（xlsx）全文替换一处都没搜到——可能是一格里格式不同的字被存成了几段、跨段的词搜不到
 * @param headerNote 表头文字重名的提示（null = 没有）。和 {@code note} 分开放：那一条要由调用方按自己的参数名
 *                   补「下一步怎么做」，这一条引擎自己已经说完了，两条可能同时有
 */
public record EditResult(byte[] bytes, String fileName, DocumentEngine.Format format,
                         int changed, int skipped, String summary, List<String> preview, String note,
                         String headerNote) {

    /** 没有「表头重名」提示的产物 */
    public EditResult(byte[] bytes, String fileName, DocumentEngine.Format format,
                      int changed, int skipped, String summary, List<String> preview, String note) {
        this(bytes, fileName, format, changed, skipped, summary, preview, note, null);
    }

    /** 没有提示的产物 */
    public EditResult(byte[] bytes, String fileName, DocumentEngine.Format format,
                      int changed, int skipped, String summary, List<String> preview) {
        this(bytes, fileName, format, changed, skipped, summary, preview, null, null);
    }
}
