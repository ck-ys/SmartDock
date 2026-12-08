package com.smartdock.assistant.engine.doc;

import java.util.Map;

/**
 * setColumn 的一步编辑指令；op 只认 divide（除）/ multiply（乘）/ replace_map（按对照表换）/ rename_header（改表头）。
 * column：表头文字，或列字母（如 C），或 1 起算的列序号；sheet：表名或 1 起算序号，null / 空＝第一张。
 *
 * @param firstRowIsData 这张表第一行是不是数据。默认（null / false）把第一行当表头：表头那一格不参与计算、
 *                       也不记进「跳过」。有的表没有表头、第一行就是数据（「总计 | 250」这种），而它和「表头本身是数字」
 *                       （年份 2024 当表头）在数据上分不出来——分不出来就不猜：调用方问清楚之后用 true 明说。
 *                       按表头文字找到列的时候第一行一定就是表头，这时再给 true 是自相矛盾（BAD_ARGUMENT）。
 */
public record ColumnEdit(String sheet, String column, String op, Double by, Integer decimals,
                         Map<String, String> map, String newHeader, Boolean firstRowIsData) {

    /** 老写法：不说第一行是不是数据 ＝ 把第一行当表头 */
    public ColumnEdit(String sheet, String column, String op, Double by, Integer decimals,
                      Map<String, String> map, String newHeader) {
        this(sheet, column, op, by, decimals, map, newHeader, null);
    }
}
