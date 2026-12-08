package com.smartdock.assistant.engine.core;

import org.dromara.common.core.service.ConfigService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.tenant.helper.TenantHelper;

import java.time.Duration;

/**
 * 文档工具箱的限时（写文件总板 v1.2 Q11-1 第 ③ 条，2026-12-06）：默认 60 秒，管理员可以在系统参数里改。
 *
 * <p>板上原文：「③ 限时，默认 60 秒」；验收 A25「把限时临时调到 3 秒……到点停下并明说；之后别的对话照常用」。
 * 口径照 {@link AssistantEvictionThreshold}：系统参数 {@link #CONFIG_KEY}，先读本租户行、非法再读默认租户
 * （000000）行，仍非法回 {@link #DEFAULT}。判据 = 可转 int 且 {@code 1 ≤ 秒数 ≤ 600}——空 / 非数字 / 越界
 * 一律视为未配置，不做钳制（配 0 期望生效 1 秒属于误配，静默改值会让管理员以为改了）。</p>
 *
 * <p>只在建 agent 的路径上读（{@code ToolRegistry} 里文档工具箱的构造器），工具执行线程零新增读取。
 * 刻意不进装配指纹：改了参数只影响新建的会话，缓存里的 agent 不重建（与驱逐阈值同一口径，非缺陷）。
 * 切租户读走 {@link AssistantTenantScope}（先存后还，不删超管的「切换单位」态）。</p>
 */
public final class AssistantDocWorkLimits {

    /** 系统参数 key：文档工具箱一次调用的限时（秒）；管理员在参数设置页按租户新增 */
    public static final String CONFIG_KEY = "assistant.doc.timeout-seconds";

    /** 默认限时 60 秒（板 Q11-1 第 ③ 条） */
    public static final Duration DEFAULT = Duration.ofSeconds(60);

    /** 合法下界：1 秒（0 秒等于什么都做不了，视为误配） */
    static final int LOWER = 1;

    /** 合法上界：10 分钟——再长就等于没有限时 */
    static final int UPPER = 600;

    /** 默认租户行：000000 设一次，未配 / 配错的租户继承它 */
    private static final String DEFAULT_TENANT = "000000";

    private AssistantDocWorkLimits() {
    }

    /**
     * 两级解析（纯函数）：先本租户原始值，非法再默认租户原始值，仍非法回 60 秒。
     */
    public static Duration resolve(String tenantRaw, String defaultRaw) {
        Integer own = parse(tenantRaw);
        if (own != null) {
            return Duration.ofSeconds(own);
        }
        Integer fallback = parse(defaultRaw);
        return fallback != null ? Duration.ofSeconds(fallback) : DEFAULT;
    }

    /** 单值判据：可转 int 且 1 ≤ v ≤ 600；null / 空白 / 非数字 / 越界返回 null。 */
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
     * 建 agent 路径的读取口：本租户 → 默认租户 000000 → 60 秒；任一异常回默认不外抛
     * （限时读不到不该炸建会话）。
     */
    public static Duration read(ConfigService cfg, String tenantId) {
        try {
            return resolve(readInTenant(cfg, tenantId), readInTenant(cfg, DEFAULT_TENANT));
        } catch (Exception e) {
            return DEFAULT;
        }
    }

    /**
     * 指定租户内读参数（null 归一为空串 = 未配置）。租户开关的判定与取值分开 try：
     * 纯单测没有 Spring 上下文时 {@code TenantHelper.isEnable()} 会抛，按「未启用」直读
     * （生产环境租户功能恒启用，恒走先存后还分支——{@code WebSearchTools.readTenantKey} 同款语义）。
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
