package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunUsageVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家团成员 usage_json 解析（计划 §9.1-5）：只认真实回传的四个字段；
 * 缺失/空/非法一律保留 null，不编造 0（界面显示「—」）。
 */
@Tag("local")
class ExpertTeamUsageTest {

    @Test
    void 正常用量_四字段全部解析() {
        AssistantExpertTeamRunUsageVo usage = ExpertTeamRunPolicy.parseUsage(
            "{\"inputTokens\":120,\"outputTokens\":30,\"totalTokens\":150,\"modelCalls\":3}");
        assertThat(usage).isNotNull();
        assertThat(usage.inputTokens()).isEqualTo(120L);
        assertThat(usage.outputTokens()).isEqualTo(30L);
        assertThat(usage.totalTokens()).isEqualTo(150L);
        assertThat(usage.modelCalls()).isEqualTo(3L);
    }

    @Test
    void 没有真实用量_字段保留null不编造0() {
        AssistantExpertTeamRunUsageVo usage = ExpertTeamRunPolicy.parseUsage(
            "{\"inputTokens\":null,\"outputTokens\":null,\"totalTokens\":null,\"modelCalls\":0}");
        assertThat(usage).isNotNull();
        assertThat(usage.inputTokens()).isNull();
        assertThat(usage.outputTokens()).isNull();
        assertThat(usage.totalTokens()).isNull();
        assertThat(usage.modelCalls()).isEqualTo(0L);
    }

    @Test
    void 空串或非法JSON或缺失字段_返回null或字段null() {
        assertThat(ExpertTeamRunPolicy.parseUsage(null)).isNull();
        assertThat(ExpertTeamRunPolicy.parseUsage("")).isNull();
        assertThat(ExpertTeamRunPolicy.parseUsage("not-json")).isNull();
        AssistantExpertTeamRunUsageVo partial = ExpertTeamRunPolicy.parseUsage("{\"totalTokens\":9}");
        assertThat(partial).isNotNull();
        assertThat(partial.totalTokens()).isEqualTo(9L);
        assertThat(partial.inputTokens()).isNull();
        assertThat(partial.outputTokens()).isNull();
        assertThat(partial.modelCalls()).isNull();
    }
}
