package com.smartdock.shared.tenant.support;

import org.dromara.common.log.aspect.OperLogTraceSupport;
import org.dromara.common.log.event.OperLogEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("local")
class OperLogTraceSupportTest {

    private static void apply(OperLogEvent e, String login, String target, String name) {
        OperLogTraceSupport.applyCrossTenantTrace(e, login, target, name);
    }

    @Test
    void crossTenantWriteStoresTargetTenantAndHidesRealNameInDisplay() {
        OperLogEvent e = new OperLogEvent();
        apply(e, "000000", "t-b", "platform_user");
        assertThat(e.getTenantId()).isEqualTo("t-b");
        assertThat(e.getOperName()).isEqualTo("平台管理员");
        assertThat(e.getRealOperName()).isEqualTo("platform_user");
        assertThat(e.getLoginTenantId()).isEqualTo("000000");
        assertThat(e.getTargetTenantId()).isEqualTo("t-b");
    }

    @Test
    void sameTenantWriteKeepsOriginalOperator() {
        OperLogEvent e = new OperLogEvent();
        apply(e, "t-a", "t-a", "member_user");
        assertThat(e.getTenantId()).isEqualTo("t-a");
        assertThat(e.getOperName()).isEqualTo("member_user");
        assertThat(e.getRealOperName()).isEqualTo("member_user");
        assertThat(e.getLoginTenantId()).isEqualTo("t-a");
        assertThat(e.getTargetTenantId()).isEqualTo("t-a");
    }

    @Test
    void blankTargetFallsBackToLoginTenant() {
        OperLogEvent e = new OperLogEvent();
        apply(e, "t-a", "  ", "member_user");
        assertThat(e.getTargetTenantId()).isEqualTo("t-a");
        assertThat(e.getOperName()).isEqualTo("member_user");
        assertThat(e.getTenantId()).isEqualTo("t-a");
    }

    @Test
    void logAspectWiresCrossTenantTraceBeforePublishingEvent() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve("ruoyi-common/ruoyi-common-log/src/main/java/org/dromara/common/log/aspect/LogAspect.java");
            if (Files.isRegularFile(candidate)) {
                String src = Files.readString(candidate, StandardCharsets.UTF_8);
                assertThat(src).contains("resolveTargetTenantId(loginTenantId)");
                assertThat(src).contains("TenantHelper.getTenantId()");
                assertThat(src).contains(
                    "OperLogTraceSupport.applyCrossTenantTrace(operLog, loginTenantId, targetTenantId, loginUser.getUsername())");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("LogAspect source not found");
    }
}
