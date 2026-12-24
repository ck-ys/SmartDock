package com.smartdock.assistant.infrastructure.kb;

import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 知识库出站 SSRF 校验（WP2）。
 *
 * <p>规则：只允许 http/https 且不带用户信息；云元数据（含 100.100.100.200 / 192.0.0.192 /
 * fd00:ec2::254）/ link-local / 组播一律拒绝
 * （{@code SSRF_BLOCKED}，即使管理员确认内网也不放行）；loopback / 私网 / 未指定地址 / CGNAT /
 * IPv6 ULA 必须管理员显式确认内网（{@code allow_private_network='1'}），否则
 * {@code PRIVATE_NETWORK_CONFIRM_REQUIRED}；DNS 解析出的每个地址都校验（防 rebinding）；
 * 重定向每一跳复用同一校验。</p>
 */
@Component
public class KbSsrfGuard {

    private static final Pattern IPV4_LITERAL = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private final Function<String, InetAddress[]> resolver;

    /** Spring 默认构造：真实 DNS 解析 */
    @Autowired
    public KbSsrfGuard() {
        this(host -> {
            try {
                return InetAddress.getAllByName(host);
            } catch (UnknownHostException e) {
                return new InetAddress[0];
            }
        });
    }

    /** 测试注入 DNS 解析器 */
    KbSsrfGuard(Function<String, InetAddress[]> resolver) {
        this.resolver = resolver;
    }

    /**
     * 校验出站地址并返回规范化 URI。
     *
     * @param allowPrivateNetwork 管理员是否显式确认允许访问内网（仅对 loopback / 私网生效）
     */
    public URI validate(String rawUrl, boolean allowPrivateNetwork) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址为空");
        }
        for (int i = 0; i < rawUrl.length(); i++) {
            char c = rawUrl.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址包含非法控制字符");
            }
        }
        URI uri;
        try {
            uri = new URI(rawUrl.trim());
        } catch (URISyntaxException e) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址格式非法");
        }
        String scheme = uri.getScheme();
        if (scheme == null
            || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "只支持 http/https 服务地址");
        }
        if (uri.getRawUserInfo() != null || uri.getUserInfo() != null) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址不允许携带用户信息");
        }
        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank()) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址缺少主机名");
        }
        String host = stripBrackets(rawHost);

        InetAddress[] addresses = resolve(host);
        if (addresses.length == 0) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "无法解析主机：" + host);
        }
        boolean privateFound = false;
        for (InetAddress address : addresses) {
            InetAddress normalized = unwrapMapped(address);
            if (isAlwaysBlocked(normalized)) {
                throw new KbSsrfException(KbSsrfException.Code.SSRF_BLOCKED,
                    "禁止访问云元数据 / link-local / 组播地址");
            }
            if (isPrivateOrLoopback(normalized)) {
                privateFound = true;
            }
            // NAT64 / 6to4 / Teredo 等过渡前缀内嵌的 IPv4 也必须按同一规则判定
            for (InetAddress embedded : embeddedIpv4(address)) {
                if (isAlwaysBlocked(embedded)) {
                    throw new KbSsrfException(KbSsrfException.Code.SSRF_BLOCKED,
                        "禁止访问云元数据 / link-local / 组播地址");
                }
                if (isPrivateOrLoopback(embedded)) {
                    privateFound = true;
                }
            }
        }
        if (privateFound && !allowPrivateNetwork) {
            throw new KbSsrfException(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED,
                "目标地址属于内网 / 回环地址，需要管理员显式确认允许访问内网");
        }
        return uri;
    }

    /** 规范化服务地址：去首尾空白、去尾部斜杠；空 / 控制字符直接拒绝 */
    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址为空");
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址为空");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址包含非法控制字符");
            }
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "服务地址为空");
        }
        return value;
    }

    private InetAddress[] resolve(String host) {
        if (isIpLiteral(host)) {
            try {
                return new InetAddress[] {InetAddress.getByName(host)};
            } catch (UnknownHostException e) {
                throw new KbSsrfException(KbSsrfException.Code.INVALID_URL, "IP 地址非法：" + host);
            }
        }
        InetAddress[] found = resolver.apply(host.toLowerCase(Locale.ROOT));
        return found == null ? new InetAddress[0] : found;
    }

    private static String stripBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean isIpLiteral(String host) {
        if (IPV4_LITERAL.matcher(host).matches()) {
            return true;
        }
        return host.indexOf(':') >= 0;
    }

    /** IPv4-mapped / IPv4-compatible IPv6 还原成 IPv4 再判定 */
    private static InetAddress unwrapMapped(InetAddress address) {
        if (!(address instanceof Inet6Address)) {
            return address;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length != 16) {
            return address;
        }
        boolean prefixZero = true;
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                prefixZero = false;
                break;
            }
        }
        boolean mapped = prefixZero && bytes[10] == (byte) 0xFF && bytes[11] == (byte) 0xFF;
        boolean compatible = prefixZero && bytes[10] == 0 && bytes[11] == 0;
        if (!mapped && !compatible) {
            return address;
        }
        try {
            return InetAddress.getByAddress(Arrays.copyOfRange(bytes, 12, 16));
        } catch (UnknownHostException e) {
            return address;
        }
    }

    /**
     * 提取 NAT64（64:ff9b::/96、64:ff9b:1::/48）、6to4（2002::/16）、Teredo（2001::/32）内嵌的 IPv4。
     * 这些过渡地址在支持相应路由的网络里会落到内嵌 IPv4，不能只按普通 IPv6 放行。
     */
    private static InetAddress[] embeddedIpv4(InetAddress address) {
        if (!(address instanceof Inet6Address)) {
            return new InetAddress[0];
        }
        byte[] b = address.getAddress();
        if (b.length != 16) {
            return new InetAddress[0];
        }
        List<InetAddress> out = new ArrayList<>(2);
        // 64:ff9b::/96（well-known NAT64）与 64:ff9b:1::/48（local-use NAT64）
        boolean nat64 = b[0] == 0x00 && b[1] == 0x64 && b[2] == (byte) 0xFF && b[3] == (byte) 0x9B
            && ((b[4] == 0x00 && b[5] == 0x00) || (b[4] == 0x00 && b[5] == 0x01));
        if (nat64) {
            addEmbeddedIpv4(out, b, 12);
        }
        // 2002::/16（6to4）
        if (b[0] == 0x20 && b[1] == 0x02) {
            addEmbeddedIpv4(out, b, 2);
        }
        // 2001:0000::/32（Teredo）：前 4 字节是服务端 IPv4，后 4 字节是 XOR 混淆的客户端 IPv4
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x00) {
            addEmbeddedIpv4(out, b, 4);
            byte[] client = new byte[] {
                (byte) (b[12] ^ 0xFF), (byte) (b[13] ^ 0xFF),
                (byte) (b[14] ^ 0xFF), (byte) (b[15] ^ 0xFF)};
            addEmbeddedIpv4Bytes(out, client);
        }
        return out.toArray(new InetAddress[0]);
    }

    private static void addEmbeddedIpv4(List<InetAddress> out, byte[] source, int offset) {
        addEmbeddedIpv4Bytes(out, Arrays.copyOfRange(source, offset, offset + 4));
    }

    private static void addEmbeddedIpv4Bytes(List<InetAddress> out, byte[] bytes) {
        try {
            out.add(InetAddress.getByAddress(bytes));
        } catch (UnknownHostException ignored) {
            // 4 字节地址必可构造
        }
    }

    /** 云元数据 / link-local / 组播 / 广播：永远拒绝 */
    private static boolean isAlwaysBlocked(InetAddress address) {
        if (address.isLinkLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            int b2 = bytes[2] & 0xFF;
            int b3 = bytes[3] & 0xFF;
            // 255.255.255.255 广播
            if (b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255) {
                return true;
            }
            // 云厂商元数据：阿里云 100.100.100.200、Oracle 192.0.0.192
            if (b0 == 100 && b1 == 100 && b2 == 100 && b3 == 200) {
                return true;
            }
            return b0 == 192 && b1 == 0 && b2 == 0 && b3 == 192;
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            // AWS IPv6 元数据 fd00:ec2::254
            return (bytes[0] & 0xFF) == 0xFD && bytes[1] == 0x00 && bytes[2] == 0x0E
                && bytes[3] == (byte) 0xC2 && bytes[4] == 0x00 && bytes[5] == 0x00
                && bytes[6] == 0x00 && bytes[7] == 0x00 && bytes[8] == 0x00 && bytes[9] == 0x00
                && bytes[10] == 0x00 && bytes[11] == 0x00 && bytes[12] == 0x00 && bytes[13] == 0x00
                && bytes[14] == 0x02 && bytes[15] == 0x54;
        }
        return false;
    }

    /** 回环 / 私网 / 未指定 / CGNAT / IPv6 ULA 等：需管理员确认内网 */
    private static boolean isPrivateOrLoopback(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
            || address.isLinkLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            if (b0 == 0) {
                // 0.0.0.0/8
                return true;
            }
            if (b0 == 100 && (b1 & 0xC0) == 64) {
                // 100.64.0.0/10 CGNAT
                return true;
            }
            if (b0 == 198 && (b1 == 18 || b1 == 19)) {
                // 198.18.0.0/15 基准测试网段
                return true;
            }
            return b0 == 192 && b1 == 0 && (bytes[2] & 0xFF) == 0;
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            // fc00::/7 唯一本地地址
            return (bytes[0] & 0xFE) == 0xFC;
        }
        return false;
    }
}
