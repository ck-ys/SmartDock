package com.smartdock.assistant.engine.core;

import org.dromara.common.core.service.ConfigService;
import org.dromara.common.core.utils.StringUtils;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * 跑脚本的两项系统参数（写文件总板 v1.2 STEP 6 / Q11 限时，2026-12-06）。
 *
 * <ul>
 *   <li>{@link #TIMEOUT_KEY}：一条命令最多跑多久，默认 120 秒（5–14400 秒，越界视为未配置）。
 *       运行环境板 v2.3（2026-12-09，3B 三个决定·全按推荐）：前台等 120 秒、硬上限 4 小时可配到 24 小时；
 *       口径是「隔离已经做好，规则层别把命令限制死」。</li>
 *   <li>{@link #IMAGE_KEY}：小房间用哪个镜像，默认 {@code python:3.12-slim}（板上「固定动作 Java 做、
 *       现写代码 Python 做」——镜像要带 python）。</li>
 * </ul>
 *
 * <p>口径照 {@link AssistantDocWorkLimits}：先读本租户行、非法再读默认租户 000000 行，仍非法回默认值；
 * 只在建 agent 的路径上读一次（{@code ToolRegistry}），工具执行线程零新增读取。</p>
 */
public final class AssistantRuntimeLimits {

    /** 跑脚本限时（秒） */
    public static final String TIMEOUT_KEY = "assistant.runtime.command-timeout-seconds";
    /** 跑脚本镜像 */
    public static final String IMAGE_KEY = "assistant.runtime.script-image";

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(120);
    public static final String DEFAULT_IMAGE = "python:3.12-slim";

    public static final int LOWER = 5;
    /** 4 小时（板 v2.3：硬上限 4 小时、可配到 24 小时；这里给到 14400，再长请改用后台工人而不是跑脚本） */
    public static final int UPPER = 14_400;
    private static final String DEFAULT_TENANT = "000000";

    /** 镜像名允许的字符：字母数字和 {@code . _ / : @ -}（不许空白、引号、控制字符——argv 里也不能塞花活） */
    private static final Pattern IMAGE_OK = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/:@-]{0,199}");

    public record Limits(Duration timeout, String image) {
    }

    private AssistantRuntimeLimits() {
    }

    public record Raw(String timeoutSeconds, String image) {
    }

    /** 两级解析（纯函数）：本租户原始值 → 默认租户原始值 → 默认值 */
    public static Limits resolve(Raw own, Raw fallback) {
        return new Limits(
            timeout(own == null ? null : own.timeoutSeconds(), fallback == null ? null : fallback.timeoutSeconds()),
            image(own == null ? null : own.image(), fallback == null ? null : fallback.image()));
    }

    private static Duration timeout(String own, String fallback) {
        Integer v = parseSeconds(own);
        if (v == null) {
            v = parseSeconds(fallback);
        }
        return v == null ? DEFAULT_TIMEOUT : Duration.ofSeconds(v);
    }

    private static Integer parseSeconds(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            int v = Integer.parseInt(s);
            return (v >= LOWER && v <= UPPER) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String image(String own, String fallback) {
        String a = cleanImage(own);
        if (a != null) {
            return a;
        }
        String b = cleanImage(fallback);
        return b == null ? DEFAULT_IMAGE : b;
    }

    private static String cleanImage(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        return IMAGE_OK.matcher(s).matches() ? s : null;
    }

    /** 建 agent 路径的读取口（任一异常回默认，不炸建会话） */
    public static Limits read(ConfigService cfg, String tenantId) {
        try {
            return resolve(readInTenant(cfg, tenantId), readInTenant(cfg, DEFAULT_TENANT));
        } catch (Exception e) {
            return new Limits(DEFAULT_TIMEOUT, DEFAULT_IMAGE);
        }
    }

    private static Raw readInTenant(ConfigService cfg, String tenantId) {
        if (cfg == null || StringUtils.isBlank(tenantId)) {
            return new Raw(null, null);
        }
        try {
            String timeout = AssistantTenantScope.call(tenantId, () -> cfg.getConfigValue(TIMEOUT_KEY));
            String image = AssistantTenantScope.call(tenantId, () -> cfg.getConfigValue(IMAGE_KEY));
            return new Raw(timeout, image);
        } catch (Exception e) {
            return new Raw(null, null);
        }
    }
}
