package org.dromara.test.billing;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 平台转向 §5 / 工单 B3 §7-7：对账检查④的 SQL 只统计 BILLED、且用量与流水共用日期窗口。
 *
 * <p>读 MyBatis XML 原文断言（不连库）：PAUSED 用量永远不进「漏扣」口径；
 * {@code #{beginTime}} 必须同时出现在用量 WHERE 与流水子查询里，缺一就是两边窗口不一致。</p>
 *
 * @author smartdock
 */
@Tag("local")
class WalletReconcileBillingStateTest {

    private static String mapperXml() throws Exception {
        try (InputStream in = WalletReconcileBillingStateTest.class.getClassLoader()
            .getResourceAsStream("mapper/smartdock/WalletReconcileMapper.xml")) {
            assertThat(in).as("WalletReconcileMapper.xml 必须在测试 classpath 上").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void 助手对账只统计BILLED用量() throws Exception {
        assertThat(mapperXml()).contains("u.billing_state = &apos;BILLED&apos;");
    }

    @Test
    void 用量与流水子查询共用同一个日期窗口() throws Exception {
        String xml = mapperXml();
        // 用量主查询的窗口
        assertThat(xml).contains("u.create_time &gt;= #{beginTime}");
        // 流水子查询的窗口（同一占位符，不允许各写各的）
        assertThat(xml).contains("l.create_time &gt;= #{beginTime}");
        // 恰好两处 SQL 条件引用：多一处/少一处都说明窗口口径被改坏（注释里的占位符不算）
        assertThat(countOf(xml, "&gt;= #{beginTime}")).isEqualTo(2);
    }

    private static int countOf(String text, String token) {
        int count = 0;
        int index = text.indexOf(token);
        while (index >= 0) {
            count++;
            index = text.indexOf(token, index + token.length());
        }
        return count;
    }
}
