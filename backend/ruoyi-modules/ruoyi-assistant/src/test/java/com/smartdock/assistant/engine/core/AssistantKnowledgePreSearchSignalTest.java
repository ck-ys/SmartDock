package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.vo.KbReferenceVo;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.agui.event.AguiEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 系统先查信号仓与 CUSTOM 事件转发（Q1）：status/references/query 字段契约、
 * 取一次即消费、空参数忽略、有界淘汰；enricher 在同批事件前插入 knowledge_pre_search 帧。
 */
@Tag("local")
class AssistantKnowledgePreSearchSignalTest {

    private static KbReferenceVo ref(int index, String name, String snippet, Integer page, String kb, Double score) {
        return new KbReferenceVo(index, name, snippet, page, kb, score);
    }

    private static AssistantKnowledgePreSearchSignal.Payload okPayload() {
        return new AssistantKnowledgePreSearchSignal.Payload("OK",
            List.of(ref(1, "员工手册.pdf", "<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>", null,
                "制度库", 0.82)), "年假几天");
    }

    @Test
    void 提交后取一次即消费_空线程或空载荷忽略() {
        AssistantKnowledgePreSearchSignal signal = new AssistantKnowledgePreSearchSignal();
        signal.submit("th-1", okPayload());
        signal.submit(null, okPayload());
        signal.submit("   ", okPayload());
        signal.submit("th-2", null);

        AssistantKnowledgePreSearchSignal.Payload got = signal.take("th-1");
        assertThat(got).isNotNull();
        assertThat(got.status()).isEqualTo("OK");
        assertThat(got.query()).isEqualTo("年假几天");
        assertThat(signal.take("th-1")).isNull();
        assertThat(signal.take("th-2")).isNull();
        assertThat(signal.take(null)).isNull();
    }

    @Test
    void 同一线程后提交覆盖前提交_超过上限淘汰最旧() {
        AssistantKnowledgePreSearchSignal signal = new AssistantKnowledgePreSearchSignal();
        signal.submit("same", new AssistantKnowledgePreSearchSignal.Payload("EMPTY", List.of(), "q1"));
        signal.submit("same", new AssistantKnowledgePreSearchSignal.Payload("DEGRADED", List.of(), "q2"));
        assertThat(signal.take("same").status()).isEqualTo("DEGRADED");

        for (int i = 0; i < 130; i++) {
            signal.submit("th-" + i, new AssistantKnowledgePreSearchSignal.Payload(
                "OK", List.of(), "q" + i));
        }
        assertThat(signal.take("th-0")).isNull();
        assertThat(signal.take("th-1")).isNull();
        assertThat(signal.take("th-129")).isNotNull();
    }

    @Test
    void payload字段契约_包含status_references与query_引用六个字段全带且空值保留() {
        AssistantKnowledgePreSearchSignal.Payload payload = new AssistantKnowledgePreSearchSignal.Payload("OK",
            List.of(ref(1, "员工手册.pdf", "<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>", null,
                "制度库", 0.82), ref(2, "考勤制度.docx", "s", 12, null, null)),
            "年假几天");
        Map<String, Object> value = payload.toValue();

        assertThat(new ArrayList<>(value.keySet())).containsExactly("status", "references", "query");
        assertThat(value.get("status")).isEqualTo("OK");
        assertThat(value.get("query")).isEqualTo("年假几天");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> references = (List<Map<String, Object>>) value.get("references");
        assertThat(references).hasSize(2);
        assertThat(new ArrayList<>(references.get(0).keySet()))
            .containsExactly("index", "fileName", "snippet", "page", "kbName", "score");
        assertThat(references.get(0).get("index")).isEqualTo(1);
        assertThat(references.get(0).get("fileName")).isEqualTo("员工手册.pdf");
        assertThat(references.get(0).get("snippet"))
            .isEqualTo("<untrusted_kb_snippet>年假 5 天</untrusted_kb_snippet>");
        assertThat(references.get(0).get("page")).isNull();
        assertThat(references.get(0).get("kbName")).isEqualTo("制度库");
        assertThat(references.get(0).get("score")).isEqualTo(0.82);
        assertThat(references.get(1).get("page")).isEqualTo(12);
        assertThat(references.get(1).get("kbName")).isNull();
        assertThat(references.get(1).get("score")).isNull();

        Map<String, Object> empty = new AssistantKnowledgePreSearchSignal.Payload("BLOCKED", null, null).toValue();
        assertThat(empty.get("references")).isEqualTo(List.of());
        assertThat(empty.get("query")).isEqualTo("");
    }

    @Test
    @SuppressWarnings("unchecked")
    void enricher转发knowledge_pre_search帧_插在本批事件最前且只发一次() {
        AssistantKnowledgePreSearchSignal signal = new AssistantKnowledgePreSearchSignal();
        signal.submit("th-pre", okPayload());
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, null, null, null, null, null, null);
        enricher.setKnowledgePreSearchSignal(signal);
        AguiStreamContext ctx = new AguiStreamContext("th-pre", "run-pre",
            AguiAdapterConfig.builder().build());
        List<AguiEvent> events = new ArrayList<>(
            List.of(new AguiEvent.TextMessageContent("th-pre", "run-pre", "m1", "你好")));

        List<AguiEvent> out = enricher.enrich(null, events, ctx);

        assertThat(out).hasSize(2);
        assertThat(out.get(0)).isInstanceOf(AguiEvent.Custom.class);
        AguiEvent.Custom custom = (AguiEvent.Custom) out.get(0);
        assertThat(custom.name()).isEqualTo("knowledge_pre_search");
        Map<String, Object> value = (Map<String, Object>) custom.value();
        assertThat(value.get("status")).isEqualTo("OK");
        assertThat(value.get("query")).isEqualTo("年假几天");
        List<Map<String, Object>> refs = (List<Map<String, Object>>) value.get("references");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).get("fileName")).isEqualTo("员工手册.pdf");
        assertThat(out.get(1)).isSameAs(events.get(0));

        List<AguiEvent> second = enricher.enrich(null,
            new ArrayList<>(List.of(new AguiEvent.TextMessageContent("th-pre", "run-pre", "m2", "再一条"))), ctx);
        assertThat(second).hasSize(1);
        assertThat(second.get(0)).isInstanceOf(AguiEvent.TextMessageContent.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 空事件批不消费先查信号_下一批非空事件仍能带上knowledge_pre_search帧() {
        AssistantKnowledgePreSearchSignal signal = new AssistantKnowledgePreSearchSignal();
        signal.submit("th-pre", okPayload());
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, null, null, null, null, null, null);
        enricher.setKnowledgePreSearchSignal(signal);
        AguiStreamContext ctx = new AguiStreamContext("th-pre", "run-pre",
            AguiAdapterConfig.builder().build());

        // 真实链路：空事件批（ModelCallStartEvent 等内部事件）先到，不得消费信号
        List<AguiEvent> emptyOut = enricher.enrich(null, new ArrayList<>(), ctx);
        assertThat(emptyOut).isEmpty();
        List<AguiEvent> out = enricher.enrich(null,
            new ArrayList<>(List.of(new AguiEvent.TextMessageContent("th-pre", "run-pre", "m1", "你好"))), ctx);
        assertThat(out).hasSize(2);
        assertThat(out.get(0)).isInstanceOf(AguiEvent.Custom.class);
        assertThat(((AguiEvent.Custom) out.get(0)).name()).isEqualTo("knowledge_pre_search");
        assertThat(((Map<String, Object>) ((AguiEvent.Custom) out.get(0)).value()).get("status")).isEqualTo("OK");
        assertThat(out.get(1)).isInstanceOf(AguiEvent.TextMessageContent.class);
    }

    @Test
    void 未配置信号时enricher原样返回事件() {
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, null, null, null, null, null, null);
        AguiStreamContext ctx = new AguiStreamContext("th-none", "run-none",
            AguiAdapterConfig.builder().build());
        List<AguiEvent> events = new ArrayList<>(List.of(
            new AguiEvent.TextMessageContent("th-none", "run-none", "m1", "hi")));

        List<AguiEvent> out = enricher.enrich(null, events, ctx);

        assertThat(out).hasSize(1);
        assertThat(out.get(0)).isSameAs(events.get(0));
    }
}
