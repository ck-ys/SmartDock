package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.model.AssistantMessage;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 分享回合选择（§5 Q8-S）：空 turn_indexes = 全部已完成回合；指定了编号只取对应已完成回合；
 * 未完成（无 assistant 回复）/仅 partial 的回合不出现在分享内容；system 分隔条与已 superseded 行不分享。
 */
@Tag("local")
class ShareTurnsTest {

    private static final Date T = new Date(1_800_000_000_000L);

    private static AssistantMessage msg(long id, String role, String content, String endReason, Date supersededAt) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        m.setRole(role);
        m.setContent(content);
        m.setEndReason(endReason);
        m.setSupersededAt(supersededAt);
        m.setCreateTime(T);
        return m;
    }

    @Test
    void 参数归一化_去重排序_空与非法() {
        assertThat(ShareTurns.normalizeIndexes(null)).isEmpty();
        assertThat(ShareTurns.normalizeIndexes(List.of())).isEmpty();
        assertThat(ShareTurns.normalizeIndexes(Arrays.asList(2, 0, 2, 1, 0))).containsExactly(0, 1, 2);

        for (List<Integer> bad : Arrays.asList(Arrays.asList((Integer) null), Arrays.asList(1, -1),
            Arrays.asList(0, null))) {
            assertThatThrownBy(() -> ShareTurns.normalizeIndexes(new ArrayList<>(bad)))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
    }

    @Test
    void 参数归一化_数量与编号有上限() {
        List<Integer> atLimit = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            atLimit.add(i);
        }
        assertThat(ShareTurns.normalizeIndexes(atLimit)).hasSize(1000);

        List<Integer> tooMany = new ArrayList<>(atLimit);
        tooMany.add(1000);
        assertThatThrownBy(() -> ShareTurns.normalizeIndexes(tooMany))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThat(ShareTurns.normalizeIndexes(List.of(100_000))).containsExactly(100_000);
        assertThatThrownBy(() -> ShareTurns.normalizeIndexes(List.of(100_001)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 回合编号JSON编解码_脏数据按空处理() {
        assertThat(ShareTurns.encodeIndexes(null)).isNull();
        assertThat(ShareTurns.encodeIndexes(List.of())).isNull();
        assertThat(ShareTurns.encodeIndexes(List.of(0, 2))).isEqualTo("[0,2]");
        assertThat(ShareTurns.parseIndexes("[0,2]")).containsExactly(0, 2);
        assertThat(ShareTurns.parseIndexes(null)).isEmpty();
        assertThat(ShareTurns.parseIndexes("  ")).isEmpty();
        assertThat(ShareTurns.parseIndexes("not-json")).isEmpty();
        assertThat(ShareTurns.parseIndexes("{\"a\":1}")).isEmpty();
        assertThat(ShareTurns.parseIndexes("[-1, 0, null, 2]")).containsExactly(0, 2);
    }

    @Test
    void 默认分享全部已完成回合_跳过未完成与partial与system() {
        List<AssistantMessage> messages = List.of(
            msg(1, "user", "q1", null, null),
            msg(2, "assistant", "a1", "normal", null),
            msg(3, "user", "q2-no-answer", null, null),
            msg(4, "user", "q3-partial", null, null),
            msg(5, "assistant", "partial-a", "partial", null),
            msg(6, "system", "{\"type\":\"compaction\"}", null, null),
            msg(7, "user", "q4", null, null),
            msg(8, "assistant", "a4", "stop", null));

        List<ShareTurns.TurnMessage> turns = ShareTurns.select(messages, null);

        assertThat(turns).extracting(ShareTurns.TurnMessage::index).containsExactly(0, 0, 3, 3);
        assertThat(turns).extracting(ShareTurns.TurnMessage::role).containsExactly("user", "assistant", "user", "assistant");
        assertThat(turns).extracting(ShareTurns.TurnMessage::content).containsExactly("q1", "a1", "q4", "a4");
        assertThat(ShareTurns.select(messages, List.of())).isEqualTo(turns);
    }

    @Test
    void 指定turnIndexes只取已完成且按原顺序_不存在的编号忽略() {
        List<AssistantMessage> messages = List.of(
            msg(1, "user", "q1", null, null),
            msg(2, "assistant", "a1", "normal", null),
            msg(3, "user", "q2", null, null),
            msg(4, "assistant", "a2", "normal", null),
            msg(5, "user", "q3-incomplete", null, null));

        List<ShareTurns.TurnMessage> picked = ShareTurns.select(messages, List.of(2, 0, 99));

        assertThat(picked).extracting(ShareTurns.TurnMessage::index).containsExactly(0, 0);
        assertThat(ShareTurns.select(messages, List.of(1))).extracting(ShareTurns.TurnMessage::index)
            .containsExactly(1, 1);
        assertThat(ShareTurns.select(messages, List.of(2))).as("未完成回合即使被选中也不输出").isEmpty();
        assertThat(ShareTurns.select(messages, null)).extracting(ShareTurns.TurnMessage::index)
            .containsExactly(0, 0, 1, 1);
    }

    @Test
    void superseded行不分享且剩余回合重新编号() {
        List<AssistantMessage> messages = List.of(
            msg(1, "user", "q1", null, null),
            msg(2, "assistant", "a1", "normal", null),
            msg(3, "user", "q2-retired", null, T),
            msg(4, "assistant", "a2-retired", "normal", T),
            msg(5, "user", "q3", null, null),
            msg(6, "assistant", "a3", "normal", null));

        List<ShareTurns.TurnMessage> turns = ShareTurns.select(messages, null);

        assertThat(turns).extracting(ShareTurns.TurnMessage::content).containsExactly("q1", "a1", "q3", "a3");
        assertThat(turns).extracting(ShareTurns.TurnMessage::index).containsExactly(0, 0, 1, 1);
        assertThat(ShareTurns.select(messages, List.of(1))).extracting(ShareTurns.TurnMessage::content)
            .containsExactly("q3", "a3");
    }

    @Test
    void 空消息或孤立assistant不产回合() {
        assertThat(ShareTurns.select(null, null)).isEmpty();
        assertThat(ShareTurns.select(List.of(), null)).isEmpty();
        assertThat(ShareTurns.select(List.of(msg(1, "assistant", "orphan", "normal", null)), null)).isEmpty();
    }

    @Test
    void 权威回合列表_序号完成判定与摘要与select同口径() {
        List<AssistantMessage> messages = List.of(
            msg(11, "user", "q1", null, null),
            msg(12, "assistant", "a1  ", "normal", null),
            msg(13, "user", "q2-no-answer", null, null),
            msg(14, "user", "q3-partial", null, null),
            msg(15, "assistant", "partial-a", "partial", null),
            msg(16, "system", "{\"type\":\"compaction\"}", null, null),
            msg(17, "user", "q4", null, null),
            msg(18, "assistant", "a4", "stop", null));

        List<ShareTurns.TurnOption> options = ShareTurns.summarize(messages);

        assertThat(options).extracting(ShareTurns.TurnOption::index).containsExactly(0, 1, 2, 3);
        assertThat(options).extracting(ShareTurns.TurnOption::messageId).containsExactly(11L, 13L, 14L, 17L);
        assertThat(options).extracting(ShareTurns.TurnOption::prompt)
            .containsExactly("q1", "q2-no-answer", "q3-partial", "q4");
        assertThat(options).extracting(ShareTurns.TurnOption::completed).containsExactly(true, false, false, true);
        assertThat(options.get(0).summary()).isEqualTo("a1");
        assertThat(options.get(1).summary()).isEmpty();
        assertThat(options.get(3).summary()).isEqualTo("a4");
        assertThat(ShareTurns.summarize(null)).isEmpty();
        assertThat(ShareTurns.summarize(List.of())).isEmpty();
    }

    @Test
    void 权威回合列表_多段回答合并摘要并截断120字_已退出回合不占序号() {
        String longAnswer = "字".repeat(130);
        List<AssistantMessage> messages = List.of(
            msg(1, "user", "q1-retired", null, T),
            msg(2, "assistant", "a1-retired", "normal", T),
            msg(3, "user", "q2", null, null),
            msg(4, "assistant", "第一段", "normal", null),
            msg(5, "assistant", "第二段", "stop", null),
            msg(6, "user", "q3", null, null),
            msg(7, "assistant", longAnswer, "normal", null));

        List<ShareTurns.TurnOption> options = ShareTurns.summarize(messages);

        assertThat(options).extracting(ShareTurns.TurnOption::index).containsExactly(0, 1);
        assertThat(options).extracting(ShareTurns.TurnOption::messageId).containsExactly(3L, 6L);
        assertThat(options.get(0).summary()).isEqualTo("第一段 第二段");
        assertThat(options.get(1).summary()).hasSize(121).endsWith("…");
        assertThat(ShareTurns.select(messages, List.of(0))).extracting(ShareTurns.TurnMessage::content)
            .containsExactly("q2", "第一段", "第二段");
    }

    @Test
    void 回合时间与空正文归一化() {
        List<AssistantMessage> messages = List.of(
            msg(1, "user", "q1", null, null),
            msg(2, "assistant", null, "normal", null));
        List<ShareTurns.TurnMessage> turns = ShareTurns.select(messages, null);
        assertThat(turns).hasSize(2);
        assertThat(turns.get(1).content()).isEqualTo("");
        assertThat(turns.get(0).createTime()).isEqualTo(T);
    }
}
