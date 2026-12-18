package com.smartdock.shared.module.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleProvisioningHandler;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.ModuleSwitchPlanner;
import com.smartdock.shared.module.domain.ModuleSwitchPlanner.Change;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.SysModuleAudit;
import com.smartdock.shared.module.domain.bo.ModulePresetBo;
import com.smartdock.shared.module.domain.bo.ModuleRestoreBo;
import com.smartdock.shared.module.domain.bo.ModuleSwitchBo;
import com.smartdock.shared.module.domain.vo.ModuleAuditVo;
import com.smartdock.shared.module.domain.vo.ModuleChangeVo;
import com.smartdock.shared.module.domain.vo.ModuleRestorePointVo;
import com.smartdock.shared.module.domain.vo.ModuleSwitchResultVo;
import com.smartdock.shared.module.mapper.SysModuleAuditMapper;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 业务模块开关的唯一写入口（拍板 §3.4.2）：值域、依赖闭包、幂等、版本号自增、审计都在这里，Controller 只做门卫。
 *
 * <p>并发口径：先拿该租户的事务级咨询锁，再读五行、算变更、写状态、写审计，提交才释放。
 * 「关画像」和「开任务」交错进来也会排队，最终不会出现「任务开、画像关」。</p>
 *
 * <p>审计与状态同事务：审计写不进去，整个开关回滚。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class ModuleSwitchService {

    /** 审计原因的系统固定值 */
    public static final String REASON_CLOSE_ALL = "close_all";
    public static final String REASON_RESTORE_LAST = "restore_last";
    public static final String REASON_PRESET_PREFIX = "apply_recommended:";

    private static final String OPEN = ModuleGateImpl.OPEN;
    private static final String CLOSED = ModuleGateImpl.CLOSED;
    private static final String ACTION_ENABLE = "ENABLE";
    private static final String ACTION_DISABLE = "DISABLE";

    private final SysModuleMapper moduleMapper;
    private final SysModuleAuditMapper auditMapper;
    private final DeploymentService deploymentService;
    private final ObjectProvider<ModuleProvisioningHandler> provisioningHandlers;
    /** 关闭模块前的跨模块校验钩子（如关闭计费前验可用模型钥匙）；抛异常回滚整个开关事务 */
    private final ObjectProvider<ModuleDisableGuard> disableGuards;

    /**
     * 谁在哪个租户里操作。
     *
     * @param userId   操作人（LoginHelper）
     * @param tenantId 租户（登录上下文；Org 平台管理员切租户后是动态租户）
     * @param ip       来源 IP
     */
    public record Operator(Long userId, String tenantId, String ip) {
    }

    /** 单个模块打开 / 关闭；状态本来就是这样时不写任何东西 */
    @Transactional(rollbackFor = Exception.class)
    public ModuleSwitchResultVo switchModule(ModuleSwitchBo bo, Operator operator) {
        deploymentService.assertCanManageModules(operator.userId());
        List<SysModule> rows = lockAndRead(operator.tenantId());
        List<Change> changes = ModuleSwitchPlanner.planSwitch(stateOf(rows), bo.getModuleKey(), bo.isOpen(), bo.isCascade());
        if (changes.isEmpty()) {
            return result(operator.tenantId(), stateOf(rows), List.of(), null);
        }
        assertCanDisable(operator.tenantId(), changes);
        String batchId = newBatchId();
        apply(operator, rows, changes, bo.getReason().trim(), batchId);
        return result(operator.tenantId(), stateAfter(rows, changes), changes, batchId);
    }

    /** 套用组合：MINIMAL（推荐组合：画像 + 任务）/ CLOSE_ALL（全部关闭，关之前开着的那组留底） */
    @Transactional(rollbackFor = Exception.class)
    public ModuleSwitchResultVo applyPreset(ModulePresetBo bo, Operator operator) {
        deploymentService.assertCanManageModules(operator.userId());
        List<SysModule> rows = lockAndRead(operator.tenantId());
        List<Change> changes = ModuleSwitchPlanner.planTarget(stateOf(rows), ModuleSwitchPlanner.presetTarget(bo.getPreset()));
        if (changes.isEmpty()) {
            return result(operator.tenantId(), stateOf(rows), List.of(), null);
        }
        boolean closeAll = ModuleSwitchPlanner.PRESET_CLOSE_ALL.equals(bo.getPreset());
        String reason = closeAll
            ? REASON_CLOSE_ALL
            : StringUtils.isNotBlank(bo.getReason()) ? bo.getReason().trim() : REASON_PRESET_PREFIX + bo.getPreset();
        assertCanDisable(operator.tenantId(), changes);
        String batchId = newBatchId();
        apply(operator, rows, changes, reason, batchId);
        return result(operator.tenantId(), stateAfter(rows, changes), changes, batchId);
    }

    /**
     * 恢复到最近一次「全部关闭」之前的那组。
     * 只有「全部关闭之后没人再动过」才作数；只要之后改过任何模块，就提示用户手动打开，不替用户猜。
     */
    @Transactional(rollbackFor = Exception.class)
    public ModuleSwitchResultVo restoreLast(ModuleRestoreBo bo, Operator operator) {
        deploymentService.assertCanManageModules(operator.userId());
        List<SysModule> rows = lockAndRead(operator.tenantId());
        String tenantId = operator.tenantId();
        String batchId = bo.getBatchId().trim();
        String last = moduleMapper.selectLastBatch(tenantId, REASON_CLOSE_ALL);
        if (last == null || !last.equals(batchId)) {
            throw new ServiceException("找不到这次「全部关闭」的记录，它已经被更晚的操作取代");
        }
        if (moduleMapper.countChangesAfterBatch(tenantId, batchId) > 0) {
            throw new ServiceException("全部关闭之后又改过模块，已经不是关闭前的那组了；请手动打开需要的模块");
        }
        Map<String, Boolean> current = stateOf(rows);
        if (current.values().stream().anyMatch(Boolean::booleanValue)) {
            throw new ServiceException("已经有模块被重新打开，不能一键恢复；请手动调整");
        }
        Map<String, Boolean> target = ModuleSwitchPlanner.allClosed();
        for (String key : moduleMapper.selectOpenBeforeBatch(tenantId, batchId)) {
            target.put(key, true);
        }
        List<Change> changes = ModuleSwitchPlanner.planTarget(current, target);
        assertCanDisable(tenantId, changes);
        String newBatch = newBatchId();
        apply(operator, rows, changes, REASON_RESTORE_LAST, newBatch);
        return result(tenantId, stateAfter(rows, changes), changes, newBatch);
    }

    /** 审计流水（只有能改开关的人能看） */
    public TableDataInfo<ModuleAuditVo> audit(Operator operator, String moduleKey, PageQuery pageQuery) {
        deploymentService.assertCanManageModules(operator.userId());
        // 审计流水只给翻页看：页大小封顶 100，防止 pageSize=999999 一次把全表拉出来
        pageQuery.setPageSize(Math.min(pageQuery.getPageSize() == null ? 10 : pageQuery.getPageSize(), 100));
        Page<ModuleAuditVo> page = moduleMapper.selectAuditPage(pageQuery.build(), operator.tenantId(), moduleKey);
        return TableDataInfo.build(page);
    }

    /** 当前可用的恢复点；不可用就返回 null */
    public ModuleRestorePointVo restorePoint(String tenantId) {
        String batchId = moduleMapper.selectLastBatch(tenantId, REASON_CLOSE_ALL);
        if (batchId == null || moduleMapper.countChangesAfterBatch(tenantId, batchId) > 0) {
            return null;
        }
        ModuleRestorePointVo vo = new ModuleRestorePointVo();
        vo.setBatchId(batchId);
        vo.setClosedAt(moduleMapper.selectBatchTime(tenantId, batchId));
        vo.setModules(moduleMapper.selectOpenBeforeBatch(tenantId, batchId));
        return vo;
    }

    private List<SysModule> lockAndRead(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("拿不到租户上下文，无法操作业务模块开关");
        }
        moduleMapper.lock("module:switch:" + tenantId);
        return moduleMapper.selectByTenantForUpdate(tenantId);
    }

    /**
     * 关闭模块前的跨模块校验（写库之前、同事务内）：任一模块从开切成关时，调用对应模块
     * 注册的 {@link ModuleDisableGuard}。校验失败抛异常，整个开关事务回滚，不留下半批状态。
     */
    private void assertCanDisable(String tenantId, List<Change> changes) {
        List<Change> disabling = changes.stream().filter(c -> !c.enable()).toList();
        if (disabling.isEmpty()) {
            return;
        }
        for (ModuleDisableGuard guard : disableGuards.orderedStream().toList()) {
            boolean matches = disabling.stream().anyMatch(c -> c.moduleKey().equals(guard.moduleKey()));
            if (matches) {
                guard.assertCanDisable(tenantId);
            }
        }
    }

    private void apply(Operator operator, List<SysModule> rows, List<Change> changes, String reason, String batchId) {
        Map<String, SysModule> byKey = rows.stream()
            .collect(Collectors.toMap(SysModule::getModuleKey, Function.identity(), (a, b) -> a));
        for (Change change : changes) {
            SysModule row = byKey.get(change.moduleKey());
            String after = change.enable() ? OPEN : CLOSED;
            String before = row == null ? CLOSED : row.getStatus();
            long version;
            if (row == null) {
                // 缺行 = 关；这次直接建一行并写成目标状态
                row = new SysModule();
                row.setId(IdWorker.getId());
                row.setTenantId(operator.tenantId());
                row.setModuleKey(change.moduleKey());
                row.setStatus(after);
                row.setVersion(0L);
                row.setUpdatedBy(operator.userId());
                moduleMapper.insertRow(row);
                version = 0L;
            } else {
                moduleMapper.updateStatus(row.getId(), after, operator.userId());
                version = row.getVersion() + 1;
                row.setStatus(after);
                row.setVersion(version);
            }
            SysModuleAudit audit = new SysModuleAudit();
            audit.setId(IdWorker.getId());
            audit.setTenantId(operator.tenantId());
            audit.setModuleKey(change.moduleKey());
            audit.setAction(change.enable() ? ACTION_ENABLE : ACTION_DISABLE);
            audit.setBeforeStatus(before);
            audit.setAfterStatus(after);
            audit.setVersion(version);
            audit.setBatchId(batchId);
            audit.setActorUserId(operator.userId());
            audit.setActorIp(operator.ip());
            audit.setReason(reason);
            auditMapper.insertRow(audit);
        }
        for (Change change : changes) {
            if (change.enable()) {
                provision(operator.tenantId(), change.moduleKey());
            }
        }
    }

    private void provision(String tenantId, String moduleKey) {
        for (ModuleProvisioningHandler handler : provisioningHandlers.orderedStream().toList()) {
            if (moduleKey.equals(handler.moduleKey())) {
                handler.provision(tenantId);
            }
        }
    }

    private ModuleSwitchResultVo result(String tenantId, Map<String, Boolean> after, List<Change> changes, String batchId) {
        Map<String, Boolean> ordered = new LinkedHashMap<>();
        ModuleRegistry.moduleKeys().forEach(key -> ordered.put(key, Boolean.TRUE.equals(after.get(key))));
        List<ModuleChangeVo> changed = new ArrayList<>();
        for (Change change : changes) {
            ModuleChangeVo vo = new ModuleChangeVo();
            vo.setModuleKey(change.moduleKey());
            vo.setLabel(ModuleRegistry.get(change.moduleKey()).label());
            vo.setBefore(change.enable() ? CLOSED : OPEN);
            vo.setAfter(change.enable() ? OPEN : CLOSED);
            changed.add(vo);
        }
        ModuleRestorePointVo point = restorePoint(tenantId);
        ModuleSwitchResultVo vo = new ModuleSwitchResultVo();
        vo.setChanged(changed);
        vo.setBatchId(batchId);
        vo.setAfter(ordered);
        vo.setRestorePoint(point);
        vo.setRestoreAvailable(point != null && !point.getModules().isEmpty());
        return vo;
    }

    private static Map<String, Boolean> stateOf(List<SysModule> rows) {
        Map<String, Boolean> state = new HashMap<>();
        for (SysModule row : rows) {
            state.put(row.getModuleKey(), row.isOpen());
        }
        return state;
    }

    private static Map<String, Boolean> stateAfter(List<SysModule> rows, List<Change> changes) {
        Map<String, Boolean> state = stateOf(rows);
        for (Change change : changes) {
            state.put(change.moduleKey(), change.enable());
        }
        return state;
    }

    private static String newBatchId() {
        return IdWorker.getIdStr();
    }
}
