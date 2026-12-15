package com.smartdock.assistant.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计费批 Q8/Q9 纯函数单测（2026-12-11 板，★全按推荐）：
 * ① 预算估算把钱包金额按 1 元 = 100 积分折算（只做预算控制，不动余额）；
 * ② 预算状态判定：单次 / 本周 / 双档都超的归并，0 = 不限；
 * ③ 周窗口锚定周一 00:00（GMT+8），不是自然日/滚动 7 天；
 * ④ CSV 转义 + 公式注入防护（=+-@ 开头前缀单引号）。
 */
class AutomationBillingUnitTest {

    @Test
    @Tag("local")
    void 钱包金额折算积分_一元等于一百分_非正数归零() {
        assertThat(AutomationBudgetGuard.toCredits(new BigDecimal("1.00"))).isEqualTo(100L);
        assertThat(AutomationBudgetGuard.toCredits(new BigDecimal("0.015"))).isEqualTo(2L); // 1.5 → 四舍五入 2
        assertThat(AutomationBudgetGuard.toCredits(null)).isZero();
        assertThat(AutomationBudgetGuard.toCredits(BigDecimal.ZERO)).isZero();
        assertThat(AutomationBudgetGuard.toCredits(new BigDecimal("-3"))).isZero();
    }

    @Test
    @Tag("local")
    void 预算状态_单次超_本周超_双档归并_零档不限() {
        // 单次超：单次预算 100，按上次估 120
        AutomationBudgetGuard.State perRun = new AutomationBudgetGuard.State(0, 100, 0, 120);
        assertThat(perRun.overPerRun()).isTrue();
        assertThat(perRun.overWeekly()).isFalse();
        assertThat(perRun.overBudget()).isTrue();
        assertThat(perRun.reasonText()).contains("单次预算 100").contains("1 元 = 100 积分");

        // 本周超：本周预算 1,000，已用 900 + 本次估 200 > 1,000
        AutomationBudgetGuard.State weekly = new AutomationBudgetGuard.State(1000, 0, 900, 200);
        assertThat(weekly.overWeekly()).isTrue();
        assertThat(weekly.overPerRun()).isFalse();
        assertThat(weekly.reasonText()).contains("本周预算 1000").contains("已用 900");

        // 双档都超：两段原因都写
        AutomationBudgetGuard.State both = new AutomationBudgetGuard.State(1000, 100, 900, 200);
        assertThat(both.overBudget()).isTrue();
        assertThat(both.reasonText()).contains("单次预算").contains("本周预算");

        // 0 = 该档不限；恰好等于预算不拦（严格大于才超）
        AutomationBudgetGuard.State zero = new AutomationBudgetGuard.State(0, 0, 99999, 99999);
        assertThat(zero.overBudget()).isFalse();
        AutomationBudgetGuard.State edge = new AutomationBudgetGuard.State(100, 100, 0, 100);
        assertThat(edge.overBudget()).isFalse();
    }

    @Test
    @Tag("local")
    void 周窗口_锚定周一零点_时区北京() {
        Instant from = AutomationBudgetGuard.weekStartDate().toInstant();
        LocalDateTime monday = LocalDateTime.ofInstant(from, AutomationBudgetGuard.ZONE);
        assertThat(monday.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(monday.toLocalTime()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(monday.toLocalDate()).isBeforeOrEqualTo(LocalDateTime.now(AutomationBudgetGuard.ZONE).toLocalDate());
    }

    @Test
    @Tag("local")
    void CSV转义_逗号引号换行加引号_公式注入加单引号() {
        assertThat(AssistantAutomationService.csv(null)).isEmpty();
        assertThat(AssistantAutomationService.csv("普通文本")).isEqualTo("普通文本");
        assertThat(AssistantAutomationService.csv("a,b")).isEqualTo("\"a,b\"");
        assertThat(AssistantAutomationService.csv("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(AssistantAutomationService.csv("第一行\n第二行")).isEqualTo("\"第一行\n第二行\"");
        assertThat(AssistantAutomationService.csv("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(AssistantAutomationService.csv("-1+2")).isEqualTo("'-1+2");
        assertThat(AssistantAutomationService.csv("@cmd")).isEqualTo("'@cmd");
        assertThat(AssistantAutomationService.csv("+86")).isEqualTo("'+86");
        // OWASP CSV Injection：Tab / CR 也是危险首字符（只加引号挡不住公式求值）
        assertThat(AssistantAutomationService.csv("\t=SUM(A1)")).isEqualTo("'\t=SUM(A1)");
        assertThat(AssistantAutomationService.csv("\r=SUM(A1)")).isEqualTo("\"'\r=SUM(A1)\"");
        // 公式前缀 + 含逗号：先加单引号再整体引用
        assertThat(AssistantAutomationService.csv("=A1,B1")).isEqualTo("\"'=A1,B1\"");
    }
}
