package com.smartdock.assistant.engine.core;

import org.dromara.common.core.service.ConfigService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.tenant.helper.TenantHelper;

/**
 * 记忆自动记 / 自动整理每日调用上限读取（D6，2026-12-20）：默认 60，管理员在「参数设置」页改
 * 系统参数 {@link #CONFIG_KEY}（先读本租户行、非法再读默认租户 000000 行，仍非法回调用方给的默认值）。
 *
 * <p>口径照 {@link AssistantDocWorkLimits} / {@link AssistantEvictionThreshold}：判据 = 可转 int 且
 * {@code 0 ≤ v ≤ 10000}；0 = 今天不允许任何自动调用（自动记 / 自动整理共用同一个人的额度），
 * 空 / 非数字 / 越界一律视为未配置，不做钳制。读取走 {@link AssistantTenantScope}（先存后还，
 * 不删超管的「切换单位」态）；任一异常回默认值，不炸自动记 / 概览。</p>
 */
public final class AssistantMemoryAutoLimits {

    /** 系统参数 key：每人每日自动调用上限（自动记 + 自动整理合计） */
    public static final String CONFIG_KEY = "assistant.memory.auto.daily-limit";

    /** 缺键默认 60（板 D6「建议值 60」） */
    public static final int DEFAULT = 60;

    /** 合法下界：0 = 不允许任何自动调用 */
    static final int LOWER = 0;

    /** 合法上界：10000（再大等于没有上限，视为误配） */
    static final int UPPER = 10_000;

    /** 默认租户行：000000 设一次，未配 / 配错的租户继承它 */
    private static final String DEFAULT_TENANT = "000000";

    private AssistantMemoryAutoLimits() {
    }

    /**
     * 两级解析（纯函数）：本租户原始值 → 默认租户原始值 → 调用方给的默认值。
     */
    public static int resolve(String tenantRaw, String defaultRaw, int fallback) {
        Integer own = parse(tenantRaw);
        if (own != null) {
            return own;
        }
        Integer fallbackTenant = parse(defaultRaw);
        return fallbackTenant != null ? fallbackTenant : fallback;
    }

    /** 单值判据：可转 int 且 0 ≤ v ≤ 10000；null / 空白 / 非数字 / 越界返回 null。 */
    private static Integer parse(String raw) {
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

    /**
     * 读取口：本租户 → 默认租户 000000 → fallback（Spring 属性默认，通常 60）；任一异常回 fallback。
     */
    public static int read(ConfigService cfg, String tenantId, int fallback) {
        try {
            return resolve(readInTenant(cfg, tenantId), readInTenant(cfg, DEFAULT_TENANT), fallback);
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * 指定租户内读参数（null 归一为空串 = 未配置）。租户开关判定单独 try：纯单测无 Spring 上下文时
     * isEnable 会抛，按「未启用」直读（生产 tenant.enable=true 恒走 AssistantTenantScope 分支）。
     */
    private static String readInTenant(ConfigService cfg, String tenantId) {
        if (cfg == null || StringUtils.isBlank(tenantId)) {
            return "";
        }
        boolean tenantEnabled = false;
        try {
            tenantEnabled = TenantHelper.isEnable();
        } catch (Exception ignored) {
            // 无 Spring 上下文
        }
        try {
            String raw = tenantEnabled
                ? AssistantTenantScope.call(tenantId, () -> cfg.getConfigValue(CONFIG_KEY))
                : cfg.getConfigValue(CONFIG_KEY);
            return raw == null ? "" : raw;
        } catch (Exception e) {
            return "";
        }
    }
}
