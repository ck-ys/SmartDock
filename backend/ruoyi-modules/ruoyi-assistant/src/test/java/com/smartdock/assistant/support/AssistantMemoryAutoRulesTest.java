package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆自动记跳过规则与提取解析（P1-6，纯函数）：口水词表、合格用户文本、重试退避、JSON 解析、原因码分类。
 */
@Tag("local")
class AssistantMemoryAutoRulesTest {

    private static AssistantMemoryAutoRules.Msg user(String content) {
        return new AssistantMemoryAutoRules.Msg("user", content);
    }

    private static AssistantMemoryAutoRules.Msg assistant(String content) {
        return new AssistantMemoryAutoRules.Msg("assistant", content);
    }

    // ===== 口水词表 =====

    @Test
    void stopWordsRecognizedIgnoringCaseAndTrailingPunctuation() {
        for (String word : List.of("好", "好的", "嗯", "继续", "谢谢", "可以", "行",
            "ok", "go", "是的", "对", "不用", "取消")) {
            assertTrue(AssistantMemoryAutoRules.isStopWord(word), "表内词: " + word);
        }
        for (String word : List.of("OK", "Ok!", "GO。", "好的。", "继续！！", " 谢谢  ",
            "可以…", "是的？", "对。", "取消!", "行~", "go.")) {
            assertTrue(AssistantMemoryAutoRules.isStopWord(word), "大小写/句末标点归一后: " + word);
        }
        for (String text : List.of("帮我记住", "好的请帮我记住", "继续吧", "谢谢你的帮助", "可以这样做吗",
            "行吧你决定", "okay", "going", "是的呀", "对啊", "不用了谢谢", "取消这个任务",
            "记住我喜欢深色模式", "以后都用这个格式", "嗯嗯好的吧", "好的呢", "好的，请帮我记住")) {
            assertFalse(AssistantMemoryAutoRules.isStopWord(text), "不是口水词: " + text);
        }
        assertFalse(AssistantMemoryAutoRules.isStopWord(null));
        assertFalse(AssistantMemoryAutoRules.isStopWord("   "));
    }

    // ===== 合格用户文本 =====

    @Test
    void noUserTextOrOnlyAssistantNeverQualifies() {
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(null));
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of()));
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(assistant("好的"))),
            "只有助手消息");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user(""), assistant("好的"))),
            "用户消息在最后一条助手之前");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("   "), assistant("好的"))),
            "空白用户消息在前不算");
    }

    @Test
    void userTextAfterLastAssistantMustHaveAtLeastFourCharsAndNotBeStopWord() {
        assertTrue(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("帮我记住"))), "4 个字合格");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("继续吧"))), "3 个字不合格");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("可以吗"))), "3 个字不合格");
        assertTrue(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("  帮我记住  "))), "trim 后 4 个字");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(user("  你好  "))), "trim 后 2 个字");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(assistant("上轮"), user("好的"))),
            "口水词不算");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(List.of(assistant("上轮"), user("OK!!"))),
            "带标点口水词不算");
        assertTrue(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(assistant("上轮"), user("以后都用这个格式"))), "最后一条助手之后有合格用户消息");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(user("以后都用这个格式"), assistant("收到"))), "合格消息在最后一条助手之前不算");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(assistant("第一轮"), user("帮我记住"), assistant("第二轮"), user("继续"))),
            "只看最后一条助手之后：后面的用户消息是口水词");
        assertTrue(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(assistant("第一轮"), user("帮我记住"), assistant("第二轮"), user("继续"), user("以后都这样写"))),
            "最后一条助手之后任一条合格用户消息即可");
        assertFalse(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(user("帮我记住"), assistant("第一轮"), user("   "))), "空白用户消息不算");
        assertTrue(AssistantMemoryAutoRules.hasQualifiedUserText(
            List.of(new AssistantMemoryAutoRules.Msg("USER", "以后都这样写"))), "角色大小写不敏感");
    }

    // ===== 退避时间表 =====

    @Test
    void retryBackoffIsOneFiveFifteenMinutesThenEmpty() {
        assertEquals(OptionalInt.of(1), AssistantMemoryAutoRules.delayMinutesForRetry(1));
        assertEquals(OptionalInt.of(5), AssistantMemoryAutoRules.delayMinutesForRetry(2));
        assertEquals(OptionalInt.of(15), AssistantMemoryAutoRules.delayMinutesForRetry(3));
        assertTrue(AssistantMemoryAutoRules.delayMinutesForRetry(4).isEmpty(), "超过 MAX_RETRIES 返回空");
        assertTrue(AssistantMemoryAutoRules.delayMinutesForRetry(0).isEmpty());
        assertTrue(AssistantMemoryAutoRules.delayMinutesForRetry(-1).isEmpty());
        assertEquals(3, AssistantMemoryAutoRules.MAX_RETRIES);
    }

    // ===== 提取解析 =====

    @Test
    void parsesCanonicalJsonWithAllFields() {
        String raw = "{\"memories\":[{\"title\":\"深色模式\",\"summary\":\"偏好深色\","
            + "\"content\":\"用户喜欢深色模式\",\"why\":\"界面偏好\","
            + "\"applies_when\":\"涉及界面时\",\"memory_type\":\"preference\"}]}";
        AssistantMemoryAutoRules.Extraction ex = AssistantMemoryAutoRules.parseExtraction(raw);
        assertTrue(ex.parsed());
        assertEquals(1, ex.memories().size());
        AssistantMemoryAutoRules.Extracted m = ex.memories().get(0);
        assertEquals("深色模式", m.title());
        assertEquals("偏好深色", m.summary());
        assertEquals("用户喜欢深色模式", m.content());
        assertEquals("界面偏好", m.why());
        assertEquals("涉及界面时", m.appliesWhen(), "applies_when 映射到 appliesWhen");
        assertEquals("preference", m.memoryType(), "memory_type 映射到 memoryType");
    }

    @Test
    void parsesCodeFenceAndSurroundingProse() {
        String fenced = "```json\n{\"memories\":[{\"content\":\"偏好中文回复\"}]}\n```";
        AssistantMemoryAutoRules.Extraction ex1 = AssistantMemoryAutoRules.parseExtraction(fenced);
        assertTrue(ex1.parsed(), "代码围栏必须容忍");
        assertEquals("偏好中文回复", ex1.memories().get(0).content());

        String prose = "好的，下面是提取结果：\n{\"memories\":[{\"content\":\"周一先发周报\"}]}\n以上，请查收。";
        AssistantMemoryAutoRules.Extraction ex2 = AssistantMemoryAutoRules.parseExtraction(prose);
        assertTrue(ex2.parsed(), "前后说明文字必须容忍");
        assertEquals("周一先发周报", ex2.memories().get(0).content());
    }

    @Test
    void missingMemoriesKeyIsSuccessWithEmptyList() {
        AssistantMemoryAutoRules.Extraction ex = AssistantMemoryAutoRules.parseExtraction("{\"foo\":1}");
        assertTrue(ex.parsed(), "memories 缺键算解析成功");
        assertTrue(ex.memories().isEmpty());

        AssistantMemoryAutoRules.Extraction empty = AssistantMemoryAutoRules.parseExtraction("{\"memories\":[]}");
        assertTrue(empty.parsed());
        assertTrue(empty.memories().isEmpty());
    }

    @Test
    void dropsEntriesWithBlankContent() {
        String raw = "{\"memories\":["
            + "{\"content\":\"\"},"
            + "{\"content\":\"   \"},"
            + "{\"content\":null,\"title\":\"空\"},"
            + "{\"content\":\"有效内容\",\"title\":\"保留\"}]}";
        AssistantMemoryAutoRules.Extraction ex = AssistantMemoryAutoRules.parseExtraction(raw);
        assertTrue(ex.parsed());
        assertEquals(1, ex.memories().size());
        assertEquals("有效内容", ex.memories().get(0).content());
        assertEquals("保留", ex.memories().get(0).title());
    }

    @Test
    void moreThanThreeEntriesKeepsFirstThreeValidOnes() {
        StringBuilder sb = new StringBuilder("{\"memories\":[");
        for (int i = 1; i <= 5; i++) {
            if (i > 1) {
                sb.append(',');
            }
            sb.append("{\"content\":\"第").append(i).append("条\"}");
        }
        sb.append("]}");
        AssistantMemoryAutoRules.Extraction ex = AssistantMemoryAutoRules.parseExtraction(sb.toString());
        assertTrue(ex.parsed());
        assertEquals(3, ex.memories().size());
        assertEquals("第1条", ex.memories().get(0).content());
        assertEquals("第2条", ex.memories().get(1).content());
        assertEquals("第3条", ex.memories().get(2).content());
        assertEquals(3, AssistantMemoryAutoRules.MAX_PER_TURN);
    }

    @Test
    void invalidJsonOrWrongShapeIsParsedFalse() {
        assertFalse(AssistantMemoryAutoRules.parseExtraction(null).parsed());
        assertFalse(AssistantMemoryAutoRules.parseExtraction("   ").parsed());
        AssistantMemoryAutoRules.Extraction bad = AssistantMemoryAutoRules.parseExtraction("完全不是 JSON");
        assertFalse(bad.parsed());
        assertTrue(bad.memories().isEmpty());
        assertFalse(AssistantMemoryAutoRules.parseExtraction("```json\n{\"memories\": [\n```").parsed());
        assertFalse(AssistantMemoryAutoRules.parseExtraction("{\"memories\":\"oops\"}").parsed(),
            "memories 不是数组算坏形状");
        assertFalse(AssistantMemoryAutoRules.parseExtraction("[1,2,3]").parsed(), "根不是对象");
    }

    // ===== 原因码分类 =====

    @Test
    void permanentAndRetryableReasonClassification() {
        for (String reason : List.of(AssistantMemoryAutoRules.SWITCH_OFF, AssistantMemoryAutoRules.EXPLICIT_SAVED,
            AssistantMemoryAutoRules.NO_USER_TEXT, AssistantMemoryAutoRules.MEMORY_FULL,
            AssistantMemoryAutoRules.TURN_GONE, AssistantMemoryAutoRules.QUOTA)) {
            assertTrue(AssistantMemoryAutoRules.isPermanentSkip(reason), "永久不重试: " + reason);
        }
        for (String reason : List.of(AssistantMemoryAutoRules.MODEL_ERROR, AssistantMemoryAutoRules.PARSE_ERROR,
            AssistantMemoryAutoRules.SAVE_FAILED)) {
            assertFalse(AssistantMemoryAutoRules.isPermanentSkip(reason), "可重试: " + reason);
        }
        assertFalse(AssistantMemoryAutoRules.isPermanentSkip(null));
        assertFalse(AssistantMemoryAutoRules.isPermanentSkip("UNKNOWN"));
    }
}
