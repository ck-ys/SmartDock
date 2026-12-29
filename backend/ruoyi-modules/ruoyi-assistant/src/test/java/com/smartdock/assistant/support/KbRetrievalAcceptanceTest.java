package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.gateway.kb.KbDocumentStatus;
import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;
import com.smartdock.assistant.domain.gateway.kb.KbSearchOutcome;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.KbUploadFile;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.smartdock.assistant.support.KbRetrievalEvaluator.AcceptanceCase;
import com.smartdock.assistant.support.KbRetrievalEvaluator.CaseVerdict;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 知识库检索验收题（Q4-1）：读 classpath 固定 10 题 + 本地模拟连接自动验收 10/10，
 * 并校验 kb-acceptance-result.json 与实跑结果、题目文本严格一致（不许伪称真机通过）。
 */
@Tag("local")
class KbRetrievalAcceptanceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CASES_RESOURCE = "assistant/kb-acceptance.json";
    private static final String RESULT_RESOURCE = "assistant/kb-acceptance-result.json";

    private static JsonNode readJson(String resource) throws Exception {
        try (InputStream in = KbRetrievalAcceptanceTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as("classpath 缺少资源 " + resource).isNotNull();
            return JSON.readTree(in);
        }
    }

    private static List<AcceptanceCase> readCases(JsonNode root) {
        List<AcceptanceCase> cases = new ArrayList<>();
        for (JsonNode node : root.path("cases")) {
            List<String> keywords = new ArrayList<>();
            for (JsonNode kw : node.path("expectKeywords")) {
                keywords.add(kw.asText());
            }
            List<String> rubric = new ArrayList<>();
            for (JsonNode r : node.path("rubric")) {
                rubric.add(r.asText());
            }
            cases.add(new AcceptanceCase(node.path("id").asText(), node.path("question").asText(),
                keywords, node.path("expectSource").asText(null), rubric));
        }
        return cases;
    }

    /** 本地桩 provider：按题目返回包含要点与来源的固定命中片段，不连外网、不接真实 WeKnora */
    private static KnowledgeProvider stubProvider(Map<String, AcceptanceCase> byQuestion) {
        return new KnowledgeProvider() {
            @Override
            public String type() {
                return "WEKNORA";
            }

            @Override
            public ProviderCapabilities capabilities() {
                return new ProviderCapabilities(true, true, false, false, false, false);
            }

            @Override
            public KbTestResultVo testConnection(KbConnection conn, String plainKey) {
                throw new UnsupportedOperationException("stub");
            }

            @Override
            public List<KbKnowledgeBaseVo> listKnowledgeBases(KbConnection conn, String plainKey) {
                throw new UnsupportedOperationException("stub");
            }

            @Override
            public KbSearchOutcome search(KbConnection conn, String plainKey, KbSearchQuery request) {
                AcceptanceCase c = byQuestion.get(request.query());
                if (c == null) {
                    return new KbSearchOutcome(List.of());
                }
                String content = "要点：" + String.join("；", c.expectKeywords())
                    + "。" + String.join("；", c.rubric());
                KbSearchHit hit = new KbSearchHit("hit-" + c.id(), content, "doc-" + c.id(),
                    c.expectSource(), 0.92, "kb-demo", 1);
                return new KbSearchOutcome(List.of(hit));
            }

            @Override
            public List<KbDocumentStatus> listDocuments(KbConnection conn, String plainKey, String kbId,
                                                        int page, int size) {
                throw new UnsupportedOperationException("stub");
            }

            @Override
            public KbDocumentStatus uploadDocument(KbConnection conn, String plainKey, String kbId,
                                                   KbUploadFile file) {
                throw new UnsupportedOperationException("stub");
            }

            @Override
            public void deleteDocument(KbConnection conn, String plainKey, String kbId, String externalDocId) {
                throw new UnsupportedOperationException("stub");
            }

            @Override
            public void retryDocument(KbConnection conn, String plainKey, String kbId, String externalDocId) {
                throw new UnsupportedOperationException("stub");
            }
        };
    }

    @Test
    void tenFixedCasesAllPassWithLocalStubProvider() throws Exception {
        List<AcceptanceCase> cases = readCases(readJson(CASES_RESOURCE));
        assertThat(cases).hasSize(10);
        assertThat(cases).extracting(AcceptanceCase::id).doesNotHaveDuplicates();

        Map<String, AcceptanceCase> byQuestion = new LinkedHashMap<>();
        for (AcceptanceCase c : cases) {
            assertThat(c.id()).as("用例编号不能为空").isNotBlank();
            assertThat(c.question()).as("用例问题不能为空").isNotBlank();
            assertThat(c.expectKeywords()).as("每道题至少 2 个要点关键词: " + c.id())
                .hasSizeGreaterThanOrEqualTo(2);
            assertThat(c.expectSource()).as("每道题要有期望来源文档: " + c.id()).isNotBlank();
            assertThat(c.rubric()).as("每道题至少 2 条判分要点: " + c.id())
                .hasSizeGreaterThanOrEqualTo(2);
            byQuestion.put(c.question(), c);
        }

        KnowledgeProvider stub = stubProvider(byQuestion);
        int passed = 0;
        for (AcceptanceCase c : cases) {
            KbSearchOutcome outcome = stub.search(null, null,
                new KbSearchQuery(c.question(), List.of("kb-demo"), 3, 0.3));
            CaseVerdict verdict = KbRetrievalEvaluator.evaluate(c, outcome.hits());
            assertThat(verdict.passed()).as("用例应通过: " + c.id() + " / " + verdict.note()).isTrue();
            if (verdict.passed()) {
                passed++;
            }
        }
        assertThat(passed).isEqualTo(10);
    }

    @Test
    void resultFileMatchesActualRunAndNeverClaimsLiveWeKnoraPass() throws Exception {
        List<AcceptanceCase> cases = readCases(readJson(CASES_RESOURCE));
        JsonNode result = readJson(RESULT_RESOURCE);

        assertThat(result.path("checkedAt").asText()).isEqualTo("2026-12-28");
        assertThat(result.path("total").asInt()).isEqualTo(10);
        assertThat(result.path("passed").asInt()).isEqualTo(10);
        String method = result.path("method").asText();
        assertThat(method).contains("本地模拟连接自动验收").contains("待部署环境复测");
        assertThat(method + result.toString()).doesNotContain("真机通过").doesNotContain("WeKnora 实测通过");

        Map<String, AcceptanceCase> byQuestion = new LinkedHashMap<>();
        for (AcceptanceCase c : cases) {
            byQuestion.put(c.question(), c);
        }
        KnowledgeProvider stub = stubProvider(byQuestion);
        JsonNode resultCases = result.path("cases");
        assertThat(resultCases.size()).isEqualTo(cases.size());
        int actualPassed = 0;
        for (int i = 0; i < cases.size(); i++) {
            AcceptanceCase c = cases.get(i);
            JsonNode rc = resultCases.get(i);
            assertThat(rc.path("id").asText()).as("结果与题目顺序/编号需一致").isEqualTo(c.id());
            assertThat(rc.path("question").asText()).isEqualTo(c.question());
            KbSearchOutcome outcome = stub.search(null, null,
                new KbSearchQuery(c.question(), List.of("kb-demo"), 3, 0.3));
            boolean actual = KbRetrievalEvaluator.evaluate(c, outcome.hits()).passed();
            assertThat(rc.path("passed").asBoolean()).as("结果文件与实跑不一致: " + c.id())
                .isEqualTo(actual);
            if (actual) {
                actualPassed++;
            }
        }
        assertThat(actualPassed).isEqualTo(result.path("passed").asInt()).isEqualTo(10);
    }

    @Test
    void evaluatorSourceMatchIgnoresCase() {
        AcceptanceCase c = new AcceptanceCase("Q-C", "问题", List.of("关键词甲"),
            "WeKnora 使用指南", List.of("要点一"));
        CaseVerdict v = KbRetrievalEvaluator.evaluate(c, List.of(
            new KbSearchHit("1", "关键词甲", "k", "weknora 使用指南", 0.9, "kb", 1)));
        assertThat(v.passed()).as("来源匹配应忽略大小写: " + v.note()).isTrue();
    }

    @Test
    void evaluatorRejectsEmptyMissingKeywordAndWrongSource() {
        AcceptanceCase c = new AcceptanceCase("Q-X", "问题", List.of("关键词甲", "关键词乙"),
            "来源文档", List.of("要点一", "要点二"));

        CaseVerdict empty = KbRetrievalEvaluator.evaluate(c, List.of());
        assertThat(empty.passed()).isFalse();

        CaseVerdict missingKeyword = KbRetrievalEvaluator.evaluate(c, List.of(
            new KbSearchHit("1", "只包含关键词甲", "k", "来源文档", 0.9, "kb", 1)));
        assertThat(missingKeyword.passed()).isFalse();
        assertThat(missingKeyword.note()).contains("关键词乙");

        CaseVerdict wrongSource = KbRetrievalEvaluator.evaluate(c, List.of(
            new KbSearchHit("2", "关键词甲 关键词乙", "k", "别的文档", 0.9, "kb", 1)));
        assertThat(wrongSource.passed()).isFalse();
        assertThat(wrongSource.note()).contains("来源文档");

        CaseVerdict pass = KbRetrievalEvaluator.evaluate(c, List.of(
            new KbSearchHit("3", "包含关键词甲与关键词乙", "k", "来源文档", 0.9, "kb", 1)));
        assertThat(pass.passed()).isTrue();
    }
}
