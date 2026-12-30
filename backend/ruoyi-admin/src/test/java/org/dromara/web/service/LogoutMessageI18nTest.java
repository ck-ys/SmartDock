package org.dromara.web.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Q4.14（2026-12-29 缺陷审计）：退出登录记入登录日志的操作描述必须是中文「退出成功」，
 * 不随当前语言环境（en_US / zh_CN / 默认）退回英文「Exit successful」。
 *
 * <p>{@code SysLoginService.logout()} 走 {@code MessageUtils.message("user.logout.success")}，
 * 底层按 {@code LocaleContextHolder.getLocale()} 从 {@code i18n/messages} 取；这里用同 basename
 * 的 Spring {@link ResourceBundleMessageSource} 复现各语言环境下的资源解析。</p>
 */
@Tag("local")
class LogoutMessageI18nTest {

    private static ResourceBundleMessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        return source;
    }

    @Test
    void 退出成功在各语言环境均为中文() {
        ResourceBundleMessageSource source = messageSource();

        Locale previous = LocaleContextHolder.getLocale();
        try {
            LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
            assertEquals("退出成功", source.getMessage("user.logout.success", null, LocaleContextHolder.getLocale()));

            LocaleContextHolder.setLocale(Locale.US);
            assertEquals("退出成功", source.getMessage("user.logout.success", null, LocaleContextHolder.getLocale()));

            LocaleContextHolder.setLocale(Locale.ENGLISH);
            assertEquals("退出成功", source.getMessage("user.logout.success", null, LocaleContextHolder.getLocale()));
        } finally {
            LocaleContextHolder.setLocale(previous);
        }
    }
}
