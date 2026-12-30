package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家团终态判定（计划 §7.3 / §9.1-2）：全部完成→completed；有完成也有失败/超时/取消→partial；
 * 一个都没完成→failed；空成员表→failed。成员终态以运行器落库状态为准，不重试、不补成员。
 */
@Tag("local")
class ExpertTeamRunStatusTest {

    @Test
    void 全部完成_团队完成() {
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("completed", "completed"))).isEqualTo("completed");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("completed"))).isEqualTo("completed");
    }

    @Test
    void 有完成也有失败或超时或取消_团队部分完成() {
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("completed", "failed"))).isEqualTo("partial");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("completed", "lost"))).isEqualTo("partial");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("completed", "cancelled"))).isEqualTo("partial");
        assertThat(ExpertTeamRunPolicy.terminalStatus(
            List.of("completed", "failed", "completed", "lost"))).isEqualTo("partial");
    }

    @Test
    void 一个都没完成_团队失败() {
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("failed", "failed"))).isEqualTo("failed");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("failed", "lost"))).isEqualTo("failed");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of("cancelled"))).isEqualTo("failed");
        assertThat(ExpertTeamRunPolicy.terminalStatus(List.of())).isEqualTo("failed");
        assertThat(ExpertTeamRunPolicy.terminalStatus(null)).isEqualTo("failed");
    }

    @Test
    void 全员终态判定_空表与非终态都不算完成() {
        assertThat(ExpertTeamRunPolicy.allTerminal(List.of("completed", "failed"))).isTrue();
        assertThat(ExpertTeamRunPolicy.allTerminal(List.of("completed", "running"))).isFalse();
        assertThat(ExpertTeamRunPolicy.allTerminal(List.of("waiting", "blocked"))).isFalse();
        assertThat(ExpertTeamRunPolicy.allTerminal(List.of())).isFalse();
        assertThat(ExpertTeamRunPolicy.allTerminal(null)).isFalse();
    }

    @Test
    void 计划成员解析_字符串与数字都认_去重_缺字段忽略() {
        assertThat(ExpertTeamRunPolicy.plannedExpertIds(
            "{\"members\":[{\"expertId\":\"1\"},{\"expertId\":2},{\"expertId\":\"1\"},{\"name\":\"无id\"},{\"expertId\":\" \"}]}"))
            .containsExactly(1L, 2L);
    }

    @Test
    void 计划成员解析_空串null坏JSON或结构不对_一律返回空表() {
        assertThat(ExpertTeamRunPolicy.plannedExpertIds(null)).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("")).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("   ")).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("{bad")).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("{\"members\":{}}")).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("{\"members\":[{\"expertId\":\"abc\"}]}")).isEmpty();
        assertThat(ExpertTeamRunPolicy.plannedExpertIds("[]")).isEmpty();
    }
}
