package com.smartdock.shared.module.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleBreakerContributor;
import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.ModuleSwitchPlanner;
import com.smartdock.shared.module.domain.vo.ModuleBreakerVo;
import com.smartdock.shared.module.domain.vo.ModuleCatalogVo;
import com.smartdock.shared.module.domain.vo.ModuleRestorePointVo;
import com.smartdock.shared.module.domain.vo.ModuleVo;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模块目录：五个模块的状态与元数据、能不能单独关、谁能改、恢复点只给能改的人。
 *
 * @author smartdock
 */
@Tag("local")
class ModuleCatalogServiceTest {

    private static final String T = "979000";

    private final ModuleGate gate = mock(ModuleGate.class);
    private final ModuleSwitchService switchService = mock(ModuleSwitchService.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final SysModuleMapper mapper = mock(SysModuleMapper.class);
    private final List<ModuleBreakerContributor> contributors = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ModuleBreakerContributor> contributorProvider = mock(ObjectProvider.class);
    private final ModuleCatalogService service =
        new ModuleCatalogService(gate, switchService, deploymentService, mapper, new ModuleBreakerRegistry(contributorProvider));

    @BeforeEach
    void 报熔断项的组件按测试里加的来() {
        when(contributorProvider.orderedStream()).thenAnswer(inv -> contributors.stream());
    }

    @Test
    void 目录按依赖顺序给全五个模块和元数据() {
        when(gate.statusByModule(T)).thenReturn(ModuleSwitchPlanner.allClosed());
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.row()).thenReturn(row(DeploymentModes.ORG));

        ModuleCatalogVo vo = service.catalog(7L, T, false);

        assertEquals(ModuleRegistry.moduleKeys(), vo.getModules().stream().map(ModuleVo::getModuleKey).toList());
        ModuleVo mission = vo.getModules().get(3);
        assertEquals("任务", mission.getLabel());
        assertEquals(List.of(ModuleKeys.PROFILE), mission.getDependsOn());
        assertEquals(List.of(ModuleKeys.FILE_SECURITY), vo.getModules().get(2).getDependents(), "风控的下游是文件安全");
        assertEquals("/smartdock/mission", mission.getEntryPath());
        assertEquals(DeploymentModes.ORG, vo.getDeploymentMode());
        assertNull(mission.getVersion(), "没有状态行时不编版本号");
    }

    @Test
    void 可选集成跟着目录下发_四条都对_且不混进硬依赖() {
        when(gate.statusByModule(T)).thenReturn(ModuleSwitchPlanner.allClosed());
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.row()).thenReturn(row(DeploymentModes.SOLO));

        List<ModuleVo> modules = service.catalog(1L, T, false).getModules();

        assertEquals(List.of(ModuleKeys.MISSION), modules.get(0).getOptionalIntegrations(), "画像 → 任务");
        assertEquals(List.of(ModuleKeys.MISSION), modules.get(1).getOptionalIntegrations(), "计费 → 任务");
        assertEquals(List.of(ModuleKeys.PROFILE), modules.get(2).getOptionalIntegrations(), "风控 → 画像");
        assertEquals(List.of(), modules.get(3).getOptionalIntegrations(), "任务没有可选集成");
        assertEquals(List.of(ModuleKeys.MISSION), modules.get(4).getOptionalIntegrations(), "文件安全 → 任务");
        assertEquals(List.of(ModuleKeys.RISK), modules.get(4).getDependsOn(), "硬依赖只有两条，可选集成不写进去");
        assertEquals(List.of(ModuleKeys.PROFILE), modules.get(3).getDependsOn());
    }

    @Test
    void 部署级熔断项归到各自模块_开关状态照旧() {
        when(gate.statusByModule(T)).thenReturn(state(ModuleKeys.PROFILE, ModuleKeys.RISK));
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.row()).thenReturn(row(DeploymentModes.SOLO));
        contributors.add(() -> List.of(
            new ModuleBreaker(ModuleKeys.RISK, "eventCollectionEnabled", "事件采集", false),
            new ModuleBreaker(ModuleKeys.PROFILE, "profileScoringEnabled", "画像打分", true)));

        List<ModuleVo> modules = service.catalog(1L, T, false).getModules();

        assertEquals(List.of(new ModuleBreakerVo("eventCollectionEnabled", "事件采集", false)), modules.get(2).getBreakers());
        assertEquals(List.of(new ModuleBreakerVo("profileScoringEnabled", "画像打分", true)), modules.get(0).getBreakers());
        assertEquals(List.of(), modules.get(1).getBreakers(), "没有熔断项的模块给空列表，前端不用判空");
        assertTrue(modules.get(2).getEnabled(), "熔断是运维开关，不改 sys_module 的开关状态");
    }

    @Test
    void 开着且下游没开才能单独关() {
        when(gate.statusByModule(T)).thenReturn(state(ModuleKeys.PROFILE));
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.row()).thenReturn(row(DeploymentModes.SOLO));

        List<ModuleVo> modules = service.catalog(1L, T, false).getModules();

        assertTrue(modules.get(0).getCanDisable(), "画像开着、任务没开 → 可以单独关");
        assertEquals(List.of(), modules.get(0).getDisableBlockedBy());
        assertFalse(modules.get(3).getCanDisable(), "任务关着 → 谈不上「能关」");

        when(gate.statusByModule(T)).thenReturn(state(ModuleKeys.PROFILE, ModuleKeys.MISSION));
        List<ModuleVo> blocked = service.catalog(1L, T, false).getModules();
        assertFalse(blocked.get(0).getCanDisable(), "任务还开着，画像不能单独关");
        assertEquals(List.of(ModuleKeys.MISSION), blocked.get(0).getDisableBlockedBy());
        assertTrue(blocked.get(3).getCanDisable(), "任务是最下游，可以单独关");
    }

    @Test
    void 版本与更新时间来自状态行() {
        when(gate.statusByModule(T)).thenReturn(state(ModuleKeys.PROFILE));
        Date at = new Date(1_700_000_000_000L);
        SysModule row = new SysModule();
        row.setModuleKey(ModuleKeys.PROFILE);
        row.setStatus(ModuleGateImpl.OPEN);
        row.setVersion(6L);
        row.setUpdatedAt(at);
        when(mapper.selectByTenant(T)).thenReturn(List.of(row));
        when(deploymentService.row()).thenReturn(row(DeploymentModes.SOLO));

        ModuleVo profile = service.catalog(1L, T, false).getModules().get(0);

        assertEquals(6L, profile.getVersion());
        assertSame(at, profile.getUpdatedAt());
    }

    @Test
    void 不能改的人_拿到该找谁的一句话_拿不到恢复点() {
        when(gate.statusByModule(T)).thenReturn(ModuleSwitchPlanner.allClosed());
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.canManageModules(7L)).thenReturn(false);

        when(deploymentService.row()).thenReturn(row(DeploymentModes.SOLO));
        ModuleCatalogVo solo = service.catalog(7L, T, false);
        assertFalse(solo.getCanEdit());
        assertEquals("只有 owner 能开关业务模块，请联系 owner", solo.getEditHint());

        when(deploymentService.row()).thenReturn(row(DeploymentModes.ORG));
        ModuleCatalogVo org = service.catalog(7L, T, false);
        assertEquals("只有平台超管或平台管理员能开关业务模块，请联系他们", org.getEditHint());
        assertNull(org.getRestorePoint());
        assertFalse(org.getHasEditPermission());
        verify(switchService, never()).restorePoint(T);
    }

    @Test
    void 能改的人_没有提示_拿到恢复点() {
        when(gate.statusByModule(T)).thenReturn(ModuleSwitchPlanner.allClosed());
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.canManageModules(1L)).thenReturn(true);
        when(deploymentService.row()).thenReturn(row(DeploymentModes.SHARED));
        ModuleRestorePointVo point = new ModuleRestorePointVo();
        point.setBatchId("1900000000000000001");
        when(switchService.restorePoint(T)).thenReturn(point);

        ModuleCatalogVo vo = service.catalog(1L, T, true);

        assertTrue(vo.getCanEdit());
        assertEquals("", vo.getEditHint());
        assertTrue(vo.getHasEditPermission());
        assertSame(point, vo.getRestorePoint());
        assertEquals(DeploymentModes.SHARED, vo.getDeploymentMode());
    }

    @Test
    void 能改开关要同时满足能管模块与带权限点_四种组合() {
        when(gate.statusByModule(T)).thenReturn(ModuleSwitchPlanner.allClosed());
        when(mapper.selectByTenant(T)).thenReturn(List.of());
        when(deploymentService.row()).thenReturn(row(DeploymentModes.ORG));
        ModuleRestorePointVo point = new ModuleRestorePointVo();
        point.setBatchId("1900000000000000001");
        when(switchService.restorePoint(T)).thenReturn(point);

        // 都能：能改，恢复点照发
        when(deploymentService.canManageModules(7L)).thenReturn(true);
        ModuleCatalogVo both = service.catalog(7L, T, true);
        assertTrue(both.getCanEdit(), "owner / 平台管理员且带 smartdock:module:edit → 能改");
        assertTrue(both.getHasEditPermission());
        assertEquals("", both.getEditHint());
        assertSame(point, both.getRestorePoint());

        // 只能管、角色没带权限点：接口会 403，不算能改
        ModuleCatalogVo manageOnly = service.catalog(7L, T, false);
        assertFalse(manageOnly.getCanEdit(), "能管模块但没 smartdock:module:edit → 页面不能给开关按钮");
        assertFalse(manageOnly.getHasEditPermission());
        assertNull(manageOnly.getRestorePoint(), "不能改就不下发恢复点");

        // 只有权限点、不是 owner / 平台管理员：服务层会拒，同样不算能改
        when(deploymentService.canManageModules(8L)).thenReturn(false);
        ModuleCatalogVo permissionOnly = service.catalog(8L, T, true);
        assertFalse(permissionOnly.getCanEdit(), "有权限点但过不了服务层 owner 判定 → 不能改");
        assertTrue(permissionOnly.getHasEditPermission(), "权限点本身照实下发（审计入口看它）");
        assertNull(permissionOnly.getRestorePoint());

        // 都不能
        ModuleCatalogVo neither = service.catalog(8L, T, false);
        assertFalse(neither.getCanEdit());
        assertNull(neither.getRestorePoint());
    }

    private static Map<String, Boolean> state(String... openKeys) {
        Map<String, Boolean> state = ModuleSwitchPlanner.allClosed();
        for (String key : openKeys) {
            state.put(key, true);
        }
        return state;
    }

    private static SysDeployment row(String mode) {
        SysDeployment row = new SysDeployment();
        row.setMode(mode);
        row.setOwnerUserId(1L);
        row.setVersion(0L);
        return row;
    }
}
