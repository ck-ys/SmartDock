package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.vo.AutomationBudgetPreviewVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计费运营闭环 Q1（2026-12-13）：试运行只读预估的纯函数口径。
 *
 * <p>预估只决定「告诉用户什么」，不参与扣费；真正执行仍走
 * {@code AssistantAutomationService#runNow} 的预算闸。这里钉三件事：
 * 没历史只估 0、超预算必须标记、未设预算不能假报「会拦」。</p>
 */
class AutomationBudgetPreviewUnitTest {

    @Test
    @Tag("local")
    void 无历史_预算内_只估0并提示跑完第一次更准() {
        Automation a = automation(7L, "每日未交摘要");
        AutomationBudgetGuard.State s = new AutomationBudgetGuard.State(2000, 200, 412, 0);

        AutomationBudgetPreviewVo vo = AssistantAutomationService.previewOf(a, s, null);

        assertThat(vo.getAutomationId()).isEqualTo(7L);
        assertThat(vo.getTitle()).isEqualTo("每日未交摘要");
        assertThat(vo.isHasHistory()).isFalse();
        assertThat(vo.getBasedOnRunId()).isNull();
        assertThat(vo.getEstimatedCredits()).isZero();
        assertThat(vo.isWouldBlock()).isFalse();
        assertThat(vo.getReasonText()).contains("没有历史运行");
    }

    @Test
    @Tag("local")
    void 超单次预算_没审批人_结论是直接拦截() {
        Automation a = automation(8L, "周报汇总");
        AutomationBudgetGuard.State s = new AutomationBudgetGuard.State(2000, 200, 412, 350);

        AutomationBudgetPreviewVo vo = AssistantAutomationService.previewOf(a, s, 99L);

        assertThat(vo.isOverPerRun()).isTrue();
        assertThat(vo.isOverWeekly()).isFalse();
        assertThat(vo.isWouldBlock()).isTrue();
        assertThat(vo.isApprovalRequired()).isFalse();
        assertThat(vo.getBasedOnRunId()).isEqualTo(99L);
        assertThat(vo.getReasonText()).contains("单次预算 200").contains("350")
            .contains("会被直接拦截").contains("请先指定审批人");
    }

    @Test
    @Tag("local")
    void 超周预算_标记会转审批并写清本周数字() {
        Automation a = automation(9L, "每日巡检");
        a.setApproverUserId(9L);
        AutomationBudgetGuard.State s = new AutomationBudgetGuard.State(500, 0, 480, 37);

        AutomationBudgetPreviewVo vo = AssistantAutomationService.previewOf(a, s, 100L);

        assertThat(vo.isOverWeekly()).isTrue();
        assertThat(vo.isWouldBlock()).isTrue();
        assertThat(vo.isApprovalRequired()).isTrue();
        assertThat(vo.getReasonText()).contains("会转审批").contains("本周预算 500").contains("480").contains("37");
    }

    @Test
    @Tag("local")
    void 未设预算_不假报会拦() {
        Automation a = automation(10L, "无预算自动化");
        AutomationBudgetGuard.State s = new AutomationBudgetGuard.State(0, 0, 0, 0);

        AutomationBudgetPreviewVo vo = AssistantAutomationService.previewOf(a, s, null);

        assertThat(vo.isWouldBlock()).isFalse();
        assertThat(vo.getReasonText()).contains("没有设置预算");
    }

    @Test
    @Tag("local")
    void 计费开关真实布尔透传到预览VO_缺省重载按开启兼容() {
        Automation a = automation(11L, "计费开关");
        AutomationBudgetGuard.State s = new AutomationBudgetGuard.State(0, 0, 0, 0);

        AutomationBudgetPreviewVo off = AssistantAutomationService.previewOf(a, s, null, false);
        assertThat(off.getBillingEnabled()).isFalse();

        AutomationBudgetPreviewVo on = AssistantAutomationService.previewOf(a, s, null, true);
        assertThat(on.getBillingEnabled()).isTrue();

        AutomationBudgetPreviewVo legacy = AssistantAutomationService.previewOf(a, s, null);
        assertThat(legacy.getBillingEnabled()).isTrue();
    }

    private static Automation automation(Long id, String title) {
        Automation a = new Automation();
        a.setId(id);
        a.setTitle(title);
        return a;
    }
}
