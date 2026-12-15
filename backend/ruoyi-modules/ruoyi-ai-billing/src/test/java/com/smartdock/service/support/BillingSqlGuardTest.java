package com.smartdock.service.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计费运营闭环 Q2/Q4 的 SQL 口径守卫（2026-12-13 二轮终审 P1 回修）。
 *
 * <p>这些口径都在 Mapper 的 SQL 字符串里，单测的 mapper 是 mock，真库 A/B 脚本又不进常规门禁——
 * 谁把条件删掉，构建和单测都不会红（终审席实测：撤回修法 local 组全绿）。这里用源码文本断言
 * 把「不能少的条件」钉住：删除/改写即红，并在断言消息里写清删了会错成什么。</p>
 *
 * <p>它只保证「条件还在」，不证明 SQL 在真库上的结果——后者由
 * <code>.workshop/tmp/20261213-sql-ab.cjs</code>（可重放 A/B）与本批活体验证覆盖。</p>
 */
class BillingSqlGuardTest {

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/ruoyi-modules/ruoyi-ai-billing/src/main"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 ruoyi-ai-billing/src/main）");
    }

    private static String read(String relative) {
        try {
            return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读不到 " + relative, e);
        }
    }

    private static final String WALLET_MAPPER =
        "backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/mapper/TenantWalletLedgerMapper.java";
    private static final String RECONCILE_XML =
        "backend/ruoyi-modules/ruoyi-ai-billing/src/main/resources/mapper/smartdock/WalletReconcileMapper.xml";

    @Test
    @Tag("local")
    void 兜底卡_必须挂在AI调用单据上且只认walletFallback快照() {
        String src = read(WALLET_MAPPER);
        // 删掉 JOIN：纯钱包主扣费（没有 usage 关联）会被算成「兜底」
        assertThat(src)
            .as("兜底卡 SQL 必须 JOIN ai_usage（u.wallet_ledger_id = l.ledger_id），否则纯钱包主扣费会被误算成兜底")
            .contains("JOIN ai_usage u ON u.wallet_ledger_id = l.ledger_id");
        // 删掉快照条件：套餐购买（AI_CREDIT_*）和主扣费都会被算成「兜底」
        assertThat(src)
            .as("兜底卡 SQL 必须只认 pricing_snapshot 里 walletFallback:true 的扣费，否则套餐购买/主扣费会被误算")
            .contains("LIKE '%\\\"walletFallback\\\":true%'");
    }

    @Test
    @Tag("local")
    void 充值卡_必须排除系统赠送体验金() {
        String src = read(WALLET_MAPPER);
        // 删掉排除：ADMIN_GIFT 体验金会被写成「充值」，运营看到假充值额
        assertThat(src)
            .as("充值卡 SQL 必须排除 service_code='ADMIN_GIFT'（系统赠送体验金不是充值）")
            .contains("COALESCE(service_code, '') <> 'ADMIN_GIFT'");
    }

    @Test
    @Tag("local")
    void 检查六_钱包缺号必须豁免套餐购买类流水() {
        String src = read(RECONCILE_XML);
        // 删掉豁免：套餐购买/升配/加油包本来没有请求号，会每晚误报「缺号」
        assertThat(src)
            .as("request_id 巡检的钱包 NULL_ID 分支必须豁免 AI_CREDIT_ 前缀（套餐购买/升配/加油包本来无请求号）")
            .contains("LEFT(COALESCE(service_code, ''), 10) &lt;&gt; 'AI_CREDIT_'");
    }

    @Test
    @Tag("local")
    void 检查五_不得把credits整类豁免() {
        String src = read(RECONCILE_XML);
        // 旧写法整类豁免 credits 渠道，预付扣款没落积分流水也查不出来（覆盖检查失明）
        assertThat(src)
            .as("覆盖检查不得按 credits 渠道整类豁免：预付层扣款必须去积分账本核对 request_id")
            .doesNotContain("\"channel\":\"credits\"");
        assertThat(src)
            .as("覆盖检查的免扣豁免只允许 insufficient / fallback_off 两类")
            .contains("\"reason\":\"insufficient\"")
            .contains("\"reason\":\"fallback_off\"");
    }

    @Test
    @Tag("local")
    void 检查六_跨租户必须同时覆盖钱包账本() {
        String src = read(RECONCILE_XML);
        // 旧写法只查积分侧，钱包-钱包跨租户完全不报
        assertThat(src)
            .as("跨租户巡检必须包含「钱包账本」分支，否则钱包-钱包同号跨租户不会告警")
            .contains("跨租户（钱包账本）");
    }

    @Test
    @Tag("local")
    void 检查四_流水合计不得用JOIN过滤掉无单据孤儿() {
        String src = read(RECONCILE_XML);
        // JOIN 版本：有流水、无成功单据的孤儿行从 ledger_sum 消失，对账反而说「平」
        assertThat(src)
            .as("检查④的 ledger_sum 不能用 JOIN ai_usage 过滤：会把「有流水无单据」的孤儿行漏掉，"
                + "应改用 NOT EXISTS 只剔除挂了 walletFallback 单据的流水")
            .contains("NOT EXISTS (SELECT 1 FROM ai_usage u2");
    }
}
