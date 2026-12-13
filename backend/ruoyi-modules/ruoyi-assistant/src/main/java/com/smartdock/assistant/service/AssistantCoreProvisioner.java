package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 新租户的助手核心初始化（平台转向 B2，2026-12-14）。
 *
 * <p>背景：新租户若没有 {@code assistant_config} 行，助手对这个租户就是「未开通」
 * （{@code AssistantConfigService.effective} 无行=关闭）。建租户时补一行
 * {@code enabled='1'}，其余列走 DDL 默认；不写 {@code tool_gate}（空=默认档，
 * MCP 即 owner-only）。</p>
 *
 * <p>幂等：同一租户可能被调用多次，已有行原样保留，不覆盖租户自己的配置。
 * 建租户事务由 {@code TenantCoreProvisioners} 统一编排；本实现抛出的异常原样上抛，
 * 让整个建租户回滚（新租户缺助手行比建不出来更糟）。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantCoreProvisioner implements TenantCoreProvisioner {

    /** 排在建租户钩子中段：不依赖其它模块的种子数据 */
    public static final int ORDER = 100;

    private final AssistantConfigMapper configMapper;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void provision(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("新建租户的 tenantId 不能为空");
        }
        // 显式按主键查（Mapper 已 @InterceptorIgnore，不依赖租户上下文）：已有行=幂等跳过
        if (configMapper.selectById(tenantId) != null) {
            log.debug("[assistant-provision] 租户 {} 已有助手配置行，跳过", tenantId);
            return;
        }
        AssistantConfig config = new AssistantConfig();
        config.setTenantId(tenantId);
        config.setEnabled("1");
        // 其余列留 null：MyBatis-Plus 默认 NOT_NULL 插入策略会省略，落 DDL 默认值
        configMapper.insert(config);
        log.info("[assistant-provision] 新租户助手配置已初始化（enabled=1） tenant={}", tenantId);
    }
}
