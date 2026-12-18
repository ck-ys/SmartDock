package com.smartdock.shared.security.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.vo.SysRoleVo;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysTenantMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.SysTenantLoginChecker;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 认证链路状态守卫（Q20-1）：短缓存校验账号存在/启用、租户可登录（未停用未到期）、角色版本未变。
 *
 * <p>停用/删除/改角色时除了立即 kickout 旧 token，还在这里做 30 秒短缓存兜底：多实例下
 * kickout 可能只到达部分节点，旧 token 下一次请求触发重查即可拦下并踢掉。写接口同样走该拦截器，
 * 单位停用/到期期间写操作直接拒绝。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class UserStateGuard {

    private static final long CACHE_TTL_MS = 30_000L;

    private final SysUserMapper userMapper;
    private final SysTenantMapper tenantMapper;
    private final SysRoleMapper roleMapper;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    /**
     * 校验当前登录用户；返回 null 表示放行，否则返回给用户看的拒绝原因。
     */
    public String check(LoginUser loginUser) {
        if (loginUser == null) {
            return "登录信息不完整，请重新登录";
        }
        return check(loginUser.getTenantId(), loginUser.getUserId(), loginUser.getRolePermission());
    }

    /**
     * 按 token 快照校验账号与角色版本。
     */
    public String check(String tenantId, Long userId, Set<String> tokenRoleKeys) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            return "登录信息不完整，请重新登录";
        }
        int roleHash = tokenRoleKeys == null ? 0 : tokenRoleKeys.hashCode();
        String key = tenantId + ":" + userId + ":" + roleHash;
        long now = System.currentTimeMillis();
        CacheEntry cached = cache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.deny();
        }
        String deny = evaluate(tenantId, userId, tokenRoleKeys, new Date());
        cache.put(key, new CacheEntry(deny, now + CACHE_TTL_MS));
        return deny;
    }

    /** 清除指定用户的短缓存（账号/租户状态变更时调用；不依赖缓存也能靠 30 秒自然过期） */
    public void evictUser(String tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return;
        }
        String prefix = tenantId + ":" + userId + ":";
        cache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    /** 清空短缓存（租户整体变更时用） */
    public void evictTenant(String tenantId) {
        if (tenantId == null) {
            return;
        }
        String prefix = tenantId + ":";
        cache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    String evaluate(String tenantId, Long userId, Set<String> tokenRoleKeys, Date now) {
        SysUser user = userMapper.selectState(tenantId, userId);
        if (user == null || "1".equals(user.getDelFlag()) || "1".equals(user.getStatus())) {
            return "账号已停用或不存在，请重新登录";
        }
        SysTenantVo tenant = tenantMapper.selectVoByTenantIdIgnoreTenant(tenantId);
        if (!SysTenantLoginChecker.isLoginable(tenant, now)) {
            return "单位已停用或已到期，请联系管理员";
        }
        if (tokenRoleKeys != null) {
            Set<String> current = new HashSet<>();
            List<SysRoleVo> roles = roleMapper.selectRolesByUserId(userId);
            if (roles != null) {
                for (SysRoleVo role : roles) {
                    if (role != null && role.getRoleKey() != null) {
                        current.add(role.getRoleKey());
                    }
                }
            }
            if (!current.equals(tokenRoleKeys)) {
                return "权限已变化，请重新登录";
            }
        }
        return null;
    }

    private record CacheEntry(String deny, long expiresAt) {
    }
}
