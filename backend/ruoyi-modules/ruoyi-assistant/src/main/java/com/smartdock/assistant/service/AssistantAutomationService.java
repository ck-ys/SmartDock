package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.bo.AutomationBo;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.domain.vo.AutomationApproverVo;
import com.smartdock.assistant.domain.vo.AutomationBudgetPreviewVo;
import com.smartdock.assistant.domain.vo.AutomationRunVo;
import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.assistant.domain.vo.AutomationVo;
import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.helper.DataPermissionHelper;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 自动化业务层（2026-11-05 拍板 题3 甲/题4 乙/题5 甲/题6 甲/题8 甲）。
 *
 * <p>可见性：只看自己的自建项 + 本租户内置项（每日摘要）；每人 5 条上限（事务内咨询锁防并发超卖）。
 * 调度认领在 {@link #claimDue()}：行级锁 + SKIP LOCKED，先推进 next_run_at 再执行。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantAutomationService {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Q5（2026-12-27 对齐 ZCode）：内置卡换成平台通用的「每日工作摘要」，不再写任务 demo 的话 */
    private static final String BUILTIN_TITLE = "每日工作摘要";
    private static final String BUILTIN_PROMPT =
        "（系统内置）每天 08:00 把昨天的工作进展和今天要关注的重点汇总成一段摘要，推到通知和会话。";

    private final AutomationMapper automationMapper;
    private final AutomationRunMapper runMapper;
    /** 批 8B 红桥：租户助手配置经语义化桥面取用，legacy 类型不进门 */
    private final TenantConfigGateway tenantConfig;
    private final AutomationRunner runner;
    private final AutomationNotifier notifier;
    private final AutomationFailurePolicy failurePolicy;
    /** 计费批 Q8：子预算状态（本周已用/预算判定） */
    private final AutomationBudgetGuard budgetGuard;
    /** 计费批 Q8：审批人展示名 */
    private final ISysUserService userService;
    /** 计费批 Q9：运行导出「扣费来源」列 */
    private final AiCreditLedgerMapper creditLedgerMapper;
    private final TenantWalletLedgerMapper walletLedgerMapper;
    /** 平台转向 B2：自动化引用了已关模块 → 暂停一次，不按失败计数 */
    private final AutomationModuleGuard moduleGuard;
    /** Q4-1：租户计费开关（只读下发 billingEnabled，不改预算判定） */
    private final BillingGate billingGate;
    /** Q20-1：租户停用/到期时暂停认领、立即运行与审批执行 */
    private final TenantAvailabilityGate availabilityGate;

    // ---------------------------------------------------------------- 查询

    public List<AutomationVo> list(String tenantId, Long userId, String filter, boolean canManageBuiltin) {
        ensureBuiltin(tenantId);
        List<Automation> rows = automationMapper.selectVisible(tenantId, userId, normalizeFilter(filter));
        List<AutomationVo> out = new ArrayList<>(rows.size());
        for (Automation row : rows) {
            out.add(toVo(row, canManageBuiltin));
        }
        return out;
    }

    public AutomationVo detail(String tenantId, Long userId, Long id, boolean canManageBuiltin) {
        return toVo(requireVisible(tenantId, userId, id), canManageBuiltin);
    }

    /** 定时任务模板列表（Q5 2026-12-27 对齐 ZCode）：平台通用四项，不依赖业务模块，全部可用 */
    public List<AutomationTemplateVo> listTemplates() {
        return AutomationTemplateCatalog.list();
    }

    /**
     * 计费运营闭环 Q1（2026-12-13）：试运行只读预估。
     *
     * <p>复用 {@link AutomationBudgetGuard#state} 的口径（最近一次成功运行估本次 +
     * 本周已用），只返回预估，不写库、不扣费、不调用模型。首次运行没有历史只估 0。</p>
     */
    public AutomationBudgetPreviewVo previewBudget(String tenantId, Long userId, Long id) {
        Automation a = requireVisible(tenantId, userId, id);
        Long lastRunId = runMapper.lastSuccessRunId(tenantId, a.getId());
        AutomationBudgetGuard.State state = budgetGuard.state(tenantId, a);
        // 无预算时 state() 走快返回（used/estimate 都是 0）；试运行弹窗仍要显示真实消耗，
        // 否则有成功历史的行会写成「最近一次成功运行（约 0 积分）」（2026-12-13 自审）。
        if (state.weeklyBudget() <= 0 && state.perRunBudget() <= 0) {
            state = new AutomationBudgetGuard.State(0, 0,
                budgetGuard.weeklyUsed(tenantId, a.getId()),
                lastRunId == null ? 0 : budgetGuard.estimateOfRun(tenantId, lastRunId));
        }
        return previewOf(a, state, lastRunId, billingGate.isOpen(tenantId));
    }

    /** 纯函数：预算状态 → 试运行预估 VO（单测直接打这里，不连库） */
    static AutomationBudgetPreviewVo previewOf(Automation a, AutomationBudgetGuard.State s, Long lastRunId) {
        return previewOf(a, s, lastRunId, true);
    }

    /** 纯函数重载：调用方传入租户计费开关真实值 */
    static AutomationBudgetPreviewVo previewOf(Automation a, AutomationBudgetGuard.State s, Long lastRunId,
                                               boolean billingEnabled) {
        AutomationBudgetPreviewVo vo = new AutomationBudgetPreviewVo();
        vo.setBillingEnabled(billingEnabled);
        vo.setAutomationId(a.getId());
        vo.setTitle(a.getTitle());
        vo.setBasedOnRunId(lastRunId);
        vo.setHasHistory(lastRunId != null);
        vo.setEstimatedCredits(s.estimatedCredits());
        vo.setWeeklyUsed(s.usedCredits());
        vo.setWeeklyBudget(s.weeklyBudget());
        vo.setPerRunBudget(s.perRunBudget());
        vo.setOverWeekly(s.overWeekly());
        vo.setOverPerRun(s.overPerRun());
        boolean overBudget = s.overBudget();
        boolean hasApprover = a.getApproverUserId() != null;
        vo.setWouldBlock(overBudget);
        // Q1 板三态：预算内 / 会转审批 / 会被拦——超预算时是否有人可批，结论不同
        vo.setApprovalRequired(overBudget && hasApprover);
        if (s.weeklyBudget() <= 0 && s.perRunBudget() <= 0) {
            vo.setReasonText("没有设置预算，不会因预算转审批；实际扣费以流水为准。");
        } else if (overBudget) {
            vo.setReasonText((hasApprover
                ? "会转审批（已指定审批人）："
                : "会被直接拦截（未指定审批人）：")
                + s.reasonText()
                + (hasApprover ? "" : " 请先指定审批人，或调高预算。"));
        } else if (lastRunId == null) {
            vo.setReasonText("没有历史运行，先按 0 积分估；跑完第一次后预估会更准。");
        } else {
            vo.setReasonText("预算内：本周已用 " + s.usedCredits() + " + 本次估 "
                + s.estimatedCredits() + " 积分，未超过预算。");
        }
        return vo;
    }

    /**
     * 未来 5 次预览（新建/编辑页日程卡；不落库）。编辑时带 {@code id}：调度没改就沿用它原来的锚点日，
     * 这样预览和保存后算出来的「下次」一致（Q5 天 / 周 / 月 / 年按锚点数节奏）。
     */
    public List<String> preview(String tenantId, Long userId, Long id, String scheduleType, Integer scheduleInterval,
                                String scheduleTime, String weekdays) {
        try {
            AutomationSchedule.validate(scheduleType, scheduleTime, weekdays, scheduleInterval);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(e.getMessage(), 400);
        }
        LocalDateTime now = now();
        LocalDate anchor = now.toLocalDate();
        if (id != null && AutomationSchedule.needsAnchor(scheduleType)) {
            Automation a = requireOwn(tenantId, userId, id);
            if (a.getScheduleAnchorDate() != null
                && sameSchedule(a, scheduleType, scheduleInterval, scheduleTime, weekdays)) {
                anchor = a.getScheduleAnchorDate();
            }
        }
        List<String> out = new ArrayList<>();
        for (LocalDateTime t : AutomationSchedule.preview(now, scheduleType, scheduleTime, weekdays,
            scheduleInterval, anchor, 5)) {
            out.add(t.format(MINUTE));
        }
        return out;
    }

    public List<AutomationRunVo> runs(String tenantId, Long userId, Long id, int limit) {
        Automation a = requireVisible(tenantId, userId, id);
        int safe = Math.min(Math.max(1, limit), 50);
        return runMapper.selectByAutomation(tenantId, a.getId(), safe).stream()
            .map(r -> toRunVo(r, a.getTitle())).toList();
    }

    public List<AutomationRunVo> recentRuns(String tenantId, Long userId, int limit) {
        int safe = Math.min(Math.max(1, limit), 30);
        return runMapper.selectRecent(tenantId, userId, safe).stream()
            .map(r -> toRunVo(r, r.getAutomationTitle())).toList();
    }

    // ---------------------------------------------------------------- 写

    @Transactional(rollbackFor = Exception.class)
    public AutomationVo create(String tenantId, Long userId, AutomationBo bo) {
        validateBo(bo);
        automationMapper.lockUserSlot(tenantId, userId);
        int count = automationMapper.countOwn(tenantId, userId);
        if (count >= AutomationSchedule.MAX_PER_USER) {
            throw new ServiceException("每人最多 " + AutomationSchedule.MAX_PER_USER
                + " 条自动化，先删掉一条再建", 400);
        }
        Automation a = new Automation();
        a.setId(IdWorker.getId());
        a.setTenantId(tenantId);
        a.setUserId(userId);
        a.setTitle(bo.getTitle().trim());
        a.setPrompt(bo.getPrompt().trim());
        a.setScheduleType(bo.getScheduleType());
        a.setScheduleInterval(intervalOf(bo));
        a.setScheduleAnchorDate(AutomationSchedule.needsAnchor(bo.getScheduleType()) ? now().toLocalDate() : null);
        a.setScheduleTime(bo.getScheduleTime());
        a.setWeekdays(AutomationSchedule.needsWeekdays(bo.getScheduleType())
            ? joinDays(bo.getWeekdays()) : null);
        a.setMcpServers(sanitizeMcpServers(bo.getMcpServers()));
        applyBudget(a, bo);
        a.setTimeZone("Asia/Shanghai");
        a.setEnabled("1");
        a.setBuiltin("0");
        a.setNextRunAt(nextOf(a, now()));
        a.setCreateBy(userId);
        automationMapper.insertOne(a);
        return toVo(a, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public AutomationVo update(String tenantId, Long userId, Long id, AutomationBo bo) {
        validateBo(bo);
        Automation a = requireOwn(tenantId, userId, id);
        boolean scheduleChanged = !sameSchedule(a, bo.getScheduleType(), bo.getScheduleInterval(),
            bo.getScheduleTime(), bo.getWeekdays());
        a.setTitle(bo.getTitle().trim());
        a.setPrompt(bo.getPrompt().trim());
        a.setScheduleType(bo.getScheduleType());
        a.setScheduleInterval(intervalOf(bo));
        // Q5：改了调度才把节奏锚点换成今天；没改就沿用原来的（预览同口径，见 preview）
        if (AutomationSchedule.needsAnchor(a.getScheduleType())) {
            if (scheduleChanged || a.getScheduleAnchorDate() == null) {
                a.setScheduleAnchorDate(now().toLocalDate());
            }
        } else {
            a.setScheduleAnchorDate(null);
        }
        a.setScheduleTime(bo.getScheduleTime());
        a.setWeekdays(AutomationSchedule.needsWeekdays(bo.getScheduleType())
            ? joinDays(bo.getWeekdays()) : null);
        a.setMcpServers(sanitizeMcpServers(bo.getMcpServers()));
        applyBudget(a, bo);
        a.setNextRunAt("1".equals(a.getEnabled()) ? nextOf(a, now()) : null);
        a.setUpdateBy(userId);
        if (automationMapper.updateOwn(a) == 0) {
            throw new ServiceException("自动化不存在或无权修改", 404);
        }
        return toVo(automationMapper.selectOne(tenantId, id), false);
    }

    public void delete(String tenantId, Long userId, Long id) {
        requireOwn(tenantId, userId, id);
        if (automationMapper.softDeleteOwn(tenantId, userId, id) == 0) {
            throw new ServiceException("自动化不存在或无权删除", 404);
        }
    }

    public AutomationVo toggle(String tenantId, Long userId, Long id, boolean enabled) {
        Automation a = requireOwn(tenantId, userId, id);
        if (enabled) {
            availabilityGate.assertAvailable(tenantId);
            if (a.getPauseReason() != null && a.getPauseReason().startsWith("TENANT_")) {
                throw new ServiceException("租户级暂停需由租户负责人确认恢复", 403);
            }
        }
        LocalDateTime next = enabled ? nextOf(a, now()) : null;
        if (automationMapper.toggleOwn(tenantId, userId, id, enabled ? "1" : "0", next) == 0) {
            throw new ServiceException("自动化不存在或无权操作", 404);
        }
        return toVo(automationMapper.selectOne(tenantId, id), false);
    }

    /** 内置项开关（题8 甲）：写租户配置 digest_enabled，卡片状态以配置为准 */
    public AutomationVo toggleBuiltin(String tenantId, Long userId, boolean enabled, boolean canManage) {
        if (!canManage) {
            throw new ServiceException("内置项由管理员开关", 403);
        }
        Automation builtin = ensureBuiltin(tenantId);
        // 批 8B：raw→new→update 舞步整体搬进红桥 setDigestEnabled（无行先落一行默认配置再改）
        tenantConfig.setDigestEnabled(tenantId, enabled);
        automationMapper.toggleBuiltin(tenantId, userId, builtin.getId(), enabled ? "1" : "0");
        return toVo(automationMapper.selectOne(tenantId, builtin.getId()), true);
    }

    /** 立即运行一次（题6 甲：失败不自动重试，手动重跑走这里） */
    public Long runNow(String tenantId, Long userId, Long id) {
        Automation a = requireOwn(tenantId, userId, id);
        availabilityGate.assertAvailable(tenantId);
        if (a.getPauseReason() != null) {
            throw new ServiceException("自动化已暂停，请确认恢复后再运行", 400);
        }
        if (runMapper.countRunning(tenantId, a.getId()) > 0) {
            throw new ServiceException("这条自动化正在运行，稍等它跑完", 409);
        }
        // 平台转向 B2：引用了已关模块的自动化不许手动硬跑（执行面会把工具全拒掉，跑了也是白烧钱）。
        // 还没被扫描器标暂停的，这里顺手标上并通知一次；模块已恢复但扫描还没轮到的，清暂停继续。
        String closedModule = moduleGuard.firstClosedModule(tenantId, a.getUsedModules());
        if (closedModule != null) {
            if (!closedModule.equals(a.getPausedByModule())) {
                LocalDateTime next = nextOf(a, now());
                if (automationMapper.markPaused(tenantId, a.getId(), closedModule, next) > 0) {
                    notifier.modulePaused(a, closedModule);
                }
            }
            throw new ServiceException(AutomationModuleGuard.pausedMessage(closedModule), 400);
        }
        if (a.getPausedByModule() != null) {
            automationMapper.clearPaused(tenantId, a.getId(), nextOf(a, now()));
            notifier.moduleResumed(a, a.getPausedByModule());
        }
        LocalDateTime now = now();
        AutomationRun run = newRun(a, "MANUAL", now, now);
        if (runMapper.insertIgnore(run) == 0) {
            throw new ServiceException("这条自动化正在运行，稍等它跑完", 409);
        }
        automationMapper.markRun(tenantId, a.getId(), "RUNNING", run.getId(), now);
        if (!runner.submit(tenantId, run.getId())) {
            // 队列满已在 submit 里收口成失败（不计入连续失败）；这里如实告诉用户没排上
            throw new ServiceException("系统繁忙：自动化排队已满，稍后再点一次", 409);
        }
        return run.getId();
    }

    // ---------------------------------------------------------------- 计费批 Q8：超预算审批

    /**
     * 计费批 Q8：审批人候选（本租户可用的同事，最多 20 个，按姓名关键字）。
     * 只回 id/昵称/账号，不暴露手机号邮箱；租户隔离由 SysUser 表自身拦截器保证。
     */
    public List<AutomationApproverVo> approvers(String keyword) {
        String kw = keyword == null ? null : keyword.trim();
        // 界面显示昵称、账号也可能被输入：两路各查一次再按 userId 去重（SysUserBo 的用户名/昵称
        // 谓词是 AND，单设两值会把「李四 + user002」拼成查不到；分开查才等价于 OR）
        Map<Long, AutomationApproverVo> found = new LinkedHashMap<>();
        if (kw == null || kw.isEmpty()) {
            collectApprovers(found, new SysUserBo());
        } else {
            SysUserBo byAccount = new SysUserBo();
            byAccount.setUserName(kw);
            collectApprovers(found, byAccount);
            if (found.size() < 20) {
                SysUserBo byNick = new SysUserBo();
                byNick.setNickName(kw);
                collectApprovers(found, byNick);
            }
        }
        return found.values().stream().limit(20).toList();
    }

    private void collectApprovers(Map<Long, AutomationApproverVo> out, SysUserBo bo) {
        // 审批人候选是本租户同事，不该被「仅本人/本部门」数据权限裁掉：普通成员按数据权限
        // 只能查到 create_by=自己 的人，候选列表会永远为空。只忽略数据权限，租户插件仍生效。
        List<SysUserVo> rows = DataPermissionHelper.ignore(
            () -> userService.selectPageUserList(bo, new PageQuery(20, 1)).getRows());
        for (SysUserVo u : rows) {
            out.putIfAbsent(u.getUserId(), new AutomationApproverVo(u.getUserId(),
                u.getNickName() == null || u.getNickName().isBlank() ? u.getUserName() : u.getNickName(),
                u.getUserName()));
        }
    }

    /** 待我审批的运行（指定审批人；管理员看全部——审批人不在时的兜底） */
    public List<AutomationRunVo> pendingApprovals(String tenantId, Long userId, boolean admin) {
        return runMapper.selectPending(tenantId, userId, admin).stream()
            .map(r -> toRunVo(r, r.getAutomationTitle())).toList();
    }

    /** 审批通过：PENDING_APPROVAL → RUNNING 并重新提交执行（这一次跳过预算闸） */
    public AutomationRunVo approve(String tenantId, Long userId, Long runId, String note, boolean admin) {
        availabilityGate.assertAvailable(tenantId);
        AutomationRun run = requirePending(tenantId, runId);
        Automation a = automationMapper.selectOne(tenantId, run.getAutomationId());
        if (a == null) {
            throw new ServiceException("自动化不存在", 404);
        }
        // Q20-1：生命周期暂停中的自动化不能审批放行（待办审批转人工≠暂停失效）
        if (a.getPauseReason() != null) {
            throw new ServiceException("自动化已暂停，请确认恢复后再审批", 400);
        }
        assertApprover(a, userId, admin);
        // approve SQL 会把 error_message 清零；先把「为什么转审批」的原原因抓在手里，
        // 队列满回退时才能还原给审批人（否则 revertPending 的 COALESCE 永远拿到空值）。
        String priorReason = run.getErrorMessage();
        try {
            if (runMapper.approve(tenantId, runId, userId, trimNote(note)) == 0) {
                throw new ServiceException("这条运行已被处理，刷新看看", 409);
            }
        } catch (DuplicateKeyException runningConflict) {
            // dspro P2-2 兜底：并发窗口里仍有另一条 RUNNING（部分唯一索引冲突），
            // 不能让审批人看到 500——UPDATE 未成功（pending 行保持原状），给可重试话术
            throw new ServiceException("这条自动化还有一次运行在跑，等它结束后再审批", 409);
        }
        automationMapper.markRun(tenantId, a.getId(), "RUNNING", runId, now());
        // 计费运营闭环 Q3：提交成功才发「审批通过」；队列满不落 FAILED、不发矛盾通知，
        // 退回待审批并清审批字段，审批人稍后重新点通过即可。
        if (!runner.submit(tenantId, runId, false)) {
            // 接口 409 与站内通知同一句话；落库原因优先保留原超预算原因，空才写排队提示
            // （2026-12-13 二轮多审 P2：approve 先清空 error_message，导致保留分支不可达）
            String queueFullMsg = "排队已满，这次审批已退回待审批；稍后重新点通过即可";
            int reverted = runMapper.revertPending(tenantId, runId,
                priorReason != null && !priorReason.isBlank() ? priorReason : queueFullMsg);
            if (reverted > 0) {
                automationMapper.markRun(tenantId, a.getId(), "PENDING_APPROVAL", runId, now());
                notifier.approvalReverted(a, runId, queueFullMsg);
                throw new ServiceException(queueFullMsg, 409);
            }
            // 极端竞态：别的操作（取消/清理）已把状态改走，回退更新不到行；
            // 此刻不能说「已退回待审批」，给可刷新的实话（2026-12-13 多审移交项）。
            throw new ServiceException("排队已满，但这条运行状态已被其他操作改变；请刷新后确认", 409);
        }
        notifier.approvalDecided(a, runId, true, note);
        return toRunVo(runMapper.selectOne(tenantId, runId), a.getTitle());
    }

    /** 审批驳回：PENDING_APPROVAL → REJECTED（这次不执行） */
    public AutomationRunVo reject(String tenantId, Long userId, Long runId, String note, boolean admin) {
        AutomationRun run = requirePending(tenantId, runId);
        Automation a = automationMapper.selectOne(tenantId, run.getAutomationId());
        if (a == null) {
            throw new ServiceException("自动化不存在", 404);
        }
        assertApprover(a, userId, admin);
        if (runMapper.reject(tenantId, runId, userId, trimNote(note)) == 0) {
            throw new ServiceException("这条运行已被处理，刷新看看", 409);
        }
        automationMapper.markRun(tenantId, a.getId(), "REJECTED", runId, now());
        notifier.approvalDecided(a, runId, false, note);
        return toRunVo(runMapper.selectOne(tenantId, runId), a.getTitle());
    }

    // ---------------------------------------------------------------- 计费批 Q9：运行记录导出

    /** 导出某条自动化的运行记录 CSV（最多 5,000 行；带扣费来源与审批列） */
    public byte[] exportRunsCsv(String tenantId, Long userId, Long id, String status) {
        Automation a = requireVisible(tenantId, userId, id);
        List<AutomationRun> rows = runMapper.selectForExport(tenantId, a.getId(),
            normalizeRunStatus(status), 5001);
        if (rows.size() > 5000) {
            throw new ServiceException("超过 5,000 行，请按状态筛选或分批导出", 400);
        }
        List<Long> runIds = rows.stream().map(AutomationRun::getId).toList();
        Map<Long, Long> creditsByRun = new LinkedHashMap<>();
        Map<Long, BigDecimal> walletByRun = new LinkedHashMap<>();
        if (!runIds.isEmpty()) {
            for (Map<String, Object> m : creditLedgerMapper.sumGroupedByRunIds(tenantId, runIds)) {
                creditsByRun.put(asLong(m.get("runId")), asLong(m.get("credits")));
            }
            for (Map<String, Object> m : walletLedgerMapper.sumOutGroupedByRunIds(tenantId, runIds)) {
                walletByRun.put(asLong(m.get("runId")), asDecimal(m.get("amount")));
            }
        }
        StringBuilder sb = new StringBuilder(rows.size() * 160 + 256);
        sb.append('\uFEFF');
        sb.append("运行ID,自动化,触发方式,状态,计划时间,开始时间,结束时间,耗时毫秒,扣费来源,套餐积分,钱包金额(元),审批人ID,审批意见,结果摘要,错误信息\r\n");
        for (AutomationRun r : rows) {
            long credits = creditsByRun.getOrDefault(r.getId(), 0L);
            BigDecimal wallet = walletByRun.getOrDefault(r.getId(), BigDecimal.ZERO);
            String source = credits > 0 && wallet.signum() > 0 ? "套餐+钱包"
                : credits > 0 ? "套餐" : wallet.signum() > 0 ? "钱包" : "无";
            sb.append(csv(r.getId())).append(',')
                .append(csv(a.getTitle())).append(',')
                .append(csv(triggerText(r.getTriggerType()))).append(',')
                .append(csv(r.getStatus())).append(',')
                .append(csv(r.getScheduledFor())).append(',')
                .append(csv(r.getStartedAt())).append(',')
                .append(csv(r.getFinishedAt())).append(',')
                .append(csv(r.getDurationMs())).append(',')
                .append(csv(source)).append(',')
                .append(credits).append(',')
                .append(wallet.setScale(4, java.math.RoundingMode.HALF_UP).toPlainString()).append(',')
                .append(csv(r.getApprovedBy())).append(',')
                .append(csv(r.getApprovalNote())).append(',')
                .append(csv(r.getResultSummary())).append(',')
                .append(csv(r.getErrorMessage())).append("\r\n");
        }
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String triggerText(String trigger) {
        if ("MANUAL".equals(trigger)) {
            return "手动";
        }
        if ("SCHEDULE".equals(trigger)) {
            return "定时";
        }
        return trigger == null ? "" : trigger;
    }

    /** 导出状态白名单（null/未知=不筛） */
    private static String normalizeRunStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String s = status.trim().toUpperCase();
        return switch (s) {
            case "SUCCESS", "FAILED", "RUNNING", "PENDING_APPROVAL", "REJECTED", "MISSED" -> s;
            default -> null;
        };
    }

    private static long asLong(Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static BigDecimal asDecimal(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal b) {
            return b;
        }
        if (v instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        try {
            return new BigDecimal(String.valueOf(v));
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    /** CSV 转义：逗号/引号/换行加引号；以 =+-@ 或 Tab/CR 开头的值前缀单引号防表格公式注入
     *  （OWASP CSV Injection 的六类危险首字符；只加引号挡不住公式求值，必须加前缀） */
    static String csv(Object value) {
        if (value == null) {
            return "";
        }
        String s = String.valueOf(value);
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private AutomationRun requirePending(String tenantId, Long runId) {
        AutomationRun run = runMapper.selectOne(tenantId, runId);
        if (run == null) {
            throw new ServiceException("运行记录不存在", 404);
        }
        if (!"PENDING_APPROVAL".equals(run.getStatus())) {
            throw new ServiceException("这条运行不在待审批状态，刷新看看", 409);
        }
        return run;
    }

    private void assertApprover(Automation a, Long userId, boolean admin) {
        if (admin) {
            return;
        }
        if (a.getApproverUserId() == null || !a.getApproverUserId().equals(userId)) {
            throw new ServiceException("只有指定审批人或管理员能处理这条", 403);
        }
    }

    private static String trimNote(String note) {
        if (note == null) {
            return null;
        }
        String s = note.trim();
        return s.isEmpty() ? null : (s.length() > 200 ? s.substring(0, 200) : s);
    }

    // ---------------------------------------------------------------- 调度

    /**
     * 内置每日摘要跑完记一行运行记录（题8 甲：卡片「最近运行」有据可查）。
     * 摘要本身仍由 {@code AssistantDailyDigestJob} 08:00 推送，这里只记账。
     */
    public void recordBuiltinRun(String tenantId, LocalDateTime scheduledFor, String summary) {
        Automation builtin = ensureBuiltin(tenantId);
        AutomationRun run = newRun(builtin, "SCHEDULE", scheduledFor, scheduledFor);
        run.setUserId(0L);
        run.setThreadId(null);
        if (runMapper.insertIgnore(run) == 0) {
            return;
        }
        runMapper.finish(tenantId, run.getId(), "SUCCESS", summary, null, 0, null, null);
        automationMapper.markRun(tenantId, builtin.getId(), "SUCCESS", run.getId(), scheduledFor);
    }

    /** 到期任务认领结果（事务提交后由 job 逐个提交执行） */
    public record Claimed(String tenantId, Long runId) {
    }

    /**
     * 认领到期的自建自动化：SKIP LOCKED 取行 → 推进 next_run_at → 落 RUNNING 运行记录。
     * 超过 6h 补跑窗口的记 MISSED（不执行），并把下次直接推到未来，避免积压补跑。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<Claimed> claimDue() {
        LocalDateTime now = now();
        List<Automation> due = automationMapper.claimDue(now, 50);
        List<Claimed> out = new ArrayList<>();
        for (Automation a : due) {
            if (!availabilityGate.isAvailable(a.getTenantId())) {
                automationMapper.pauseOne(a.getTenantId(), a.getId(), "TENANT_UNAVAILABLE");
                log.info("[Automation] 租户不可用，自动化 {} 暂停（不计失败、不发通知）", a.getId());
                continue;
            }
            LocalDateTime slot = a.getNextRunAt();
            LocalDateTime base = slot.isBefore(now.minus(AutomationSchedule.CATCH_UP_WINDOW)) ? now : slot;
            LocalDateTime next = nextOf(a, base);
            // 平台转向 B2（门禁 #26）：引用了已关模块 → 暂停一次，不执行、不计失败、不生成失败记录。
            // markPaused 条件更新返回 1 才通知——同一次暂停在多实例/多轮扫描里只发一条。
            String closedModule = moduleGuard.firstClosedModule(a.getTenantId(), a.getUsedModules());
            if (closedModule != null) {
                if (automationMapper.markPaused(a.getTenantId(), a.getId(), closedModule, next) > 0) {
                    notifier.modulePaused(a, closedModule);
                    log.info("[Automation] 模块 {} 已关闭，自动化 {} 暂停（不计失败）",
                        closedModule, a.getId());
                } else {
                    automationMapper.advanceNextRun(a.getTenantId(), a.getId(), next);
                }
                continue;
            }
            automationMapper.advanceNextRun(a.getTenantId(), a.getId(), next);

            boolean tooLate = slot.plus(AutomationSchedule.CATCH_UP_WINDOW).isBefore(now);
            if (tooLate) {
                AutomationRun missed = newRun(a, "SCHEDULE", slot, null);
                missed.setStatus("MISSED");
                missed.setThreadId(null);
                if (runMapper.insertIgnore(missed) > 0) {
                    runMapper.finishMissed(missed.getId());
                    automationMapper.markRun(a.getTenantId(), a.getId(), "MISSED", missed.getId(), slot);
                    log.info("[Automation] 错过补跑窗口 automation={} slot={}", a.getId(), slot);
                }
                continue;
            }
            AutomationRun run = newRun(a, "SCHEDULE", slot, now);
            if (runMapper.insertIgnore(run) > 0) {
                automationMapper.markRun(a.getTenantId(), a.getId(), "RUNNING", run.getId(), now);
                out.add(new Claimed(a.getTenantId(), run.getId()));
            }
        }
        return out;
    }

    /**
     * 模块恢复轮询（平台转向 B2）：每轮扫描把仍暂停的自建项再判一次，引用的模块全开了 →
     * 清空 paused_by_module、按原开关重算下次、通知 owner 一次。{@code enabled} 保持用户原设置。
     *
     * @return 本轮恢复条数
     */
    public int resumeModules() {
        int resumed = 0;
        for (Automation a : automationMapper.selectPaused()) {
            if (moduleGuard.firstClosedModule(a.getTenantId(), a.getUsedModules()) != null) {
                continue;
            }
            LocalDateTime next = nextOf(a, now());
            if (automationMapper.clearPaused(a.getTenantId(), a.getId(), next) > 0) {
                notifier.moduleResumed(a, a.getPausedByModule());
                resumed++;
                log.info("[Automation] 模块已恢复，自动化 {} 恢复排程", a.getId());
            }
        }
        return resumed;
    }

    /** 悬挂 RUNNING 收口：进程崩溃/超时，超过 15 分钟未结束记 FAILED 并计失败次数 */
    public int sweepStale() {
        LocalDateTime now = now();
        LocalDateTime before = now.minus(AutomationSchedule.RUN_TIMEOUT);
        int swept = 0;
        for (AutomationRun run : runMapper.selectStale(before)) {
            if (runMapper.failStale(run.getId(), now,
                "运行超时（超过 15 分钟未结束，可能服务重启过）") == 0) {
                continue;
            }
            swept++;
            LocalDateTime at = run.getScheduledFor() == null ? now : run.getScheduledFor();
            automationMapper.markRun(run.getTenantId(), run.getAutomationId(), "FAILED", run.getId(), at);
            int failures = failurePolicy.record(run.getTenantId(), run.getAutomationId());
            // 收口也要发通知：否则「服务重启丢的那次」用户完全无感（题5 甲承诺结果一定进通知）
            Automation automation = automationMapper.selectOne(run.getTenantId(), run.getAutomationId());
            if (automation != null && !"1".equals(automation.getDelFlag())) {
                notifier.failure(automation, run.getId(),
                    "运行超时（超过 15 分钟未结束，可能服务重启过）",
                    failures >= AutomationSchedule.FAILURE_LIMIT);
            }
        }
        return swept;
    }

    // ---------------------------------------------------------------- 内部

    private Automation ensureBuiltin(String tenantId) {
        Automation exists = automationMapper.selectBuiltin(tenantId);
        if (exists != null) {
            // Q5（2026-12-27）：存量内置行还留着旧「每日未交摘要」文案时回写为平台通用文案
            if (!BUILTIN_TITLE.equals(exists.getTitle()) || !BUILTIN_PROMPT.equals(exists.getPrompt())) {
                automationMapper.updateBuiltinCopy(tenantId, BUILTIN_TITLE, BUILTIN_PROMPT);
                exists.setTitle(BUILTIN_TITLE);
                exists.setPrompt(BUILTIN_PROMPT);
            }
            return exists;
        }
        Automation a = new Automation();
        a.setId(IdWorker.getId());
        a.setTenantId(tenantId);
        a.setUserId(0L);
        a.setTitle(BUILTIN_TITLE);
        a.setPrompt(BUILTIN_PROMPT);
        a.setScheduleType(AutomationSchedule.BUILTIN);
        a.setTimeZone("Asia/Shanghai");
        a.setEnabled(tenantConfig.digestEnabled(tenantId) ? "1" : "0");
        automationMapper.insertBuiltinIgnore(a);
        return automationMapper.selectBuiltin(tenantId);
    }

    private Automation requireVisible(String tenantId, Long userId, Long id) {
        Automation a = automationMapper.selectOne(tenantId, id);
        if (a == null) {
            throw new ServiceException("自动化不存在", 404);
        }
        boolean builtin = "1".equals(a.getBuiltin());
        if (!builtin && !userId.equals(a.getUserId())) {
            throw new ServiceException("自动化不存在或无权查看", 403);
        }
        return a;
    }

    private Automation requireOwn(String tenantId, Long userId, Long id) {
        Automation a = requireVisible(tenantId, userId, id);
        if ("1".equals(a.getBuiltin())) {
            throw new ServiceException("内置项只能开关，不能编辑或删除", 400);
        }
        return a;
    }

    /**
     * 计费批 Q8：预算与审批人。预算 null/0=不限；审批人必须在本租户且账号可用；
     * 设了审批人却没设任何预算=无效配置，直接拒绝（否则审批永远不会被触发）。
     */
    private void applyBudget(Automation a, AutomationBo bo) {
        Integer weekly = normalizeBudget(bo.getBudgetWeeklyCredits(), "每周预算");
        Integer perRun = normalizeBudget(bo.getBudgetPerRunCredits(), "单次预算");
        Long approverId = bo.getApproverUserId();
        if (approverId != null) {
            if (weekly == null && perRun == null) {
                throw new ServiceException("设了审批人，就要至少设一个预算（每周 / 单次）", 400);
            }
            SysUserVo u = userService.selectUserById(approverId);
            if (u == null || !a.getTenantId().equals(u.getTenantId())) {
                throw new ServiceException("审批人不在本单位", 400);
            }
            if (!"0".equals(u.getStatus())) {
                throw new ServiceException("审批人账号已停用", 400);
            }
        }
        a.setBudgetWeeklyCredits(weekly);
        a.setBudgetPerRunCredits(perRun);
        a.setApproverUserId(approverId);
    }

    private static Integer normalizeBudget(Integer v, String label) {
        if (v == null || v <= 0) {
            return null;
        }
        if (v > 10_000_000) {
            throw new ServiceException(label + "最多 1000 万积分", 400);
        }
        return v;
    }

    private void validateBo(AutomationBo bo) {
        if (bo == null) {
            throw new ServiceException("提交内容为空", 400);
        }
        String title = bo.getTitle() == null ? "" : bo.getTitle().trim();
        if (title.isEmpty()) {
            throw new ServiceException("给这条自动化起个名字", 400);
        }
        if (title.length() > 60) {
            throw new ServiceException("名字最多 60 个字", 400);
        }
        String prompt = bo.getPrompt() == null ? "" : bo.getPrompt().trim();
        if (prompt.isEmpty()) {
            throw new ServiceException("写一句要它做什么", 400);
        }
        if (prompt.length() > 2000) {
            throw new ServiceException("任务描述最多 2000 个字", 400);
        }
        try {
            AutomationSchedule.validate(bo.getScheduleType(), bo.getScheduleTime(), bo.getWeekdays(),
                bo.getScheduleInterval());
        } catch (IllegalArgumentException e) {
            throw new ServiceException(e.getMessage(), 400);
        }
        bo.setTitle(title);
        bo.setPrompt(prompt);
    }

    /**
     * 只读外部服务白名单清洗（纯函数）：只留小写字母/数字/下划线、逗号连接、去重、上限 10 个。
     * 未知名字/可写服务不在这里拒绝——挂载面（McpPilotService.attachEnabled）二次过滤，
     * 保证「只读」是执行期硬约束，不依赖保存时的库状态。
     */
    static String sanitizeMcpServers(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String name = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (name.matches("[a-z0-9_]{1,30}")) {
                out.add(name);
            }
            if (out.size() >= 10) {
                break;
            }
        }
        return out.isEmpty() ? null : String.join(",", out);
    }

    private String joinDays(String weekdays) {
        List<Integer> days = new ArrayList<>(AutomationSchedule.parseWeekdays(weekdays));
        if (days.isEmpty()) {
            throw new ServiceException("每周 / 每 N 周执行至少要选一天", 400);
        }
        return days.stream().map(String::valueOf).reduce((x, y) -> x + "," + y).orElse("");
    }

    /** 按行配置算下一次（Q5：间隔类型带间隔 + 节奏锚点日）；TenantLifecycleService 同包复用 */
    static LocalDateTime nextOf(Automation a, LocalDateTime after) {
        return AutomationSchedule.next(after, a.getScheduleType(), a.getScheduleTime(), a.getWeekdays(),
            a.getScheduleInterval(), a.getScheduleAnchorDate());
    }

    /** Q5：仅间隔类型带间隔，其余类型落 null */
    private static Integer intervalOf(AutomationBo bo) {
        return intervalOf(bo.getScheduleType(), bo.getScheduleInterval());
    }

    /** 提交的调度和行里存的是否一致（改名字 / 指令 / 预算不算改调度；须在 validate 之后调用） */
    private boolean sameSchedule(Automation a, String type, Integer interval, String time, String weekdays) {
        return Objects.equals(a.getScheduleType(), type)
            && Objects.equals(a.getScheduleInterval(), intervalOf(type, interval))
            && Objects.equals(a.getScheduleTime(), time)
            && Objects.equals(a.getWeekdays(),
                AutomationSchedule.needsWeekdays(type) ? joinDays(weekdays) : null);
    }

    private static Integer intervalOf(String type, Integer interval) {
        return AutomationSchedule.isInterval(type) ? interval : null;
    }

    private String normalizeFilter(String filter) {
        if (filter == null) {
            return "ALL";
        }
        return switch (filter.toUpperCase()) {
            // 批 A Q3（2026-11-14 拍板案1）：补 SUCCESS=已完成（最近一次运行成功），列表页五个筛选词齐
            case "ENABLED", "PAUSED", "FAILED", "SUCCESS" -> filter.toUpperCase();
            default -> "ALL";
        };
    }

    private AutomationRun newRun(Automation a, String trigger, LocalDateTime slot, LocalDateTime startedAt) {
        AutomationRun run = new AutomationRun();
        run.setId(IdWorker.getId());
        run.setTenantId(a.getTenantId());
        run.setAutomationId(a.getId());
        run.setUserId(a.getUserId());
        run.setTriggerType(trigger);
        run.setScheduledFor(slot);
        run.setStatus("RUNNING");
        run.setThreadId(AutomationRunner.THREAD_PREFIX + run.getId());
        run.setStartedAt(startedAt);
        return run;
    }

    private AutomationVo toVo(Automation a, boolean canManageBuiltin) {
        AutomationVo vo = new AutomationVo();
        vo.setId(a.getId());
        vo.setTitle(a.getTitle());
        vo.setPrompt(a.getPrompt());
        vo.setScheduleType(a.getScheduleType());
        vo.setScheduleInterval(a.getScheduleInterval());
        vo.setScheduleTime(a.getScheduleTime());
        vo.setWeekdays(a.getWeekdays());
        vo.setMcpServers(a.getMcpServers());
        // 平台转向 B2：前端据此显示「已暂停：模块未开启」
        vo.setUsedModules(AutomationModuleGuard.parse(a.getUsedModules()));
        vo.setPausedByModule(a.getPausedByModule());
        vo.setScheduleText(AutomationSchedule.describe(a.getScheduleType(), a.getScheduleTime(),
            a.getWeekdays(), a.getScheduleInterval()));
        boolean builtin = "1".equals(a.getBuiltin());
        // 内置项状态以租户配置为准（管理员在管理页改过也同步）
        vo.setEnabled(builtin ? (tenantConfig.digestEnabled(a.getTenantId()) ? "1" : "0") : a.getEnabled());
        vo.setBuiltin(a.getBuiltin());
        vo.setNextRunAt(fmt(a.getNextRunAt()));
        vo.setLastRunAt(fmt(a.getLastRunAt()));
        vo.setLastStatus(a.getLastStatus());
        // 新建时实体没带默认值，直接透传会让前端拿到 null（列表显示「失败 null 次」）
        vo.setConsecutiveFailures(a.getConsecutiveFailures() == null ? 0 : a.getConsecutiveFailures());
        vo.setRunCount(runMapper.countByAutomation(a.getTenantId(), a.getId()));
        vo.setSuccessCount(runMapper.countSuccess(a.getTenantId(), a.getId()));
        // 计费批 Q8：子预算卡（预算 / 审批人 / 本周已用）
        vo.setBudgetWeeklyCredits(a.getBudgetWeeklyCredits());
        vo.setBudgetPerRunCredits(a.getBudgetPerRunCredits());
        vo.setApproverUserId(a.getApproverUserId());
        if (a.getApproverUserId() != null) {
            SysUserVo approver = userService.selectUserById(a.getApproverUserId());
            if (approver != null && a.getTenantId().equals(approver.getTenantId())) {
                vo.setApproverName(approver.getNickName());
            }
        }
        vo.setWeeklyUsedCredits(budgetGuard.weeklyUsed(a.getTenantId(), a.getId()));
        vo.setBillingEnabled(billingGate.isOpen(a.getTenantId()));
        vo.setCanEdit(!builtin);
        vo.setCanToggle(!builtin || canManageBuiltin);
        return vo;
    }

    private AutomationRunVo toRunVo(AutomationRun r, String title) {
        AutomationRunVo vo = new AutomationRunVo();
        vo.setId(r.getId());
        vo.setAutomationId(r.getAutomationId());
        vo.setAutomationTitle(title);
        vo.setStatus(r.getStatus());
        vo.setTriggerType(r.getTriggerType());
        vo.setScheduledFor(fmt(r.getScheduledFor()));
        vo.setStartedAt(fmt(r.getStartedAt()));
        vo.setFinishedAt(fmt(r.getFinishedAt()));
        vo.setDurationMs(r.getDurationMs());
        vo.setConversationId(r.getConversationId());
        vo.setThreadId(r.getThreadId());
        vo.setSummary(r.getResultSummary());
        vo.setError(r.getErrorMessage());
        // dsflash P2 回修：审批留痕随运行记录下发（前端类型已声明，此前接口漏返回）
        vo.setApprovedBy(r.getApprovedBy());
        vo.setApprovedAt(fmt(r.getApprovedAt()));
        vo.setApprovalNote(r.getApprovalNote());
        return vo;
    }

    private String fmt(LocalDateTime t) {
        return t == null ? null : t.format(MINUTE);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }
}
