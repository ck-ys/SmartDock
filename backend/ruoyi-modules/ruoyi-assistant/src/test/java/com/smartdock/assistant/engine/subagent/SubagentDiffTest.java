package com.smartdock.assistant.engine.subagent;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子体文件 diff 的大文件降级路径单测（2026-12-19 OCR 回归修复）。
 *
 * <p>LCS 矩阵单元格数超过硬上限（{@code MAX_LCS_CELLS = 4_000_000}）时不再分配 (n+1)*(m+1)
 * 二维数组，改用 O(n+m) 的公共前后缀统计；预览仍 ≤12 行且落在首个差异附近。</p>
 */
@Tag("local")
class SubagentDiffTest {

    private static void appendNumbered(StringBuilder sb, String prefix, int fromInclusive, int toExclusive) {
        for (int i = fromInclusive; i < toExclusive; i++) {
            sb.append(prefix).append(i).append('\n');
        }
    }

    @Test
    void largeInputAboveLcsCellCapFallsBackToLinearPrefixSuffix() {
        // before: OLD-HEAD + L1..L3999 = 4000 行；after: L1..L999 + NEW-TAIL = 1000 行
        // (n+1)*(m+1) = 4001 * 1001 = 4,005,001 > 4,000,000 → 必须走降级；
        // 若仍走完整 LCS，会认出共有的 L1..L999 而得到 removed=3001 / added=1。
        StringBuilder oldSb = new StringBuilder("OLD-HEAD\n");
        appendNumbered(oldSb, "L", 1, 4000);
        StringBuilder newSb = new StringBuilder();
        appendNumbered(newSb, "L", 1, 1000);
        newSb.append("NEW-TAIL\n");
        String oldText = oldSb.toString();
        String newText = newSb.toString();

        SubagentDiff.Result result = assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> SubagentDiff.compute(oldText, newText));

        assertEquals(4000, result.removed(), "降级按公共前后缀：首行不同、尾行不同 → before 4000 行全计删");
        assertEquals(1000, result.added(), "after 1000 行全计增（完整 LCS 会得到 removed=3001 / added=1）");
        assertEquals(SubagentDiff.lineCount(newText), result.lines(), "lines 仍等于新内容总行数");
        assertEquals(12, result.diff().size(), "降级预览也封顶 12 行并尽量填满");
        assertTrue(result.diff().stream().anyMatch(l -> "del".equals(l.type()) && "OLD-HEAD".equals(l.text())));
        assertTrue(result.diff().stream().anyMatch(l -> "add".equals(l.type()) && "L1".equals(l.text())));
    }

    @Test
    void fallbackKeepsSharedPrefixAndSuffixOutOfCountsAndShowsFirstDiffContext() {
        // before: C0..C399 (400) + D0..D4199 (4200) + T0..T99 (100) = 4700 行
        // after:  C0..C399 (400) + A0..A499 (500) + T0..T99 (100) = 1000 行
        // cells = 4701 * 1001 = 4,705,701 > 4M；公共前缀=400、公共后缀=100 → removed=4200 / added=500
        StringBuilder oldSb = new StringBuilder();
        appendNumbered(oldSb, "C", 0, 400);
        appendNumbered(oldSb, "D", 0, 4200);
        appendNumbered(oldSb, "T", 0, 100);
        StringBuilder newSb = new StringBuilder();
        appendNumbered(newSb, "C", 0, 400);
        appendNumbered(newSb, "A", 0, 500);
        appendNumbered(newSb, "T", 0, 100);

        SubagentDiff.Result result = assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> SubagentDiff.compute(oldSb.toString(), newSb.toString()));

        assertEquals(4200, result.removed(), "公共后缀 T0..T99 不计入删除");
        assertEquals(500, result.added(), "公共前缀 C0..C399 不计入新增");
        assertEquals(1000, result.lines());
        assertTrue(result.diff().size() <= 12, "预览封顶 12 行");
        assertTrue(result.diff().stream().anyMatch(l -> "same".equals(l.type()) && "C399".equals(l.text())),
            "首个差异前应带一行上下文");
        assertTrue(result.diff().stream().anyMatch(l -> "del".equals(l.type()) && "D0".equals(l.text())));
        assertTrue(result.diff().stream().anyMatch(l -> "add".equals(l.type()) && "A0".equals(l.text())));
    }

    @Test
    void fallbackHandlesIdenticalCrlfChineseEmptyAndTrailingNewlineBoundaries() {
        // 2000 x 2000 行：(2001)*(2001)=4,004,001 > 4M，走降级
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            sb.append("第").append(i).append("行\n");
        }
        String lf = sb.toString();
        String crlf = lf.replace("\n", "\r\n");

        SubagentDiff.Result identical = SubagentDiff.compute(crlf, lf);
        assertEquals(0, identical.added(), "CRLF 归一后完全相同");
        assertEquals(0, identical.removed());
        assertTrue(identical.diff().isEmpty());
        assertEquals(2000, identical.lines());

        SubagentDiff.Result noTrailingNewline = SubagentDiff.compute(crlf, lf.substring(0, lf.length() - 1));
        assertEquals(0, noTrailingNewline.added(), "末尾换行不额外造行");
        assertEquals(0, noTrailingNewline.removed());
        assertEquals(2000, noTrailingNewline.lines());

        SubagentDiff.Result bothEmpty = SubagentDiff.compute(null, "");
        assertEquals(0, bothEmpty.added());
        assertEquals(0, bothEmpty.removed());
        assertTrue(bothEmpty.diff().isEmpty());
        assertEquals(0, bothEmpty.lines());

        SubagentDiff.Result fromEmpty = SubagentDiff.compute("", lf);
        assertEquals(2000, fromEmpty.added());
        assertEquals(0, fromEmpty.removed());
        assertEquals(2000, fromEmpty.lines());
        assertTrue(fromEmpty.diff().size() <= 12);

        SubagentDiff.Result toEmpty = SubagentDiff.compute(lf, "");
        assertEquals(0, toEmpty.added());
        assertEquals(2000, toEmpty.removed());
        assertEquals(0, toEmpty.lines());
        assertTrue(toEmpty.diff().size() <= 12);
    }

    @Test
    void exactlyAtLcsCellBudgetStillUsesExactMatrixPath() {
        // n = m = 1999 → (n+1)*(m+1) = 2000 * 2000 = 4,000,000 恰好等于上限（不超）→ 仍走精确 LCS
        // before = OLD-HEAD + L1..L1998；after = L1..L1998 + NEW-TAIL → 共有 1998 行 → removed=1 / added=1
        StringBuilder oldSb = new StringBuilder("OLD-HEAD\n");
        appendNumbered(oldSb, "L", 1, 1999);
        StringBuilder newSb = new StringBuilder();
        appendNumbered(newSb, "L", 1, 1999);
        newSb.append("NEW-TAIL\n");

        SubagentDiff.Result result = assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> SubagentDiff.compute(oldSb.toString(), newSb.toString()));

        assertEquals(1, result.removed(), "预算内走精确 LCS；降级路径会把 1999 行都算作删");
        assertEquals(1, result.added());
        assertEquals(1999, result.lines());
    }
}
