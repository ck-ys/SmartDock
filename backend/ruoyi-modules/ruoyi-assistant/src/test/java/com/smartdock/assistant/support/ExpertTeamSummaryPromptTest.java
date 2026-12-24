package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 汇总 prompt 拼装（计划 §7.8 / §9.1-10）：硬规矩必须写进 prompt——
 * 只基于已给结果汇总；未完成成员写明「未完成 + 原因 + 不包含哪项」；不编造、不重试、不加成员；
 * 全部失败只说明失败原因与可重试提示，不给结论。
 */
@Tag("local")
class ExpertTeamSummaryPromptTest {

    private static List<ExpertTeamRunPolicy.SummaryMember> members() {
        return List.of(
            new ExpertTeamRunPolicy.SummaryMember("合同审阅专家", "completed", "审合同", "发现 2 条风险", null),
            new ExpertTeamRunPolicy.SummaryMember("制度问答专家", "failed", "查制度", null, "模型超时"));
    }

    @Test
    void 汇总prompt包含团名主理人成员结果与缺口硬规矩() {
        String prompt = ExpertTeamRunPolicy.summaryPrompt("合同评审团", "主理人小王", "这份合同能签吗", members());
        assertThat(prompt).contains("合同评审团");
        assertThat(prompt).contains("主理人小王");
        assertThat(prompt).contains("这份合同能签吗");
        assertThat(prompt).contains("合同审阅专家");
        assertThat(prompt).contains("发现 2 条风险");
        assertThat(prompt).contains("制度问答专家");
        assertThat(prompt).contains("模型超时");
        assertThat(prompt).contains("未完成");
        assertThat(prompt).contains("不包含");
        assertThat(prompt).contains("不编造");
        assertThat(prompt).contains("800");
    }

    @Test
    void 全部失败时只说明失败原因与可重试提示_不给结论() {
        List<ExpertTeamRunPolicy.SummaryMember> failed = List.of(
            new ExpertTeamRunPolicy.SummaryMember("甲", "failed", "任务一", null, "超时"),
            new ExpertTeamRunPolicy.SummaryMember("乙", "cancelled", "任务二", null, "已停止"));
        String prompt = ExpertTeamRunPolicy.summaryPrompt("团", "主理人", null, failed);
        assertThat(prompt).contains("全部成员均未完成");
        assertThat(prompt).contains("重试");
        assertThat(prompt).contains("不要给出结论");
    }

    @Test
    void 兜底消息不等模型_逐成员列状态摘要与原因() {
        String text = ExpertTeamRunPolicy.fallbackSummary("模型超时", members());
        assertThat(text).contains("汇总生成失败（模型超时）");
        assertThat(text).contains("合同审阅专家：completed");
        assertThat(text).contains("制度问答专家：failed（模型超时）");
        assertThat(text).contains("查制度");
    }
}
