package com.smartdock.assistant.engine.core;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 系统先查检索查询纯函数（Q1）：本轮问题为主；追问（短句 ≤30 字或关键词开头/结尾）拼上一轮
 * 问答；总长截到 500 字且保留本轮问题；空白/控制字符归一。
 */
@Tag("local")
class KnowledgePreSearchQueryTest {

    private static Msg user(String text) {
        return Msg.builderForRole(MsgRole.USER).textContent(text).build();
    }

    private static Msg assistant(String text) {
        return Msg.builderForRole(MsgRole.ASSISTANT).textContent(text).build();
    }

    @Test
    void 空消息或没有USER返回空串() {
        assertThat(KnowledgePreSearchQuery.compose(null)).isEmpty();
        assertThat(KnowledgePreSearchQuery.compose(List.of())).isEmpty();
        assertThat(KnowledgePreSearchQuery.compose(List.of(assistant("上一轮回答")))).isEmpty();
        assertThat(KnowledgePreSearchQuery.compose(List.of(user("   \n\t  ")))).isEmpty();
    }

    @Test
    void 单条用户消息直接使用并归一空白和控制字符() {
        String out = KnowledgePreSearchQuery.compose(List.of(
            user("  员工\n年假\t几天\u0000？  ")));

        assertThat(out).isEqualTo("员工 年假 几天？");
    }

    @Test
    void 没有上一轮助手文本时只返回本轮问题() {
        String out = KnowledgePreSearchQuery.compose(List.of(
            user("上次的问题"),
            assistant("   "),
            user("那病假呢？")));

        assertThat(out).isEqualTo("那病假呢？");
    }

    @Test
    void 短句追问拼上一轮问答() {
        String out = KnowledgePreSearchQuery.compose(List.of(
            user("年假几天"),
            assistant("员工每年有5天年假"),
            user("那病假呢？")));

        assertThat(out).isEqualTo("上一轮问：年假几天 上一轮答：员工每年有5天年假 本轮问：那病假呢？");
        assertThat(KnowledgePreSearchQuery.isFollowUp("那病假呢？")).isTrue();
    }

    @Test
    void 关键词开头或结尾的长句也按追问拼接() {
        String longStart = "为什么刚才提到的年假天数在试用期员工身上会按比例折算这是怎么规定的";
        String outStart = KnowledgePreSearchQuery.compose(List.of(
            user("年假几天"),
            assistant("员工每年有5天年假"),
            user(longStart)));
        assertThat(outStart).startsWith("上一轮问：年假几天 上一轮答：员工每年有5天年假 本轮问：" + longStart);
        assertThat(KnowledgePreSearchQuery.isFollowUp(longStart)).isTrue();

        String longEnd = "请详细说明公司差旅报销中关于住宿标准和交通补贴的全部细则到底如何执行吗";
        String outEnd = KnowledgePreSearchQuery.compose(List.of(
            user("差旅怎么报"),
            assistant("住宿每天300元"),
            user(longEnd)));
        assertThat(outEnd).contains("上一轮问：差旅怎么报").endsWith("本轮问：" + longEnd);
        assertThat(KnowledgePreSearchQuery.isFollowUp(longEnd)).isTrue();
    }

    @Test
    void 非追问长句只返回本轮问题() {
        String longQuestion = "请把公司差旅报销中关于住宿标准、交通补贴和餐饮报销的全部细则完整说明一遍";
        assertThat(KnowledgePreSearchQuery.isFollowUp(longQuestion)).isFalse();

        String out = KnowledgePreSearchQuery.compose(List.of(
            user("年假几天"),
            assistant("员工每年有5天年假"),
            user(longQuestion)));

        assertThat(out).isEqualTo(longQuestion);
        assertThat(out).doesNotContain("上一轮问");
    }

    @Test
    void 总长不超过500字并保留本轮问题() {
        String prevQ = "上一轮提问".repeat(30);
        String prevA = "上一轮回答内容".repeat(200);
        String current = "那这个呢？";
        String out = KnowledgePreSearchQuery.compose(List.of(
            user(prevQ),
            assistant(prevA),
            user(current)));

        assertThat(out.codePointCount(0, out.length())).isLessThanOrEqualTo(500);
        assertThat(out).contains("上一轮问：").contains("本轮问：").endsWith("本轮问：" + current);
    }

    @Test
    void 超长本轮问题单独截到500字() {
        String raw = "问".repeat(600);
        String out = KnowledgePreSearchQuery.compose(List.of(user(raw)));

        assertThat(out.codePointCount(0, out.length())).isLessThanOrEqualTo(500);
        assertThat(out).startsWith("问".repeat(480));
        assertThat(out).endsWith("…");
    }

    @Test
    void 多段助手消息取最近一段有文本的作为上一轮回答_跳过纯工具调用() {
        Msg toolOnly = Msg.builderForRole(MsgRole.ASSISTANT)
            .content(ToolUseBlock.builder().id("call-1").name("knowledge_search")
                .input(Map.of("query", "q")).build())
            .build();
        String out = KnowledgePreSearchQuery.compose(List.of(
            user("年假几天"),
            toolOnly,
            assistant("最终回答：每年5天"),
            user("继续")));

        assertThat(out).isEqualTo("上一轮问：年假几天 上一轮答：最终回答：每年5天 本轮问：继续");
    }

    @Test
    void 无空格长追问超30字但无关键词不拼接() {
        String question = "请说明公司关于员工加班调休和节假日值班补偿的具体规定以及申请审批流程";
        assertThat(KnowledgePreSearchQuery.isFollowUp(question)).isFalse();
    }

    @Test
    void currentQuestion只取本轮问题_不含上一轮助手回答() {
        List<Msg> messages = List.of(
            user("年假几天"),
            assistant("员工每年有5天年假"),
            user("  那\n病假呢？  "));
        assertThat(KnowledgePreSearchQuery.currentQuestion(messages)).isEqualTo("那 病假呢？");
        assertThat(KnowledgePreSearchQuery.compose(messages)).contains("上一轮答：员工每年有5天年假");
        assertThat(KnowledgePreSearchQuery.currentQuestion(List.of(assistant("只有回答")))).isEmpty();
        assertThat(KnowledgePreSearchQuery.currentQuestion(null)).isEmpty();
    }
}
