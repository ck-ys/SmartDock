package com.smartdock.shared.module.service;

import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleProvisioningHandler;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.SysModuleAudit;
import com.smartdock.shared.module.domain.bo.ModulePresetBo;
import com.smartdock.shared.module.domain.bo.ModuleRestoreBo;
import com.smartdock.shared.module.domain.bo.ModuleSwitchBo;
import com.smartdock.shared.module.domain.vo.ModuleChangeVo;
import com.smartdock.shared.module.domain.vo.ModuleSwitchResultVo;
import com.smartdock.shared.module.service.ModuleSwitchService.Operator;
import com.smartdock.shared.module.mapper.SysModuleAuditMapper;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 开关服务的写路径：先拿租户锁再读、按算账结果落状态、每格一条审计、打开的模块才做初始化、恢复点的判定。
 *
 * <p>Mapper 用内存假件顶着（状态表存在 Map、审计流水存在 List 里），所以「打开 → 全部关闭 → 恢复」可以连着跑，
 * 走的是真实服务代码。</p>
 *
 * <p>变异验证（2026-12-14）：见 {@code .workshop/logs} 本批记录。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleSwitchServiceTest {

    private static final String T = "979000";
    private static final Operator OP = new Operator(7L, T, "192.0.2.10");

    private final SysModuleMapper moduleMapper = mock(SysModuleMapper.class);
    private final SysModuleAuditMapper auditMapper = mock(SysModuleAuditMapper.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ModuleProvisioningHandler> handlers = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ModuleDisableGuard> disableGuards = mock(ObjectProvider.class);
    private final ModuleProvisioningHandler riskHandler = mock(ModuleProvisioningHandler.class);
    private final ModuleProvisioningHandler profileHandler = mock(ModuleProvisioningHandler.class);
    private final ModuleDisableGuard billingGuard = mock(ModuleDisableGuard.class);

    /** 内存里的状态表：id → 行 */
    private final Map<Long, SysModule> store = new LinkedHashMap<>();
    /** 内存里的审计流水（只增） */
    private final List<SysModuleAudit> audits = new ArrayList<>();

    private ModuleSwitchService service;

    @Test
    void 打开一个模块_锁_读_写状态_写审计_做初始化() {
        seedClosed();

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.RISK, "0", false, "团队要开始用风控"), OP);

        verify(moduleMapper).lock("module:switch:" + T);
        verify(moduleMapper).selectByTenantForUpdate(T);
        verify(moduleMapper).updateStatus(idOf(ModuleKeys.RISK), "0", 7L);
        verify(moduleMapper, never()).insertRow(any());

        assertEquals(1, vo.getChanged().size());
        ModuleChangeVo change = vo.getChanged().get(0);
        assertEquals(ModuleKeys.RISK, change.getModuleKey());
        assertEquals("1", change.getBefore());
        assertEquals("0", change.getAfter());
        assertEquals("风控", change.getLabel());
        assertEquals(Boolean.TRUE, vo.getAfter().get(ModuleKeys.RISK));
        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.PROFILE), "没点开的模块不许被顺手打开");
        assertEquals(ModuleRegistry.moduleKeys(), List.copyOf(vo.getAfter().keySet()), "五个模块都给全，按依赖顺序");

        SysModuleAudit audit = audits.get(0);
        assertEquals("ENABLE", audit.getAction());
        assertEquals("1", audit.getBeforeStatus());
        assertEquals("0", audit.getAfterStatus());
        assertEquals(4L, audit.getVersion(), "审计里的版本号 = 这一格自增后的版本");
        assertEquals(vo.getBatchId(), audit.getBatchId());
        assertEquals(7L, audit.getActorUserId());
        assertEquals(T, audit.getTenantId());
        assertEquals("192.0.2.10", audit.getActorIp());
        assertEquals("团队要开始用风控", audit.getReason());
        assertEquals(4L, store.get(idOf(ModuleKeys.RISK)).getVersion(), "状态行的版本号跟着 +1");

        verify(riskHandler, times(1)).provision(T);
        verify(profileHandler, never()).provision(any());
    }

    @Test
    void 关闭一个模块_不做初始化() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "先开画像"), OP);

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.PROFILE, "1", false, "暂时不用了"), OP);

        assertEquals("DISABLE", audits.get(1).getAction());
        assertEquals("0", audits.get(1).getBeforeStatus());
        assertEquals("1", audits.get(1).getAfterStatus());
        assertEquals(5L, audits.get(1).getVersion());
        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.PROFILE));
        verify(moduleMapper, times(1)).updateStatus(idOf(ModuleKeys.PROFILE), "1", 7L);
        verify(profileHandler, times(1)).provision(T);   // 初始化只在打开那一次做，关闭不再做
    }

    @Test
    void 状态本来就是这样_什么都不写() {
        seedClosed();

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.BILLING, "1", false, "已经是关的"), OP);

        assertTrue(vo.getChanged().isEmpty());
        assertNull(vo.getBatchId());
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
        verify(moduleMapper, never()).insertRow(any());
        assertTrue(audits.isEmpty());
        verifyNoInteractions(riskHandler, profileHandler);
    }

    @Test
    void 缺那一行_直接建成目标状态_审计记版本零() {
        seedClosed();
        store.remove(idOf(ModuleKeys.BILLING));

        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "补行并打开"), OP);

        verify(moduleMapper).insertRow(any(SysModule.class));
        SysModule created = store.values().stream()
            .filter(r -> ModuleKeys.BILLING.equals(r.getModuleKey())).findFirst().orElseThrow();
        assertNotNull(created.getId());
        assertEquals(T, created.getTenantId(), "新行显式写租户，不依赖线程上下文");
        assertEquals("0", created.getStatus());
        assertEquals("ENABLE", audits.get(0).getAction());
        assertEquals(0L, audits.get(0).getVersion());
        assertEquals("1", audits.get(0).getBeforeStatus(), "缺行按关处理，所以 before 记关");
    }

    @Test
    void 依赖不满足_不带连带_拒绝且什么都不写() {
        seedClosed();

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.switchModule(switchBo(ModuleKeys.MISSION, "0", false, "想用任务"), OP));

        assertTrue(ex.getMessage().contains("「画像」"), ex.getMessage());
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
        verify(moduleMapper, never()).insertRow(any());
        assertTrue(audits.isEmpty());
        verifyNoInteractions(profileHandler);
    }

    @Test
    void 连带打开_先上游后下游_同一批号() {
        seedClosed();

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.MISSION, "0", true, "连带打开"), OP);

        assertEquals(List.of(ModuleKeys.PROFILE, ModuleKeys.MISSION), moduleKeysOf(audits));
        assertEquals(1, audits.stream().map(SysModuleAudit::getBatchId).distinct().count(), "一次操作一个批号");
        assertEquals(vo.getBatchId(), audits.get(0).getBatchId());
        assertEquals(2, vo.getChanged().size());
        verify(profileHandler).provision(T);
        verify(riskHandler, never()).provision(any());
    }

    @Test
    void 没有权限_连锁都不拿() {
        seedClosed();
        doThrow(new ServiceException("只有平台 owner 或平台管理员能修改业务模块开关"))
            .when(deploymentService).assertCanManageModules(9L);

        assertThrows(ServiceException.class,
            () -> service.switchModule(switchBo(ModuleKeys.RISK, "0", false, "越权"), new Operator(9L, T, "192.0.2.10")));

        verify(deploymentService).assertCanManageModules(9L);
        verifyNoInteractions(moduleMapper);
    }

    @Test
    void 租户上下文缺失_拒绝且不碰库() {
        seedClosed();

        assertThrows(ServiceException.class,
            () -> service.switchModule(switchBo(ModuleKeys.RISK, "0", false, "没有租户"), new Operator(7L, " ", "192.0.2.10")));

        verifyNoInteractions(moduleMapper);
    }

    @Test
    void 审计写不进去_整个开关抛出去_不往下做初始化() {
        seedClosed();
        doThrow(new IllegalStateException("audit table unavailable")).when(auditMapper).insertRow(any());

        assertThrows(IllegalStateException.class,
            () -> service.switchModule(switchBo(ModuleKeys.RISK, "0", false, "审计会失败"), OP));

        verifyNoInteractions(riskHandler, profileHandler);
    }

    @Test
    void 全部关闭_从下游往上游_原因记固定值_留下恢复点() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.FILE_SECURITY, "0", true, "开文件安全"), OP);   // 连带开风控
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);
        service.switchModule(switchBo(ModuleKeys.MISSION, "0", false, "开任务"), OP);
        int before = audits.size();
        clearInvocations(riskHandler, profileHandler);   // 准备步骤里开过模块，初始化当然被调过；只看下面这次「全部关闭」

        ModulePresetBo bo = new ModulePresetBo();
        bo.setPreset("CLOSE_ALL");
        ModuleSwitchResultVo vo = service.applyPreset(bo, OP);

        List<SysModuleAudit> batch = audits.subList(before, audits.size());
        assertEquals(List.of(ModuleKeys.FILE_SECURITY, ModuleKeys.MISSION, ModuleKeys.RISK, ModuleKeys.PROFILE),
            moduleKeysOf(batch), "先关最下游：文件安全 → 任务 → 风控 → 画像");
        assertTrue(batch.stream().allMatch(a -> ModuleSwitchService.REASON_CLOSE_ALL.equals(a.getReason())));
        assertEquals(4, vo.getChanged().size());
        assertFalse(vo.getAfter().values().stream().anyMatch(Boolean::booleanValue), "五个模块全关");
        assertEquals(Boolean.TRUE, vo.getRestoreAvailable(), "全部关闭之后应当可以恢复到关闭前的那组");
        assertEquals(vo.getBatchId(), vo.getRestorePoint().getBatchId());
        assertEquals(List.of(ModuleKeys.FILE_SECURITY, ModuleKeys.MISSION, ModuleKeys.PROFILE, ModuleKeys.RISK),
            vo.getRestorePoint().getModules(), "关闭前开着的那组（按 module_key 排序，与真实 SQL 的 order by 一致）");
        verifyNoInteractions(riskHandler, profileHandler);   // 关闭不做初始化
    }

    @Test
    void 推荐组合_不填原因时记组合名() {
        seedClosed();

        ModulePresetBo bo = new ModulePresetBo();
        bo.setPreset("MINIMAL");
        ModuleSwitchResultVo vo = service.applyPreset(bo, OP);

        assertEquals(List.of(ModuleKeys.PROFILE, ModuleKeys.MISSION), moduleKeysOf(audits));
        assertTrue(audits.stream().allMatch(a -> "apply_recommended:MINIMAL".equals(a.getReason())));
        assertEquals(2, vo.getChanged().size());
        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.RISK));
    }

    @Test
    void 恢复到全部关闭之前的那组() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "开计费"), OP);
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);
        service.switchModule(switchBo(ModuleKeys.MISSION, "0", false, "开任务"), OP);
        ModulePresetBo close = new ModulePresetBo();
        close.setPreset("CLOSE_ALL");
        String closedBatch = service.applyPreset(close, OP).getBatchId();
        int before = audits.size();

        ModuleRestoreBo restore = new ModuleRestoreBo();
        restore.setBatchId(closedBatch);
        ModuleSwitchResultVo vo = service.restoreLast(restore, OP);

        List<SysModuleAudit> restored = audits.subList(before, audits.size());
        assertEquals(List.of(ModuleKeys.PROFILE, ModuleKeys.BILLING, ModuleKeys.MISSION), moduleKeysOf(restored),
            "按依赖顺序从上游往下游开");
        assertTrue(restored.stream().allMatch(a -> ModuleSwitchService.REASON_RESTORE_LAST.equals(a.getReason())));
        assertNotEquals(closedBatch, vo.getBatchId(), "恢复是新的一批");
        assertEquals(3, vo.getChanged().size());
        assertEquals(Map.of(
            "profile", true, "billing", true, "mission", true, "risk", false, "file_security", false), vo.getAfter());
        assertEquals(Boolean.FALSE, vo.getRestoreAvailable(), "恢复之后没有新的「全部关闭」，不该再有恢复点");
        verify(riskHandler, never()).provision(any());
    }

    @Test
    void 恢复_批次对不上就拒绝() {
        seedClosed();
        ModuleRestoreBo bo = new ModuleRestoreBo();
        bo.setBatchId("1900000000000000001");

        ServiceException ex = assertThrows(ServiceException.class, () -> service.restoreLast(bo, OP));

        assertTrue(ex.getMessage().contains("取代"), ex.getMessage());
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
    }

    @Test
    void 恢复_之后又改过就拒绝() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);
        ModulePresetBo close = new ModulePresetBo();
        close.setPreset("CLOSE_ALL");
        String batch = service.applyPreset(close, OP).getBatchId();
        // 关闭之后有人又开了风控、再关掉——状态看着和刚关闭时一样，但审计里多了动作
        service.switchModule(switchBo(ModuleKeys.RISK, "0", false, "开一下"), OP);
        service.switchModule(switchBo(ModuleKeys.RISK, "1", false, "又关掉"), OP);
        clearInvocations(moduleMapper);   // 只看下面这次恢复：拒绝了就不该写任何状态

        ModuleRestoreBo bo = new ModuleRestoreBo();
        bo.setBatchId(batch);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.restoreLast(bo, OP));

        assertTrue(ex.getMessage().contains("又改过模块"), ex.getMessage());
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
    }

    @Test
    void 恢复_已经有模块被重新打开就拒绝() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);
        ModulePresetBo close = new ModulePresetBo();
        close.setPreset("CLOSE_ALL");
        String batch = service.applyPreset(close, OP).getBatchId();
        // 状态被绕过开关直接改库打开（没有审计）：恢复不能替用户猜
        store.get(idOf(ModuleKeys.RISK)).setStatus("0");
        clearInvocations(profileHandler);
        int before = audits.size();

        ModuleRestoreBo bo = new ModuleRestoreBo();
        bo.setBatchId(batch);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.restoreLast(bo, OP));

        assertTrue(ex.getMessage().contains("不能一键恢复"), ex.getMessage());
        assertEquals(before, audits.size(), "拒绝了就不该有任何写入");
        verify(profileHandler, never()).provision(any());
    }

    @Test
    void 恢复点_没人动过才给() {
        seedClosed();
        assertNull(service.restorePoint(T), "从没「全部关闭」过");

        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);
        ModulePresetBo close = new ModulePresetBo();
        close.setPreset("CLOSE_ALL");
        service.applyPreset(close, OP);
        assertNotNull(service.restorePoint(T));
        assertNotNull(service.restorePoint(T).getClosedAt());
        assertEquals(List.of(ModuleKeys.PROFILE), service.restorePoint(T).getModules());

        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "之后又动了"), OP);
        assertNull(service.restorePoint(T), "之后动过就不再给恢复点");
    }

    @Test
    void 关闭计费_校验失败_拒绝且不写库也不做初始化() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "开计费"), OP);
        useBillingGuard();
        doThrow(new ServiceException("本单位尚未配置可用的模型钥匙，不能关闭计费模块", 409))
            .when(billingGuard).assertCanDisable(T);
        clearInvocations(moduleMapper, auditMapper, riskHandler, profileHandler);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.switchModule(switchBo(ModuleKeys.BILLING, "1", false, "关计费"), OP));

        assertEquals(409, ex.getCode().intValue());
        verify(billingGuard).assertCanDisable(T);
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
        verify(moduleMapper, never()).insertRow(any());
        verifyNoInteractions(auditMapper);
        assertEquals("0", store.get(idOf(ModuleKeys.BILLING)).getStatus(), "拒绝后计费仍保持开着");
        assertEquals(1, audits.size(), "只有准备阶段开计费的一条审计");
        verifyNoInteractions(riskHandler, profileHandler);
    }

    @Test
    void 关闭计费_校验通过_正常写状态与审计() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "开计费"), OP);
        useBillingGuard();
        int before = audits.size();

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.BILLING, "1", false, "关计费"), OP);

        verify(billingGuard).assertCanDisable(T);
        assertEquals(1, vo.getChanged().size());
        assertEquals(ModuleKeys.BILLING, vo.getChanged().get(0).getModuleKey());
        assertEquals("DISABLE", audits.get(before).getAction());
        assertEquals("1", store.get(idOf(ModuleKeys.BILLING)).getStatus());
        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.BILLING));
    }

    @Test
    void 关闭非计费模块_不触发计费关闭守卫() {
        seedClosed();
        useBillingGuard();
        doThrow(new ServiceException("不该触发", 409)).when(billingGuard).assertCanDisable(anyString());
        service.switchModule(switchBo(ModuleKeys.PROFILE, "0", false, "开画像"), OP);

        ModuleSwitchResultVo vo = service.switchModule(switchBo(ModuleKeys.PROFILE, "1", false, "关画像"), OP);

        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.PROFILE));
        verify(billingGuard, never()).assertCanDisable(anyString());
    }

    @Test
    void 套用组合_含关闭计费_校验失败拒绝_通过才落库() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "开计费"), OP);
        useBillingGuard();
        doThrow(new ServiceException("本单位尚未配置可用的模型钥匙，不能关闭计费模块", 409))
            .when(billingGuard).assertCanDisable(T);
        ModulePresetBo bo = new ModulePresetBo();
        bo.setPreset("CLOSE_ALL");
        int before = audits.size();
        clearInvocations(moduleMapper);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.applyPreset(bo, OP));

        assertEquals(409, ex.getCode().intValue());
        verify(billingGuard).assertCanDisable(T);
        verify(moduleMapper, never()).updateStatus(anyLong(), anyString(), any());
        verify(moduleMapper, never()).insertRow(any());
        assertEquals(before, audits.size(), "被拒的组合不写审计");
        assertEquals("0", store.get(idOf(ModuleKeys.BILLING)).getStatus());

        doNothing().when(billingGuard).assertCanDisable(T);
        ModuleSwitchResultVo vo = service.applyPreset(bo, OP);

        assertEquals(Boolean.FALSE, vo.getAfter().get(ModuleKeys.BILLING));
        assertEquals("1", store.get(idOf(ModuleKeys.BILLING)).getStatus());
    }

    @Test
    void 恢复全部关闭前组合_只打开计费不触发关闭守卫() {
        seedClosed();
        service.switchModule(switchBo(ModuleKeys.BILLING, "0", false, "开计费"), OP);
        useBillingGuard();
        ModulePresetBo close = new ModulePresetBo();
        close.setPreset("CLOSE_ALL");
        String closedBatch = service.applyPreset(close, OP).getBatchId();
        verify(billingGuard).assertCanDisable(T);
        clearInvocations(billingGuard);
        doThrow(new ServiceException("不该触发", 409)).when(billingGuard).assertCanDisable(anyString());

        ModuleRestoreBo restore = new ModuleRestoreBo();
        restore.setBatchId(closedBatch);
        ModuleSwitchResultVo vo = service.restoreLast(restore, OP);

        assertEquals(Boolean.TRUE, vo.getAfter().get(ModuleKeys.BILLING));
        assertEquals("0", store.get(idOf(ModuleKeys.BILLING)).getStatus());
        verify(billingGuard, never()).assertCanDisable(anyString());
    }

    // ------------------------------------------------------------------
    // 内存假件
    // ------------------------------------------------------------------

    private void useBillingGuard() {
        when(disableGuards.orderedStream()).thenAnswer(inv -> Stream.of(billingGuard));
        when(billingGuard.moduleKey()).thenReturn(ModuleKeys.BILLING);
    }

    private void seedClosed() {
        service = new ModuleSwitchService(moduleMapper, auditMapper, deploymentService, handlers, disableGuards);
        when(handlers.orderedStream()).thenAnswer(inv -> Stream.of(riskHandler, profileHandler));
        when(disableGuards.orderedStream()).thenAnswer(inv -> Stream.empty());
        when(riskHandler.moduleKey()).thenReturn(ModuleKeys.RISK);
        when(profileHandler.moduleKey()).thenReturn(ModuleKeys.PROFILE);
        when(moduleMapper.selectByTenantForUpdate(anyString())).thenAnswer(inv -> store.values().stream()
            .filter(r -> r.getTenantId().equals(inv.getArgument(0))).map(ModuleSwitchServiceTest::copy).toList());
        when(moduleMapper.updateStatus(anyLong(), anyString(), any())).thenAnswer(inv -> {
            SysModule row = store.get(inv.<Long>getArgument(0));
            row.setStatus(inv.getArgument(1));
            row.setVersion(row.getVersion() + 1);
            return 1;
        });
        when(moduleMapper.insertRow(any())).thenAnswer(inv -> {
            SysModule row = inv.getArgument(0);
            store.put(row.getId(), copy(row));
            return 1;
        });
        doAnswer(inv -> {
            audits.add(inv.getArgument(0));
            return 1;
        }).when(auditMapper).insertRow(any());
        when(moduleMapper.selectLastBatch(anyString(), anyString())).thenAnswer(inv -> audits.stream()
            .filter(a -> a.getTenantId().equals(inv.getArgument(0)) && a.getReason().equals(inv.getArgument(1)))
            .map(SysModuleAudit::getBatchId).reduce((first, second) -> second).orElse(null));
        when(moduleMapper.countChangesAfterBatch(anyString(), anyString())).thenAnswer(inv -> {
            List<SysModuleAudit> mine = audits.stream().filter(a -> a.getTenantId().equals(inv.getArgument(0))).toList();
            String batch = inv.getArgument(1);
            int last = -1;
            for (int i = mine.size() - 1; i >= 0; i--) {
                if (batch.equals(mine.get(i).getBatchId())) {
                    last = i;
                    break;
                }
            }
            return mine.stream().skip(last + 1L).filter(a -> !batch.equals(a.getBatchId())).count();
        });
        when(moduleMapper.selectOpenBeforeBatch(anyString(), anyString())).thenAnswer(inv -> audits.stream()
            .filter(a -> a.getTenantId().equals(inv.getArgument(0)) && inv.getArgument(1).equals(a.getBatchId()))
            .filter(a -> "0".equals(a.getBeforeStatus())).map(SysModuleAudit::getModuleKey).sorted().toList());
        when(moduleMapper.selectBatchTime(anyString(), anyString())).thenReturn(new Date());
        long id = 101L;
        for (String key : ModuleRegistry.moduleKeys()) {
            SysModule row = new SysModule();
            row.setId(id++);
            row.setTenantId(T);
            row.setModuleKey(key);
            row.setStatus("1");
            row.setVersion(3L);
            store.put(row.getId(), row);
        }
    }

    private static List<String> moduleKeysOf(List<SysModuleAudit> rows) {
        return rows.stream().map(SysModuleAudit::getModuleKey).toList();
    }

    private long idOf(String key) {
        return store.values().stream().filter(r -> key.equals(r.getModuleKey())).map(SysModule::getId).findFirst().orElseThrow();
    }

    private static SysModule copy(SysModule src) {
        SysModule out = new SysModule();
        out.setId(src.getId());
        out.setTenantId(src.getTenantId());
        out.setModuleKey(src.getModuleKey());
        out.setStatus(src.getStatus());
        out.setVersion(src.getVersion());
        return out;
    }

    private static ModuleSwitchBo switchBo(String key, String status, boolean cascade, String reason) {
        ModuleSwitchBo bo = new ModuleSwitchBo();
        bo.setModuleKey(key);
        bo.setStatus(status);
        bo.setCascade(cascade);
        bo.setReason(reason);
        return bo;
    }
}
