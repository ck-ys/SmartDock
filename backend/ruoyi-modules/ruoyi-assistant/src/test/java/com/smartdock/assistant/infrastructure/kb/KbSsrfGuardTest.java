package com.smartdock.assistant.infrastructure.kb;

import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SSRF 出站校验纯单测（WP2）：只接受 http/https；云元数据 / link-local 一律拒绝；
 * loopback / 私网必须显式确认；DNS 解析出的每个地址都校验（防 rebinding）；重定向复核同规则。
 */
@Tag("local")
class KbSsrfGuardTest {

    private static InetAddress addr(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KbSsrfGuard guardWith(Map<String, InetAddress[]> dns) {
        return new KbSsrfGuard(host -> {
            InetAddress[] found = dns.get(host);
            if (found == null) {
                return new InetAddress[0];
            }
            return found;
        });
    }

    @Test
    void publicIpAndHostPass() {
        KbSsrfGuard guard = new KbSsrfGuard();
        assertThat(guard.validate("https://8.8.8.8/api/v1", false).getScheme()).isEqualTo("https");
        KbSsrfGuard dnsGuard = guardWith(Map.of("kb.example.com", new InetAddress[] {addr("93.184.216.34")}));
        URI uri = dnsGuard.validate("https://kb.example.com:8443/prefix", false);
        assertThat(uri.getHost()).isEqualTo("kb.example.com");
    }

    @Test
    void onlyHttpAndHttpsAllowed() {
        KbSsrfGuard guard = new KbSsrfGuard();
        for (String bad : new String[] {"file:///etc/passwd", "ftp://8.8.8.8/x", "gopher://8.8.8.8/",
            "javascript:alert(1)", "not a url", "", "http://user:pass@8.8.8.8/"}) {
            assertThatThrownBy(() -> guard.validate(bad, true))
                .as("非法地址必须拒绝: %s", bad)
                .isInstanceOf(KbSsrfException.class)
                .satisfies(e -> assertThat(((KbSsrfException) e).code())
                    .isEqualTo(KbSsrfException.Code.INVALID_URL));
        }
    }

    @Test
    void cloudMetadataAndLinkLocalAlwaysBlockedEvenWhenPrivateAllowed() {
        KbSsrfGuard guard = new KbSsrfGuard();
        for (String bad : new String[] {"http://169.254.169.254/latest/meta-data/", "http://169.254.0.1/",
            "http://[fe80::1]/", "http://100.100.100.200/latest/meta-data/", "http://[fd00:ec2::254]/",
            "http://192.0.0.192/"}) {
            assertThatThrownBy(() -> guard.validate(bad, true))
                .as("元数据 / link-local 即使确认内网也必须拒绝: %s", bad)
                .isInstanceOf(KbSsrfException.class)
                .satisfies(e -> assertThat(((KbSsrfException) e).code())
                    .isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
        }
    }

    @Test
    void loopbackAndPrivateRequireExplicitConfirmation() {
        KbSsrfGuard guard = new KbSsrfGuard();
        for (String priv : new String[] {"http://127.0.0.1:18080", "http://localhost:18080",
            "http://192.168.3.12:18080", "http://10.0.0.5/", "http://172.16.1.1/", "http://[::1]:18080/",
            "http://0.0.0.0/"}) {
            assertThatThrownBy(() -> guard.validate(priv, false))
                .as("私网/回环未确认必须要求确认: %s", priv)
                .isInstanceOf(KbSsrfException.class)
                .satisfies(e -> assertThat(((KbSsrfException) e).code())
                    .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
        }
        assertThat(guard.validate("http://127.0.0.1:18080", true).getHost()).isEqualTo("127.0.0.1");
        assertThat(guard.validate("http://192.168.3.12:18080", true).getHost()).isEqualTo("192.168.3.12");
    }

    @Test
    void dnsRebindingAnyPrivateAddressInResolutionRejected() {
        KbSsrfGuard guard = guardWith(Map.of("rebind.example.com",
            new InetAddress[] {addr("93.184.216.34"), addr("127.0.0.1")}));
        assertThatThrownBy(() -> guard.validate("http://rebind.example.com/", false))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
        assertThat(guard.validate("http://rebind.example.com/", true)).isNotNull();
    }

    @Test
    void dnsResolvingToMetadataBlocked() {
        KbSsrfGuard guard = guardWith(Map.of("metadata.example.com",
            new InetAddress[] {addr("169.254.169.254")}));
        assertThatThrownBy(() -> guard.validate("http://metadata.example.com/", true))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
    }

    @Test
    void unresolvableHostRejected() {
        KbSsrfGuard guard = guardWith(Map.of());
        assertThatThrownBy(() -> guard.validate("http://nope.invalid/", true))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.INVALID_URL));
    }

    @Test
    void redirectTargetIsRevalidatedWithSameRules() {
        KbSsrfGuard guard = new KbSsrfGuard();
        assertThatThrownBy(() -> guard.validate("http://169.254.169.254/latest", true))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
        assertThatThrownBy(() -> guard.validate("http://10.0.0.1/", false))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
    }

    @Test
    void transitionPrefixesWithEmbeddedIpv4ReuseSameRules() {
        KbSsrfGuard guard = new KbSsrfGuard();
        // NAT64 64:ff9b::/96 内嵌 127.0.0.1 / 169.254.169.254
        assertThatThrownBy(() -> guard.validate("http://[64:ff9b::7f00:1]/", false))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
        assertThatThrownBy(() -> guard.validate("http://[64:ff9b::a9fe:a9fe]/", true))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
        // 6to4 2002::/16 内嵌 127.0.0.1 / 169.254.169.254
        assertThatThrownBy(() -> guard.validate("http://[2002:7f00:1::]/", false))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
        assertThatThrownBy(() -> guard.validate("http://[2002:a9fe:a9fe::]/", true))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
        // Teredo 2001::/32 客户端地址 XOR 混淆后是 127.0.0.1
        assertThatThrownBy(() -> guard.validate("http://[2001:0000:4136:e378:8000:63bf:80ff:fffe]/", false))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
        // 内嵌公网 IPv4 仍放行
        assertThat(guard.validate("http://[64:ff9b::5db8:d822]/", false)).isNotNull();
    }

    @Test
    void normalizeBaseUrlStripsTrailingSlashAndRejectsControlChars() {
        assertThat(KbSsrfGuard.normalizeBaseUrl("  http://127.0.0.1:18080/  ")).isEqualTo("http://127.0.0.1:18080");
        assertThat(KbSsrfGuard.normalizeBaseUrl("http://127.0.0.1:18080///")).isEqualTo("http://127.0.0.1:18080");
        assertThatThrownBy(() -> KbSsrfGuard.normalizeBaseUrl("http://127.0.0.1/\nfoo"))
            .isInstanceOf(KbSsrfException.class);
        assertThatThrownBy(() -> KbSsrfGuard.normalizeBaseUrl("   "))
            .isInstanceOf(KbSsrfException.class);
    }
}
