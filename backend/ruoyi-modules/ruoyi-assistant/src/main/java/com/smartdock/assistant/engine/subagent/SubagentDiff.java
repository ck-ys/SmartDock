package com.smartdock.assistant.engine.subagent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 子体文件改动 diff 纯函数（执行计划 §3.3 file_edit payload / §4.6）。
 *
 * <p>行级 LCS：added/removed 统计按完整 diff 算，预览最多 12 行（跳过开头未变的行，尽量让改点落在预览里）。
 * 输入超过 {@link #MAX_LCS_CELLS} 个矩阵单元格时降级为 O(n+m) 公共前后缀统计，不分配二维矩阵。
 * 不做任何"猜内容"：old/new 都来自 workspace 工具调用前后真实读数或参数。</p>
 */
public final class SubagentDiff {

    public record Line(String type, String text) {
    }

    public record Result(int added, int removed, List<Line> diff, int lines) {
    }

    private static final int MAX_PREVIEW_LINES = 12;
    /**
     * LCS 矩阵最多分配的单元格数（(n+1)*(m+1)；int 4 字节时约 16 MB）。超限不再分配 O(n*m) 矩阵，
     * 改走 O(n+m) 公共前后缀降级，避免两个大文件（数万行）直接 OOM。
     */
    static final long MAX_LCS_CELLS = 4_000_000L;

    private SubagentDiff() {
    }

    /**
     * @param oldText 改动前内容（新建文件传 null/空）
     * @param newText 改动后内容（可 null/空）
     */
    public static Result compute(String oldText, String newText) {
        List<String> before = splitLines(oldText);
        List<String> after = splitLines(newText);
        int n = before.size();
        int m = after.size();
        if (((long) n + 1L) * ((long) m + 1L) > MAX_LCS_CELLS) {
            return computeWithoutMatrix(before, after);
        }
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                if (before.get(i).equals(after.get(j))) {
                    lcs[i][j] = lcs[i + 1][j + 1] + 1;
                } else {
                    lcs[i][j] = Math.max(lcs[i + 1][j], lcs[i][j + 1]);
                }
            }
        }
        List<Line> full = new ArrayList<>();
        int i = 0;
        int j = 0;
        int added = 0;
        int removed = 0;
        while (i < n && j < m) {
            if (before.get(i).equals(after.get(j))) {
                full.add(new Line("same", before.get(i)));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                full.add(new Line("del", before.get(i)));
                removed++;
                i++;
            } else {
                full.add(new Line("add", after.get(j)));
                added++;
                j++;
            }
        }
        while (i < n) {
            full.add(new Line("del", before.get(i)));
            removed++;
            i++;
        }
        while (j < m) {
            full.add(new Line("add", after.get(j)));
            added++;
            j++;
        }
        if (added == 0 && removed == 0) {
            return new Result(0, 0, List.of(), lineCount(newText));
        }
        int start = 0;
        while (start < full.size() && "same".equals(full.get(start).type())) {
            start++;
        }
        // 留 1 行改动前上下文更有用（不超过 12 行上限）
        if (start > 0) {
            start--;
        }
        int end = Math.min(full.size(), start + MAX_PREVIEW_LINES);
        List<Line> preview = Collections.unmodifiableList(new ArrayList<>(full.subList(start, end)));
        return new Result(added, removed, preview, lineCount(newText));
    }

    /**
     * 超大输入降级：不见 O(n*m) 矩阵，只按公共前后缀行数统计（中间段 before 计删、after 计增），
     * 预览取首个差异前的上下文一行 ＋ 前后两侧首段（最多 12 行）＋ 剩余空位补后缀上下文；
     * old/new 仍只用真实行文本，不猜内容。
     */
    private static Result computeWithoutMatrix(List<String> before, List<String> after) {
        int n = before.size();
        int m = after.size();
        int prefix = 0;
        int maxPrefix = Math.min(n, m);
        while (prefix < maxPrefix && before.get(prefix).equals(after.get(prefix))) {
            prefix++;
        }
        int suffix = 0;
        int maxSuffix = Math.min(n - prefix, m - prefix);
        while (suffix < maxSuffix
            && before.get(n - 1 - suffix).equals(after.get(m - 1 - suffix))) {
            suffix++;
        }
        int removed = n - prefix - suffix;
        int added = m - prefix - suffix;
        if (added == 0 && removed == 0) {
            return new Result(0, 0, List.of(), m);
        }
        List<Line> preview = new ArrayList<>(MAX_PREVIEW_LINES);
        if (prefix > 0) {
            preview.add(new Line("same", before.get(prefix - 1)));
        }
        int capacity = MAX_PREVIEW_LINES - preview.size();
        int delTake;
        if (removed == 0) {
            delTake = 0;
        } else if (added == 0) {
            delTake = Math.min(removed, capacity);
        } else {
            delTake = Math.min(removed, Math.max(1, capacity / 2));
        }
        int addTake = Math.min(added, capacity - delTake);
        for (int i = 0; i < delTake; i++) {
            preview.add(new Line("del", before.get(prefix + i)));
        }
        for (int i = 0; i < addTake; i++) {
            preview.add(new Line("add", after.get(prefix + i)));
        }
        for (int i = 0; i < suffix && preview.size() < MAX_PREVIEW_LINES; i++) {
            preview.add(new Line("same", after.get(m - suffix + i)));
        }
        return new Result(added, removed, Collections.unmodifiableList(preview), m);
    }

    /** 按换行拆行；空内容=0 行，末尾换行不额外造空行（与用户直觉一致） */
    private static List<String> splitLines(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.endsWith("\n")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        String[] parts = normalized.split("\n", -1);
        List<String> out = new ArrayList<>(parts.length);
        Collections.addAll(out, parts);
        return out;
    }

    /** 新内容总行数（空内容=0；末尾单换行不额外算一行） */
    public static int lineCount(String text) {
        return splitLines(text).size();
    }
}
