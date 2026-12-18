package com.smartdock.assistant.support;

import com.smartdock.shared.tenant.support.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.core.utils.ServletUtils;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Q22/03C 三端作用域（activeScope）后端校验组件——可直接被 BE-SKILL 的
 * skill / tool / quota 控制器注入复用。
 *
 * <p><b>请求头契约</b>：{@code X-Active-Scope: personal|company|tenant}（缺省按 tenant）；
 * {@code X-Active-Tenant: <tenantId>} 必须与当前生效租户（平台管理员动态选中租户 /
 * 登录租户）一致。非法作用域报 400，租户不一致报 403，绝不静默跨租户串数据。</p>
 *
 * <p><b>复用方式</b>：在 endpoint 入口调用 {@link #resolve()}，用返回的
 * {@link Context#tenantId()} / {@link Context#userId()} 作为数据范围；写配置接口额外调用
 * {@link Context#requireConfigPermission()}。注意：个人/团队·公司/租户三端切换不放大
 * 数据范围——会话/记忆/附件等个人数据始终按 userId 过滤；MCP/技能/工具仍以租户
 * tool_gate（停用 / 仅管理员）为准，个人或公司作用域不能绕过租户硬底线。</p>
 */
@Component
@RequiredArgsConstructor
public class ActiveScopeResolver {

    public static final String HEADER_SCOPE = "X-Active-Scope";
    public static final String HEADER_TENANT = "X-Active-Tenant";
    public static final String CONFIG_PERMISSION = "smartdock:assistant:config";

    private final TenantContext tenantContext;

    /** 作用域三值：个人 / 团队·公司 / 租户 */
    public enum Scope {
        PERSONAL("personal"),
        COMPANY("company"),
        TENANT("tenant");

        private final String wireValue;

        Scope(String wireValue) {
            this.wireValue = wireValue;
        }

        public String wireValue() {
            return wireValue;
        }

        /** 缺省/空白按 tenant；值域外 400 */
        public static Scope parse(String raw) {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) {
                return TENANT;
            }
            return switch (value) {
                case "personal" -> PERSONAL;
                case "company" -> COMPANY;
                case "tenant" -> TENANT;
                default -> throw new ServiceException("非法的 activeScope: " + raw, 400);
            };
        }
    }

    /**
     * 解析后的作用域上下文。{@code configManager} 同时覆盖平台管理员、通配权限与
     * {@value #CONFIG_PERMISSION}；普通成员在任意作用域都为 false。
     */
    public record Context(Scope scope, String tenantId, Long userId,
                          boolean platformAdmin, boolean configManager) {

        /** 配置写接口门卫：普通成员借 tenant 作用域也不能管理配置 */
        public void requireConfigPermission() {
            if (!configManager) {
                throw new ServiceException("当前作用域无权管理助手配置", 403);
            }
        }

        /** 平台级管理操作门卫 */
        public void requirePlatformAdmin() {
            if (!platformAdmin) {
                throw new ServiceException("该操作仅平台管理员可执行", 403);
            }
        }
    }

    /** 从当前 HTTP 请求读取 activeScope 头并校验 */
    public Context resolve() {
        HttpServletRequest request = ServletUtils.getRequest();
        if (request == null) {
            return resolve(null, null);
        }
        return resolve(request.getHeader(HEADER_SCOPE), request.getHeader(HEADER_TENANT));
    }

    /**
     * 纯参数入口（单测 / 跨线程复用）：解析作用域并校验租户头与生效租户一致。
     */
    public Context resolve(String rawScope, String rawTenant) {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录，无法确定当前作用域", 401);
        }
        Scope scope = Scope.parse(rawScope);
        String effectiveTenant = trimToNull(tenantContext.resolveTenantId(null));
        if (effectiveTenant == null) {
            throw new ServiceException("租户上下文缺失，无法确定当前作用域", 403);
        }
        String headerTenant = trimToNull(rawTenant);
        if (headerTenant != null && !headerTenant.equals(effectiveTenant)) {
            throw new ServiceException("当前作用域租户与生效租户不一致，请刷新页面后重试", 403);
        }
        boolean platformAdmin = tenantContext.isPlatformAdmin(userId);
        boolean configManager = platformAdmin
            || tenantContext.hasMenuPermission(userId, "*:*:*")
            || tenantContext.hasMenuPermission(userId, CONFIG_PERMISSION);
        return new Context(scope, effectiveTenant, userId, platformAdmin, configManager);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
