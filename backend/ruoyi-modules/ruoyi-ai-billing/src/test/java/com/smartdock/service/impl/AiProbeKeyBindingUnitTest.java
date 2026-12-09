package com.smartdock.service.impl;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-12-09 数据面审查 P1：探测补钥只能补到「与已保存接入行同一个地址」。
 *
 * <p>背景：probeModels 在 apiKey 留空时会从接入行取租户主钥；如果临时 baseUrl
 * 指向任意主机，就变成「拿库里的钥以 Bearer 发给攻击者地址」。补钥前必须
 * 比对本次探测地址与接入行地址，不一致就不补（调用方需自带明文钥）。</p>
 */
class AiProbeKeyBindingUnitTest {

    @Test
    @Tag("dev")
    void sameGatewayWithTrailingSlashAndCaseIsReusable() {
        assertThat(AiConfigServiceImpl.probeKeyReusable(
            "http://GW.local:8080/v1/", "http://gw.local:8080/v1")).isTrue();
    }

    @Test
    @Tag("dev")
    void differentHostIsNotReusable() {
        assertThat(AiConfigServiceImpl.probeKeyReusable(
            "http://attacker.example.com/v1", "http://gw.local:8080/v1")).isFalse();
    }

    @Test
    @Tag("dev")
    void differentPathOrPortIsNotReusable() {
        assertThat(AiConfigServiceImpl.probeKeyReusable(
            "http://gw.local:9090/v1", "http://gw.local:8080/v1")).isFalse();
        assertThat(AiConfigServiceImpl.probeKeyReusable(
            "http://gw.local:8080/v2", "http://gw.local:8080/v1")).isFalse();
    }

    @Test
    @Tag("dev")
    void blankUrlIsNotReusable() {
        assertThat(AiConfigServiceImpl.probeKeyReusable(null, "http://gw.local/v1")).isFalse();
        assertThat(AiConfigServiceImpl.probeKeyReusable("http://gw.local/v1", "")).isFalse();
    }
}
