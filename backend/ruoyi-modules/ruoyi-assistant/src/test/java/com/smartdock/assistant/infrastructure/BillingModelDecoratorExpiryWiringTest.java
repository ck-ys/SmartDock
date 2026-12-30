package com.smartdock.assistant.infrastructure;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-12-30 深审 P0-1 接线守卫：套餐到期且余额兜底关时，助手主链必须真的调到期判定。
 *
 * <p>到期后 hasPrepaidLayer=false，主链不会进 prepaidMode 分支；若只在 AiBillingResolver.gate 里判，
 * 到期阻断是死代码，过期租户会继续走纯钱包扣费。这里钉住 BillingModelDecorator 在纯钱包分支前
 * 显式调用 subscriptionExpiredBlocked 并返回统一话术。</p>
 */
@Tag("local")
class BillingModelDecoratorExpiryWiringTest {

    private static String decoratorSource() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/infrastructure/BillingModelDecorator.java");
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 BillingModelDecorator.java");
    }

    @Test
    void 主链在纯钱包分支前调用到期判定并返回统一续费话术() throws IOException {
        String src = decoratorSource();
        int expiryAt = src.indexOf("subscriptionExpiredBlocked(");
        int walletElseAt = src.indexOf("} else if (!zeroCostTier) {");
        assertThat(expiryAt).as("BillingModelDecorator 必须调用 subscriptionExpiredBlocked").isGreaterThan(0);
        assertThat(walletElseAt).as("找不到纯钱包分支标记").isGreaterThan(0);
        assertThat(expiryAt).as("到期判定必须在纯钱包分支之前（避免前置拦截来不及）").isLessThan(walletElseAt);
        assertThat(src).contains("AiBillingResolver.SUBSCRIPTION_EXPIRED_MESSAGE");
    }
}
