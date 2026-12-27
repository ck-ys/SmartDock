package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 分享链接地址拼接（§5 Q8-S）：优先 Referer/Origin（前端页面所在源），其次 X-Forwarded-*，
 * 最后退回当前请求地址；只接受 http/https，拒绝含路径/凭据等畸形 Host；公开页路径固定 /s/{token}。
 */
@Tag("local")
class ShareUrlBuilderTest {

    @Test
    void referer优先取源去掉路径与查询串() {
        assertThat(ShareUrlBuilder.resolveBase(
            "https://front.example.com/assistant/workspace?thread=1#x", "http://other.example.com",
            null, null, "http", "backend.local", 8090))
            .isEqualTo("https://front.example.com");
    }

    @Test
    void referer不可用时取origin_默认端口省略() {
        assertThat(ShareUrlBuilder.resolveBase(
            "not a url", "http://localhost:5188/whatever", null, null, "http", "backend.local", 8090))
            .isEqualTo("http://localhost:5188");
        assertThat(ShareUrlBuilder.resolveBase(
            null, "https://front.example.com:443", null, null, "http", "backend.local", 8090))
            .isEqualTo("https://front.example.com");
        assertThat(ShareUrlBuilder.resolveBase(
            null, "https://front.example.com:8443", null, null, "http", "backend.local", 8090))
            .isEqualTo("https://front.example.com:8443");
    }

    @Test
    void 无前端头时取转发头_非法转发Host被拒后退回请求地址() {
        assertThat(ShareUrlBuilder.resolveBase(
            null, null, "https", "public.example.com", "http", "backend.local", 8090))
            .isEqualTo("https://public.example.com");
        assertThat(ShareUrlBuilder.resolveBase(
            null, null, "https, http", "public.example.com:8443, internal:8090", "http", "backend.local", 8090))
            .isEqualTo("https://public.example.com:8443");
        // 含路径/空白/凭据的 Host 不可信，跳过转发头，退回请求自身 Host
        assertThat(ShareUrlBuilder.resolveBase(
            null, null, "https", "evil.example.com/path", "http", "backend.local", 8090))
            .isEqualTo("http://backend.local:8090");
        assertThat(ShareUrlBuilder.resolveBase(
            null, null, "https", "user@evil.example.com", "http", "backend.local", 8090))
            .isEqualTo("http://backend.local:8090");
    }

    @Test
    void 请求地址兜底_默认端口省略_非http协议拒绝() {
        assertThat(ShareUrlBuilder.resolveBase(null, null, null, null, "http", "backend.local", 80))
            .isEqualTo("http://backend.local");
        assertThat(ShareUrlBuilder.resolveBase(null, null, null, null, "https", "backend.local", 443))
            .isEqualTo("https://backend.local");
        assertThat(ShareUrlBuilder.resolveBase(null, null, null, null, "https", "backend.local", 8090))
            .isEqualTo("https://backend.local:8090");
        assertThat(ShareUrlBuilder.resolveBase(
            "ftp://front.example.com/x", "javascript:alert(1)", "ftp", "front.example.com", "ftp", "backend.local", 21))
            .isEqualTo("");
        assertThat(ShareUrlBuilder.resolveBase(
            null, null, null, null, null, null, 0)).isEqualTo("");
    }

    @Test
    void frontendBase从请求头读取且publicUrl拼接_s_token() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setScheme("http");
        req.setServerName("backend.local");
        req.setServerPort(8090);
        req.addHeader("Referer", "http://localhost:5188/assistant?thread=abc");
        assertThat(ShareUrlBuilder.frontendBase(req)).isEqualTo("http://localhost:5188");

        MockHttpServletRequest noHeader = new MockHttpServletRequest();
        noHeader.setScheme("https");
        noHeader.setServerName("api.example.com");
        noHeader.setServerPort(443);
        assertThat(ShareUrlBuilder.frontendBase(noHeader)).isEqualTo("https://api.example.com");
        assertThat(ShareUrlBuilder.frontendBase(null)).isEqualTo("");

        assertThat(ShareUrlBuilder.publicUrl("https://front.example.com/", "TOKEN")).isEqualTo("https://front.example.com/s/TOKEN");
        assertThat(ShareUrlBuilder.publicUrl("https://front.example.com", "TOKEN")).isEqualTo("https://front.example.com/s/TOKEN");
        assertThat(ShareUrlBuilder.publicUrl("https://front.example.com///", "TOKEN")).isEqualTo("https://front.example.com/s/TOKEN");
        assertThat(ShareUrlBuilder.publicUrl("", "TOKEN")).isEqualTo("/s/TOKEN");
        assertThat(ShareUrlBuilder.publicUrl(null, "TOKEN")).isEqualTo("/s/TOKEN");
    }
}
