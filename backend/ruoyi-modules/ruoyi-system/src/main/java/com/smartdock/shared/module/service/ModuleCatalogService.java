package com.smartdock.shared.module.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleDef;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.ModuleSwitchPlanner;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.vo.ModuleBreakerVo;
import com.smartdock.shared.module.domain.vo.ModuleCatalogVo;
import com.smartdock.shared.module.domain.vo.ModuleVo;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 模块目录：把「五个模块的状态」「谁能改」「可用的恢复点」拼成一份给前端。所有登录用户都能看。
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class ModuleCatalogService {

    private final ModuleGate moduleGate;
    private final ModuleSwitchService switchService;
    private final DeploymentService deploymentService;
    private final SysModuleMapper moduleMapper;
    private final ModuleBreakerRegistry breakerRegistry;

    /**
     * @param userId            当前登录者
     * @param tenantId          当前租户
     * @param hasEditPermission 有没有 smartdock:module:edit 权限点（角色授没授）
     */
    public ModuleCatalogVo catalog(Long userId, String tenantId, boolean hasEditPermission) {
        Map<String, Boolean> state = moduleGate.statusByModule(tenantId);
        Map<String, SysModule> rows = moduleMapper.selectByTenant(tenantId).stream()
            .collect(Collectors.toMap(SysModule::getModuleKey, r -> r, (a, b) -> a));
        // 部署级熔断与模块开关分列保存：这里只是把熔断项带到目录里，开不开仍以 sys_module 为准
        Map<String, List<ModuleBreaker>> breakers = breakerRegistry.byModule();

        ModuleCatalogVo vo = new ModuleCatalogVo();
        for (ModuleDef def : ModuleRegistry.all()) {
            boolean enabled = ModuleSwitchPlanner.isOpen(state, def.key());
            List<String> blockedBy = ModuleSwitchPlanner.openDependents(state, def.key());
            ModuleVo module = new ModuleVo();
            module.setModuleKey(def.key());
            module.setLabel(def.label());
            module.setDescription(def.description());
            module.setEnabled(enabled);
            module.setDependsOn(def.dependsOn());
            module.setDependents(ModuleRegistry.dependentsOf(def.key()));
            module.setOptionalIntegrations(def.optionalIntegrations());
            module.setEntryPath(def.entryPath());
            module.setCanDisable(enabled && blockedBy.isEmpty());
            module.setDisableBlockedBy(blockedBy);
            module.setBreakers(breakers.getOrDefault(def.key(), List.of()).stream()
                .map(b -> new ModuleBreakerVo(b.itemKey(), b.label(), b.on()))
                .toList());
            SysModule row = rows.get(def.key());
            if (row != null) {
                module.setVersion(row.getVersion());
                module.setUpdatedAt(row.getUpdatedAt());
            }
            vo.getModules().add(module);
        }
        String mode = deploymentService.row().getMode();
        // 能管的身份（owner / 平台管理员）不够：写接口还要 smartdock:module:edit 权限点，
        // 两个条件都满足才下发「能改」，否则前端按钮点下去只会 403（多审回修 2026-12-14）
        boolean canEdit = deploymentService.canManageModules(userId) && hasEditPermission;
        vo.setCanEdit(canEdit);
        vo.setHasEditPermission(hasEditPermission);
        vo.setDeploymentMode(mode);
        vo.setEditHint(editHint(mode, canEdit));
        vo.setRestorePoint(canEdit ? switchService.restorePoint(tenantId) : null);
        return vo;
    }

    /** 没权限时给人看的一句话：该找谁开 */
    private static String editHint(String mode, boolean canEdit) {
        if (canEdit) {
            return "";
        }
        return DeploymentModes.isOwnerOnly(mode)
            ? "只有 owner 能开关业务模块，请联系 owner"
            : "只有平台超管或平台管理员能开关业务模块，请联系他们";
    }
}
