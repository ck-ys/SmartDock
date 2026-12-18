package com.smartdock.assistant.engine.runtime;

import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.NetworkPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q4-4 断网墙实测 FAIL 后的安全 plumbing：只允许配置驱动、默认关闭，不宣称补上墙。
 */
@Tag("local")
class SandboxEgressPlumbingTest {

    private static final String IMAGE = "sha256:"
        + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @AfterEach
    void restoreDefaults() {
        RuntimeConfig.publishSandboxNetworkPolicyForTest(false);
        RuntimeConfig.publishSandboxForTest("", "", "", "");
    }

    @Test
    void networkPolicyIsOffByDefaultAndProducesNoPolicy() {
        RuntimeConfig.publishSandboxNetworkPolicyForTest(false);
        assertThat(RuntimeConfig.sandboxNetworkPolicy()).isFalse();
        assertThat(OpenSandboxClient.networkPolicy(false)).isNull();
    }

    @Test
    void enabledFlagBuildsDefaultDenyPolicyWithEmptyEgress() {
        NetworkPolicy policy = OpenSandboxClient.networkPolicy(true);
        assertThat(policy).isNotNull();
        assertThat(policy.getDefaultAction()).isEqualTo(NetworkPolicy.DefaultAction.DENY);
        assertThat(policy.getEgress()).isEmpty();
    }

    @Test
    void propertyParsesOnlyExplicitTrueValues() {
        assertThat(RuntimeConfig.parseBoolean("true")).isTrue();
        assertThat(RuntimeConfig.parseBoolean(" TRUE ")).isTrue();
        assertThat(RuntimeConfig.parseBoolean("1")).isTrue();
        assertThat(RuntimeConfig.parseBoolean("on")).isTrue();
        assertThat(RuntimeConfig.parseBoolean("yes")).isTrue();
        assertThat(RuntimeConfig.parseBoolean("false")).isFalse();
        assertThat(RuntimeConfig.parseBoolean("")).isFalse();
        assertThat(RuntimeConfig.parseBoolean(null)).isFalse();
        assertThat(RuntimeConfig.parseBoolean("enabled")).isFalse();
    }

    @Test
    void runtimeFactoryPassesConfiguredFlagToSandboxClient() {
        RuntimeConfig.publishSandboxForTest("http://127.0.0.1:8080", "k", IMAGE, "/srv/workspace");
        RuntimeConfig.publishSandboxNetworkPolicyForTest(true);
        RuntimeProbeFactory factory = new RuntimeProbeFactory();
        SandboxRunner runner = factory.sandboxClient();
        assertThat(runner).isInstanceOf(OpenSandboxClient.class);
        assertThat(((OpenSandboxClient) runner).networkPolicyEnabled()).isTrue();

        RuntimeConfig.publishSandboxNetworkPolicyForTest(false);
        SandboxRunner disabledFactoryRunner = new RuntimeProbeFactory().sandboxClient();
        assertThat(disabledFactoryRunner).isInstanceOf(OpenSandboxClient.class);
        assertThat(((OpenSandboxClient) disabledFactoryRunner).networkPolicyEnabled()).isFalse();
    }

    @Test
    void legacyFiveArgClientRemainsOffRegardlessOfGlobalFlag() {
        RuntimeConfig.publishSandboxNetworkPolicyForTest(true);
        OpenSandboxClient legacy = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            Path.of("/srv/workspace"), "/srv/workspace");
        assertThat(legacy.networkPolicyEnabled()).isFalse();
        assertThat((Object) legacy).isNotNull();
        assertThat(Duration.ofSeconds(1).toMillis()).isPositive();
    }
}
