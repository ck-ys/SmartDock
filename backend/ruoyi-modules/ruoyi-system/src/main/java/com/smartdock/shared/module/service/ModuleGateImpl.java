package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.ModuleDisabledException;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link ModuleGate} 的实现：每个请求直读 sys_module，不缓存。
 *
 * <p>读失败的三种口径（都 fail-closed）：</p>
 * <ul>
 *   <li>{@link #isEnabled}：按「关」处理并记 error 日志——给单租户的后台调用用，不打断主流程。</li>
 *   <li>{@link #requireEnabled}：抛 {@link ModuleGateException}——给 HTTP 入口用，渲染成 503，明确告诉调用方「状态读不出来」。</li>
 *   <li>{@link #openTenantIds} / {@link #version}：抛 {@link ModuleGateException}——给跨租户任务与装配指纹用，
 *       调用方自己决定 fail-soft（跳过这一轮）还是 fail-closed（当作关闭）。</li>
 * </ul>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModuleGateImpl implements ModuleGate {

    /** sys_module.status：0=开 1=关 */
    public static final String OPEN = "0";

    public static final String CLOSED = "1";

    private final SysModuleMapper moduleMapper;

    @Override
    public boolean isEnabled(String tenantId, String moduleKey) {
        if (ModuleKeys.CORE.equals(moduleKey)) {
            return true;
        }
        if (StringUtils.isBlank(tenantId) || !ModuleRegistry.isModule(moduleKey)) {
            return false;
        }
        try {
            return OPEN.equals(moduleMapper.selectStatus(tenantId, moduleKey));
        } catch (Exception e) {
            log.error("读取业务模块状态失败，按关闭处理：module={}", moduleKey, e);
            return false;
        }
    }

    @Override
    public void requireEnabled(String tenantId, String moduleKey) {
        if (ModuleKeys.CORE.equals(moduleKey)) {
            return;
        }
        if (!ModuleRegistry.isModule(moduleKey)) {
            throw new IllegalArgumentException("未知的业务模块：" + moduleKey);
        }
        if (StringUtils.isBlank(tenantId)) {
            throw new ModuleDisabledException(moduleKey, tenantId);
        }
        String status;
        try {
            status = moduleMapper.selectStatus(tenantId, moduleKey);
        } catch (Exception e) {
            throw new ModuleGateException("读取业务模块状态失败：" + moduleKey, e);
        }
        if (!OPEN.equals(status)) {
            throw new ModuleDisabledException(moduleKey, tenantId);
        }
    }

    @Override
    public Map<String, Boolean> statusByModule(String tenantId) {
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (String key : ModuleRegistry.moduleKeys()) {
            result.put(key, false);
        }
        if (StringUtils.isBlank(tenantId)) {
            return result;
        }
        try {
            for (SysModule row : moduleMapper.selectByTenant(tenantId)) {
                if (result.containsKey(row.getModuleKey())) {
                    result.put(row.getModuleKey(), row.isOpen());
                }
            }
        } catch (Exception e) {
            throw new ModuleGateException("读取业务模块状态失败", e);
        }
        return result;
    }

    @Override
    public List<String> openTenantIds(String moduleKey) {
        // 核心和拼错的 key 没有「开着的租户」：不查库，直接当作没有——后台任务据此跳过这一轮
        if (!ModuleRegistry.isModule(moduleKey)) {
            return List.of();
        }
        try {
            return moduleMapper.selectOpenTenantIds(moduleKey);
        } catch (Exception e) {
            // 这里不能像 isEnabled 那样悄悄按关：跨租户任务把「读不到」当成「没人开」会一行日志都不留。
            // 抛出去，由调用方记 warn 并跳过这一轮（B0 §5 的 fail-soft 口径）
            throw new ModuleGateException("读取业务模块状态失败：" + moduleKey, e);
        }
    }

    @Override
    public long version(String tenantId) {
        // 没有租户上下文不去查库——查了就是跨租户读；按 0 处理，与「缺行 = 关」同一口径
        if (StringUtils.isBlank(tenantId)) {
            return 0L;
        }
        try {
            return moduleMapper.sumVersion(tenantId);
        } catch (Exception e) {
            throw new ModuleGateException("读取业务模块状态失败：tenant=" + tenantId, e);
        }
    }
}
