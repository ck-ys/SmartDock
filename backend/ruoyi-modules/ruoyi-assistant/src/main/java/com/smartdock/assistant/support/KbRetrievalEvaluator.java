package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 知识库检索验收判分纯函数（Q4-1）：固定 10 题按「要点关键词全部命中 + 期望来源文档命中」
 * 判通过。只做文本要点核对，不调用外部模型；真实 WeKnora 内容验收另记，不混写。
 */
public final class KbRetrievalEvaluator {

    private KbRetrievalEvaluator() {
    }

    /** 单道验收用例（对应 assistant/kb-acceptance.json） */
    public record AcceptanceCase(
        String id,
        String question,
        List<String> expectKeywords,
        String expectSource,
        List<String> rubric
    ) {
        public AcceptanceCase {
            expectKeywords = expectKeywords == null ? List.of() : List.copyOf(expectKeywords);
            rubric = rubric == null ? List.of() : List.copyOf(rubric);
        }
    }

    /** 单道判分结果 */
    public record CaseVerdict(String id, boolean passed, String note) {
    }

    /** 按命中片段判一道题：关键词全部出现在命中文本中，且期望来源文档在命中标题中出现 */
    public static CaseVerdict evaluate(AcceptanceCase c, List<KbSearchHit> hits) {
        String id = c == null ? null : c.id();
        if (c == null || hits == null || hits.isEmpty()) {
            return new CaseVerdict(id, false, "无命中片段");
        }
        String expectSource = c.expectSource() == null ? "" : c.expectSource().trim();
        String expectSourceLower = expectSource.toLowerCase(Locale.ROOT);
        boolean sourceMatched = expectSource.isEmpty();
        StringBuilder corpus = new StringBuilder();
        for (KbSearchHit hit : hits) {
            if (hit == null) {
                continue;
            }
            if (hit.knowledgeTitle() != null) {
                corpus.append(hit.knowledgeTitle()).append('\n');
                if (!sourceMatched
                    && hit.knowledgeTitle().toLowerCase(Locale.ROOT).contains(expectSourceLower)) {
                    sourceMatched = true;
                }
            }
            if (hit.content() != null) {
                corpus.append(hit.content()).append('\n');
            }
        }
        String text = corpus.toString().toLowerCase(Locale.ROOT);
        List<String> missing = new ArrayList<>();
        for (String keyword : c.expectKeywords()) {
            if (keyword == null || keyword.isBlank()) {
                continue;
            }
            if (!text.contains(keyword.toLowerCase(Locale.ROOT))) {
                missing.add(keyword);
            }
        }
        if (!sourceMatched) {
            missing.add("来源:" + expectSource);
        }
        if (missing.isEmpty()) {
            return new CaseVerdict(id, true, "要点全部命中");
        }
        return new CaseVerdict(id, false, "未命中: " + String.join("、", missing));
    }
}
