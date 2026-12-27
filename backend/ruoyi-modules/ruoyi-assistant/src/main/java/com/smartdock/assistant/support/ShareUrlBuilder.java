package com.smartdock.assistant.support;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.util.Locale;

/**
 * 分享链接地址拼接（Q8-S，2026-12-27 契约 §5）：优先 Referer/Origin（前端页面所在源），
 * 其次 X-Forwarded-*，最后退回当前请求地址；只接受 http/https，拒绝含路径/凭据等畸形 Host；
 * 公开页路径固定 {@code /s/{token}}。
 */
public final class ShareUrlBuilder {

    private static final int MAX_HOST_LENGTH = 255;

    private ShareUrlBuilder() {
    }

    /** 从当前请求推导前端页面基地址（不含尾斜杠）；无法可靠推导时返回空串。 */
    public static String frontendBase(HttpServletRequest request) {
        if (request == null) {
            return "";
        }
        return resolveBase(request.getHeader("Referer"), request.getHeader("Origin"),
            request.getHeader("X-Forwarded-Proto"), request.getHeader("X-Forwarded-Host"),
            request.getScheme(), request.getServerName(), request.getServerPort());
    }

    /**
     * 按优先级解析前端基地址：Referer 源 → Origin 源 → X-Forwarded-* → 当前请求地址。
     * 所有候选都不可用或非 http/https 时返回空串。
     */
    static String resolveBase(String referer, String origin, String forwardedProto,
                              String forwardedHost, String requestScheme, String requestHost,
                              int requestPort) {
        String fromReferer = originFromUrl(referer);
        if (fromReferer != null) {
            return fromReferer;
        }
        String fromOrigin = originFromUrl(origin);
        if (fromOrigin != null) {
            return fromOrigin;
        }
        String fromForwarded = originFromForwarded(forwardedProto, forwardedHost);
        if (fromForwarded != null) {
            return fromForwarded;
        }
        String fromRequest = originFromRequest(requestScheme, requestHost, requestPort);
        return fromRequest == null ? "" : fromRequest;
    }

    /** 拼接公开访问地址：{base}/s/{token}；base 为空时返回站内绝对路径 /s/{token}。 */
    public static String publicUrl(String base, String token) {
        String safeToken = token == null ? "" : token;
        if (base == null || base.isBlank()) {
            return "/s/" + safeToken;
        }
        String trimmed = base.trim();
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        String clean = trimmed.substring(0, end);
        if (clean.isEmpty()) {
            return "/s/" + safeToken;
        }
        return clean + "/s/" + safeToken;
    }

    private static String originFromUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (Exception e) {
            return null;
        }
        String scheme = normalizeScheme(uri.getScheme());
        if (scheme == null) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return null;
        }
        // URI.getHost() 对 IPv6 可能不带方括号；拼回方括号后统一走 host:port 校验
        String hostPort = host;
        if (host.indexOf(':') >= 0 && !host.startsWith("[")) {
            hostPort = "[" + host + "]";
        }
        int port = uri.getPort();
        if (port > 0) {
            hostPort = hostPort + ":" + port;
        }
        return originFromHostPort(scheme, hostPort);
    }

    private static String originFromForwarded(String forwardedProto, String forwardedHost) {
        if (forwardedProto == null || forwardedHost == null) {
            return null;
        }
        String proto = firstCommaValue(forwardedProto);
        String host = firstCommaValue(forwardedHost);
        if (proto == null || host == null) {
            return null;
        }
        String scheme = normalizeScheme(proto);
        if (scheme == null) {
            return null;
        }
        return originFromHostPort(scheme, host);
    }

    private static String originFromRequest(String schemeRaw, String hostRaw, int port) {
        String scheme = normalizeScheme(schemeRaw);
        if (scheme == null || hostRaw == null || hostRaw.isBlank()) {
            return null;
        }
        String hostPort = hostRaw.trim();
        if (port > 0 && !hasPort(hostPort)) {
            hostPort = hostPort + ":" + port;
        }
        return originFromHostPort(scheme, hostPort);
    }

    private static String originFromHostPort(String scheme, String hostPortRaw) {
        String normalized = normalizeHostPort(scheme, hostPortRaw);
        if (normalized == null) {
            return null;
        }
        return scheme + "://" + normalized;
    }

    /**
     * 校验并归一 host[:port]：拒绝含路径/查询/凭据/空白的 Host；端口必须是 1-65535；
     * 默认端口（http:80 / https:443）省略，非默认端口保留。
     */
    private static String normalizeHostPort(String scheme, String hostPortRaw) {
        if (hostPortRaw == null) {
            return null;
        }
        String hostPort = hostPortRaw.trim();
        if (hostPort.isEmpty() || hostPort.length() > MAX_HOST_LENGTH) {
            return null;
        }
        for (int i = 0; i < hostPort.length(); i++) {
            char c = hostPort.charAt(i);
            if (Character.isWhitespace(c) || c == '/' || c == '\\' || c == '@' || c == '?'
                || c == '#' || c == '%') {
                return null;
            }
        }
        String host;
        String portText = null;
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            if (close <= 1) {
                return null;
            }
            host = hostPort.substring(0, close + 1);
            String inner = hostPort.substring(1, close);
            if (!isValidIpv6Literal(inner)) {
                return null;
            }
            if (close + 1 < hostPort.length()) {
                if (hostPort.charAt(close + 1) != ':') {
                    return null;
                }
                portText = hostPort.substring(close + 2);
            }
        } else {
            int firstColon = hostPort.indexOf(':');
            if (firstColon >= 0) {
                if (hostPort.indexOf(':', firstColon + 1) >= 0) {
                    return null;
                }
                host = hostPort.substring(0, firstColon);
                portText = hostPort.substring(firstColon + 1);
            } else {
                host = hostPort;
            }
            if (!isValidHostName(host)) {
                return null;
            }
        }
        Integer port = null;
        if (portText != null) {
            if (portText.isEmpty() || portText.length() > 5) {
                return null;
            }
            for (int i = 0; i < portText.length(); i++) {
                if (!Character.isDigit(portText.charAt(i))) {
                    return null;
                }
            }
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException e) {
                return null;
            }
            if (port < 1 || port > 65535) {
                return null;
            }
        }
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        if (port == null || port == defaultPort) {
            return host;
        }
        return host + ":" + port;
    }

    private static boolean isValidHostName(String host) {
        if (host == null || host.isEmpty() || host.length() > MAX_HOST_LENGTH) {
            return false;
        }
        boolean hasAlnum = false;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            boolean alnum = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            if (alnum) {
                hasAlnum = true;
            } else if (c != '.' && c != '-') {
                return false;
            }
        }
        return hasAlnum && host.charAt(0) != '.' && host.charAt(host.length() - 1) != '.';
    }

    private static boolean isValidIpv6Literal(String inner) {
        if (inner.isEmpty()) {
            return false;
        }
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex && c != ':' && c != '.') {
                return false;
            }
        }
        return inner.indexOf(':') >= 0;
    }

    private static boolean hasPort(String hostPort) {
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            return close >= 0 && close + 1 < hostPort.length() && hostPort.charAt(close + 1) == ':';
        }
        return hostPort.indexOf(':') >= 0;
    }

    private static String normalizeScheme(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if ("http".equals(value) || "https".equals(value)) {
            return value;
        }
        return null;
    }

    private static String firstCommaValue(String raw) {
        if (raw == null) {
            return null;
        }
        int comma = raw.indexOf(',');
        String first = comma >= 0 ? raw.substring(0, comma) : raw;
        String trimmed = first.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
