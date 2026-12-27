package com.smartdock.shared.demo.service;

import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.system.domain.SysMenu;
import org.dromara.system.service.ISysConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 演示模式（简化板 v2.0 Q1/Q7，2026-12-25 回执）：演示账号的配置与判定。
 *
 * <p><b>总开关不重启</b>：优先读系统设置页写的参数设置键 {@value #CONFIG_KEY_ENABLED}（走
 * {@code ISysConfigService.selectConfigByKey} 缓存，网页改完由 {@code @CachePut} 立即刷新），
 * 未配置或空串时回退启动参数 {@code smartdock.demo.enabled}（环境变量 {@code DEMO_MODE}）。默认关。</p>
 *
 * <p>演示账号 = 默认租户里、账号名等于 {@code username}、带「演示成员」角色（{@link #DEMO_ROLE_KEY}）
 * 且不是超级管理员——四条缺一不可。</p>
 *
 * @author smartdock
 */
@Service
public class DemoAccountService {

    /** 参数设置键名：true 开、false 关；在「系统设置」页拨动开关即改这一行 */
    public static final String CONFIG_KEY_ENABLED = "demo.enabled";

    /** 演示成员角色的角色键：没有这个角色的账号不算演示账号 */
    public static final String DEMO_ROLE_KEY = "demo_member";

    /** 演示账号业务后台允许的顶级菜单：画像与分析 / 任务中心 / AI 助手（不含系统与平台运营） */
    public static final Set<Long> DEMO_BUSINESS_TOP_MENU_IDS = Set.of(12000L, 9000L, 11930L);

    /** 这三个顶级菜单下也不给演示账号的子菜单：AI 助手下的「能力中心」在左栏收窄里去掉 */
    public static final Set<Long> DEMO_BUSINESS_HIDDEN_CHILD_MENU_IDS = Set.of(12063L);

    private final boolean enabledFallback;
    private final String username;
    private final ISysConfigService configService;

    public DemoAccountService(boolean enabled, String username) {
        this(enabled, username, null);
    }

    @Autowired
    public DemoAccountService(@Value("${smartdock.demo.enabled:false}") boolean enabled,
                              @Value("${smartdock.demo.username:demo}") String username,
                              ISysConfigService configService) {
        this.enabledFallback = enabled;
        this.username = StringUtils.trim(StringUtils.blankToDefault(username, StringUtils.EMPTY));
        this.configService = configService;
    }

    /**
     * 在指定租户上下文执行，退出时恢复进入前的动态租户——不裸用 {@link TenantHelper#dynamic}：
     * 它的 finally 在登录线程上会连删 Redis/SaHolder 里超管切换租户的持久键（AGENTS.md 铁律 6 / TenantScopes 同款）。
     */
    public static <T> T callInTenantPreserving(String tenantId, Supplier<T> body) {
        String prevLocal = TenantHelper.getLocalDynamic();
        TenantHelper.setLocalDynamic(tenantId);
        try {
            return body.get();
        } finally {
            // 只还回/清掉线程内临时值（prevLocal 为 null 时移除 ThreadLocal），绝不写删 Redis 或 SaHolder
            TenantHelper.setLocalDynamic(prevLocal);
        }
    }

    /** 开关实时值：参数设置里写了 true / false 就听它的（网页改立即生效），空值回退启动参数 */
    public boolean isEnabled() {
        if (configService != null) {
            try {
                String raw = callInTenantPreserving(TenantConstants.DEFAULT_TENANT_ID,
                    () -> configService.selectConfigByKey(CONFIG_KEY_ENABLED));
                if (StringUtils.isNotBlank(raw)) {
                    return parseSwitchValue(raw);
                }
            } catch (Exception e) {
                // 纯单测 / 无 Sa-Token 上下文环境：回退启动参数
            }
        }
        return enabledFallback;
    }

    /** 参数值解析口径（isEnabled 与开关接口共用） */
    public static boolean parseSwitchValue(String raw) {
        if (raw == null) return false;
        String v = raw.trim();
        return "true".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v) || "1".equals(v);
    }

    /** 配置的演示账号登录名；没配时是空串 */
    public String username() {
        return username;
    }

    /** 这个登录人是不是演示账号（不看开关：关掉开关时正在演示的人仍受防盗锁与菜单收窄保护） */
    public boolean isDemoAccount(String tenantId, String userName, Long userId, Set<String> roleKeys) {
        return matches(username, tenantId, userName, userId, roleKeys);
    }

    /** 当前登录人是不是演示账号（供自助接口调用；未登录返回 false） */
    public boolean isCurrentLoginDemo() {
        try {
            LoginUser lu = LoginHelper.getLoginUser();
            if (lu == null) {
                return false;
            }
            Set<String> roles = lu.getRolePermission();
            return isDemoAccount(lu.getTenantId(), lu.getUsername(), lu.getUserId(), roles);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean matches(String configuredUsername, String tenantId,
                           String userName, Long userId, Set<String> roleKeys) {
        if (configuredUsername == null || configuredUsername.isEmpty()) {
            return false;
        }
        if (!TenantConstants.DEFAULT_TENANT_ID.equals(tenantId)) {
            return false;
        }
        if (!configuredUsername.equals(userName)) {
            return false;
        }
        if (userId == null || SystemConstants.SUPER_ADMIN_ID.equals(userId)) {
            return false;
        }
        return roleKeys != null && roleKeys.contains(DEMO_ROLE_KEY);
    }

    /**
     * 业务后台菜单收窄（Q7-1）：演示账号只留「画像与分析 / 任务中心 / AI 助手」三大块（按菜单 id 或名称认顶级），
     * 并去掉 AI 助手下的「能力中心」。按父子映射过滤，不依赖输入列表里父一定排在子前。
     */
    public static List<SysMenu> filterDemoMenus(List<SysMenu> menus) {
        if (menus == null || menus.isEmpty()) {
            return List.of();
        }
        Set<Long> allowedIds = new HashSet<>();
        Set<Long> topAllowed = new HashSet<>();
        for (SysMenu m : menus) {
            if (m == null || m.getMenuId() == null) continue;
            boolean top = m.getParentId() == null || m.getParentId() == 0L;
            if (top) {
                boolean allow = DEMO_BUSINESS_TOP_MENU_IDS.contains(m.getMenuId())
                    || List.of("画像与分析", "任务中心", "AI 助手").contains(StringUtils.blankToDefault(m.getMenuName(), ""));
                if (allow) topAllowed.add(m.getMenuId());
            }
        }
        // 逐级向下扩散「父已保留」：最多 N 轮收敛
        for (int pass = 0; pass < menus.size(); pass++) {
            int before = allowedIds.size();
            allowedIds.addAll(topAllowed);
            for (SysMenu m : menus) {
                if (m == null || m.getMenuId() == null || m.getParentId() == null) continue;
                if (DEMO_BUSINESS_HIDDEN_CHILD_MENU_IDS.contains(m.getMenuId())) continue;
                if (allowedIds.contains(m.getParentId())) {
                    allowedIds.add(m.getMenuId());
                }
            }
            if (allowedIds.size() == before) break;
        }
        List<SysMenu> kept = new ArrayList<>();
        for (SysMenu m : menus) {
            if (m != null && m.getMenuId() != null && allowedIds.contains(m.getMenuId())) {
                kept.add(m);
            }
        }
        return kept;
    }
}
