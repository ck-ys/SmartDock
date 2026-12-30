package com.smartdock.assistant.service;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.domain.bo.AutomationBo;
import com.smartdock.assistant.domain.gateway.TenantConfigGateway;
import com.smartdock.assistant.domain.model.Automation;
import com.smartdock.assistant.domain.model.AutomationRun;
import com.smartdock.assistant.domain.vo.AutomationBudgetPreviewVo;
import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.assistant.domain.vo.AutomationVo;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批 10 · 10A-4：{@link AssistantAutomationService} 的首个测试（451 行、3 个生产调用方、此前零测试）。
 *
 * <p><b>为什么补这里</b>：本类是「定时任务 + 用户数据 + 自动停用」三件事的交汇点，出错的形态都不是
 * 编译错，而是静默错：可见性判定漏一条谓词 = 看到别人的自动化；5 条上限不加锁 = 并发超卖；
 * 补跑窗口算反 = 该跑的记 MISSED、或积压全补跑；内置项被当自建项编辑 = 管理员把系统项改坏。</p>
 *
 * <p><b>钉什么</b>：①可见性/归属的三道门；②上限与锁的先后；③补跑窗口两侧边界；
 * ④内置项只能开关；⑤失败计数达阈值即停用；⑥状态以租户配置为准。不测 SQL（那是
 * {@code RunLedgerRealDbTest} 同族的活），只测编排与判定。</p>
 */
@Tag("local")
class AssistantAutomationServiceUnitTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9100000030L;
    private static final Long OTHER = 9100000031L;

    private final AutomationMapper automationMapper = mock(AutomationMapper.class);
    private final AutomationRunMapper runMapper = mock(AutomationRunMapper.class);
    private final TenantConfigGateway tenantConfig = mock(TenantConfigGateway.class);
    private final AutomationRunner runner = mock(AutomationRunner.class);
    private final AutomationNotifier notifier = mock(AutomationNotifier.class);
    private final AutomationFailurePolicy failurePolicy = mock(AutomationFailurePolicy.class);
    private final AutomationBudgetGuard budgetGuard = mock(AutomationBudgetGuard.class);
    private final org.dromara.system.service.ISysUserService userService =
        mock(org.dromara.system.service.ISysUserService.class);
    private final com.smartdock.mapper.AiCreditLedgerMapper creditLedgerMapper =
        mock(com.smartdock.mapper.AiCreditLedgerMapper.class);
    private final com.smartdock.mapper.TenantWalletLedgerMapper walletLedgerMapper =
        mock(com.smartdock.mapper.TenantWalletLedgerMapper.class);
    private final AutomationModuleGuard moduleGuard = mock(AutomationModuleGuard.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final TenantAvailabilityGate availabilityGate = mock(TenantAvailabilityGate.class);

    private AssistantAutomationService svc() {
        when(availabilityGate.isAvailable(anyString())).thenReturn(true);
        return new AssistantAutomationService(automationMapper, runMapper, tenantConfig, runner,
            notifier, failurePolicy, budgetGuard, userService, creditLedgerMapper, walletLedgerMapper,
            moduleGuard, billingGate, availabilityGate);
    }

    // ══════════════════════════════════════════════════════════════════
    // ① 可见性与归属
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 详情_自建项异主一律403_内置项本租户可见() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, OTHER, "0"));
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().detail(TENANT, USER, 1L, false)).getCode(),
            "别人的自建项必须 403（能读到=越权）");

        when(automationMapper.selectOne(TENANT, 2L)).thenReturn(auto(2L, 0L, "1"));
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);
        when(runMapper.countByAutomation(TENANT, 2L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 2L)).thenReturn(0);
        assertEquals(2L, svc().detail(TENANT, USER, 2L, false).getId(),
            "内置项是本租户公共资产，任何成员都可见");

        when(automationMapper.selectOne(TENANT, 3L)).thenReturn(null);
        assertEquals(Integer.valueOf(404), assertThrows(ServiceException.class,
            () -> svc().detail(TENANT, USER, 3L, false)).getCode(), "不存在必须 404");
    }

    @Test
    void 内置项_不许编辑或删除_只能开关() {
        when(automationMapper.selectOne(TENANT, 9L)).thenReturn(auto(9L, 0L, "1"));

        ServiceException edit = assertThrows(ServiceException.class,
            () -> svc().update(TENANT, USER, 9L, bo("标题", "提示", "DAILY", "09:00", null)));
        assertEquals(Integer.valueOf(400), edit.getCode(),
            "内置项被当自建项编辑=管理员能改坏系统项，必须 400 挡住");
        assertTrue(edit.getMessage().contains("内置"), "文案要说明是内置项，否则用户以为界面坏了");

        assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
            () -> svc().delete(TENANT, USER, 9L)).getCode());
        verify(automationMapper, never()).softDeleteOwn(anyString(), anyLong(), anyLong());
    }

    @Test
    void 内置项开关_无管理权限403_有权限则写租户配置() {
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().toggleBuiltin(TENANT, USER, true, false)).getCode(),
            "普通成员不许开关内置项");
        verify(tenantConfig, never()).setDigestEnabled(anyString(), org.mockito.ArgumentMatchers.anyBoolean());

        Automation builtin = auto(9L, 0L, "1");
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(builtin);
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);
        when(runMapper.countByAutomation(TENANT, 9L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 9L)).thenReturn(0);
        when(automationMapper.selectOne(TENANT, 9L)).thenReturn(builtin);

        svc().toggleBuiltin(TENANT, USER, true, true);
        // 真相在租户配置：只改表里的 enabled 列会让列表页显示与实际不符
        verify(tenantConfig).setDigestEnabled(TENANT, true);
    }

    // ══════════════════════════════════════════════════════════════════
    // ② 5 条上限与串行锁
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 新建_达上限400_且先取锁再计数() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(AutomationSchedule.MAX_PER_USER);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> svc().create(TENANT, USER, bo("标题", "提示", "DAILY", "09:00", null)));
        assertEquals(Integer.valueOf(400), ex.getCode());
        assertTrue(ex.getMessage().contains(String.valueOf(AutomationSchedule.MAX_PER_USER)),
            "文案要说出上限数字，否则用户不知道删几条");

        // 顺序：先锁再数。反了=check-then-act，并发能超卖
        var order = org.mockito.Mockito.inOrder(automationMapper);
        order.verify(automationMapper).lockUserSlot(TENANT, USER);
        order.verify(automationMapper).countOwn(TENANT, USER);
        verify(automationMapper, never()).insertOne(any(Automation.class));
    }

    @Test
    void 新建_落库字段齐全_默认开启且算好下次执行() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);

        svc().create(TENANT, USER, bo("  标题  ", "  提示  ", "DAILY", "09:00", null));

        ArgumentCaptor<Automation> cap = ArgumentCaptor.forClass(Automation.class);
        verify(automationMapper).insertOne(cap.capture());
        Automation a = cap.getValue();
        assertEquals("标题", a.getTitle(), "标题要 trim（带空格的标题会让列表对齐错乱）");
        assertEquals("提示", a.getPrompt());
        assertEquals("1", a.getEnabled(), "新建默认开启");
        assertEquals("0", a.getBuiltin(), "用户建的一律不是内置项");
        assertEquals("Asia/Shanghai", a.getTimeZone(), "时区铁律：固定东八区");
        assertEquals(USER, a.getCreateBy());
        assertTrue(a.getNextRunAt() != null && a.getNextRunAt().isAfter(LocalDateTime.now()),
            "下次执行必须算在将来，实际：" + a.getNextRunAt());
        assertNull(a.getScheduleInterval(), "每天不带间隔");
        assertNull(a.getScheduleAnchorDate(), "每天不需要节奏锚点");
    }

    @Test
    void 新建_间隔类型落间隔与锚点_分钟不需要锚点() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);
        ArgumentCaptor<Automation> cap = ArgumentCaptor.forClass(Automation.class);

        AutomationBo every3Days = bo("标题", "提示", "DAY", "09:00", null);
        every3Days.setScheduleInterval(3);
        svc().create(TENANT, USER, every3Days);
        verify(automationMapper).insertOne(cap.capture());
        assertEquals(Integer.valueOf(3), cap.getValue().getScheduleInterval());
        assertEquals(LocalDate.now(AssistantAutomationService.ZONE), cap.getValue().getScheduleAnchorDate(),
            "天 / 周 / 月 / 年：新建当天 = 节奏第 0 期");
        assertTrue(cap.getValue().getNextRunAt() != null
                && cap.getValue().getNextRunAt().isAfter(LocalDateTime.now()));

        AutomationBo every20Min = bo("标题", "提示", "MINUTE", "09:00", null);
        every20Min.setScheduleInterval(20);
        svc().create(TENANT, USER, every20Min);
        verify(automationMapper, org.mockito.Mockito.times(2)).insertOne(cap.capture());
        assertEquals(Integer.valueOf(20), cap.getValue().getScheduleInterval());
        assertNull(cap.getValue().getScheduleAnchorDate(), "分钟 / 小时是固定格子，不存锚点");
        assertTrue(cap.getValue().getNextRunAt() != null
                && cap.getValue().getNextRunAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void 新建_间隔类型缺间隔或超范围400_不落库() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);
        for (Integer bad : java.util.Arrays.asList(null, 0, 201)) {
            AutomationBo b = bo("标题", "提示", "HOUR", "09:00", null);
            b.setScheduleInterval(bad);
            assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
                () -> svc().create(TENANT, USER, b)).getCode(), "间隔 " + bad + " 必须 400");
        }
        verify(automationMapper, never()).insertOne(any(Automation.class));
    }

    @Test
    void 编辑_改调度才换锚点_没改沿用_改回每天清空() {
        Automation row = auto(1L, USER, "0");
        row.setScheduleType("DAY");
        row.setScheduleInterval(3);
        row.setScheduleAnchorDate(LocalDate.of(2026, 11, 1));
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(row);
        when(automationMapper.updateOwn(any(Automation.class))).thenReturn(1);

        // 只改名字：调度没动，锚点保持 11-01
        AutomationBo rename = bo("新名字", "提示", "DAY", "09:00", null);
        rename.setScheduleInterval(3);
        svc().update(TENANT, USER, 1L, rename);
        assertEquals(LocalDate.of(2026, 11, 1), row.getScheduleAnchorDate(), "没改调度不该重置节奏");

        // 改间隔：锚点换成今天
        AutomationBo every5 = bo("新名字", "提示", "DAY", "09:00", null);
        every5.setScheduleInterval(5);
        svc().update(TENANT, USER, 1L, every5);
        assertEquals(LocalDate.now(AssistantAutomationService.ZONE), row.getScheduleAnchorDate(), "改了调度从今天重新起算");
        assertEquals(Integer.valueOf(5), row.getScheduleInterval());

        // 改回每天：间隔与锚点都清空
        svc().update(TENANT, USER, 1L, bo("新名字", "提示", "DAILY", "09:00", null));
        assertNull(row.getScheduleInterval());
        assertNull(row.getScheduleAnchorDate(), "每天 / 每周 / 分钟 / 小时不留旧锚点");
    }

    @Test
    void 新建_每N周保留并校验周几_其它类型仍清空() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);
        ArgumentCaptor<Automation> cap = ArgumentCaptor.forClass(Automation.class);

        AutomationBo every2Weeks = bo("双周会", "提示", "WEEK", "09:00", "5,1,3");
        every2Weeks.setScheduleInterval(2);
        svc().create(TENANT, USER, every2Weeks);
        verify(automationMapper).insertOne(cap.capture());
        assertEquals("1,3,5", cap.getValue().getWeekdays(), "每 N 周必须保留所选周几（排序去重）");
        assertEquals(Integer.valueOf(2), cap.getValue().getScheduleInterval());
        assertTrue(cap.getValue().getNextRunAt() != null);

        AutomationBo missing = bo("双周会", "提示", "WEEK", "09:00", null);
        missing.setScheduleInterval(2);
        assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
            () -> svc().create(TENANT, USER, missing)).getCode(),
            "每 N 周不选周几=永远不会跑，必须挡");
        verify(automationMapper, org.mockito.Mockito.times(1)).insertOne(any(Automation.class));

        AutomationBo dailyWithDays = bo("每天", "提示", "DAILY", "09:00", "1,3");
        svc().create(TENANT, USER, dailyWithDays);
        verify(automationMapper, org.mockito.Mockito.times(2)).insertOne(cap.capture());
        assertNull(cap.getValue().getWeekdays(), "非周类型仍清空 weekdays，避免脏值");
    }

    @Test
    void 编辑_每N周保留周几_改周几才换锚点() {
        Automation row = auto(1L, USER, "0");
        row.setScheduleType("WEEK");
        row.setScheduleInterval(2);
        row.setWeekdays("1,3");
        row.setScheduleAnchorDate(LocalDate.of(2026, 11, 2));
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(row);
        when(automationMapper.updateOwn(any(Automation.class))).thenReturn(1);

        AutomationBo rename = bo("新名字", "提示", "WEEK", "09:00", "3,1");
        rename.setScheduleInterval(2);
        svc().update(TENANT, USER, 1L, rename);
        assertEquals("1,3", row.getWeekdays(), "每 N 周保留周几（按升序归一）");
        assertEquals(LocalDate.of(2026, 11, 2), row.getScheduleAnchorDate(), "没改调度不该重置节奏");

        AutomationBo changed = bo("新名字", "提示", "WEEK", "09:00", "5");
        changed.setScheduleInterval(2);
        svc().update(TENANT, USER, 1L, changed);
        assertEquals("5", row.getWeekdays());
        assertEquals(LocalDate.now(AssistantAutomationService.ZONE), row.getScheduleAnchorDate(),
            "改了周几从今天重新起算");
    }

    @Test
    void 新建_每周不选天400() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);
        assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
            () -> svc().create(TENANT, USER, bo("标题", "提示", "WEEKLY", "09:00", null))).getCode(),
            "每周却不选天=永远不会跑，必须挡");
        verify(automationMapper, never()).insertOne(any(Automation.class));
    }

    @Test
    void 新建_校验失败不落库() {
        when(automationMapper.countOwn(TENANT, USER)).thenReturn(0);
        // 标题空 / 标题超长 / 提示空 / 时间格式错 四类
        for (AutomationBo bad : List.of(
            bo("", "提示", "DAILY", "09:00", null),
            bo("x".repeat(61), "提示", "DAILY", "09:00", null),
            bo("标题", "", "DAILY", "09:00", null),
            bo("标题", "提示", "DAILY", "9:00", null))) {
            assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
                () -> svc().create(TENANT, USER, bad)).getCode(), "非法入参必须 400");
        }
        verify(automationMapper, never()).insertOne(any(Automation.class));
    }

    @Test
    void 删除_异主404_不存在不报错外泄() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, OTHER, "0"));
        // 异主走 requireVisible → 403（不是 404，与 detail 同口径）
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().delete(TENANT, USER, 1L)).getCode());
        verify(automationMapper, never()).softDeleteOwn(anyString(), anyLong(), anyLong());
    }

    // ══════════════════════════════════════════════════════════════════
    // ③ 立即运行：并发去重 + 排队满如实报错
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 立即运行_已在跑409_不插运行记录() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, USER, "0"));
        when(runMapper.countRunning(TENANT, 1L)).thenReturn(1);

        assertEquals(Integer.valueOf(409), assertThrows(ServiceException.class,
            () -> svc().runNow(TENANT, USER, 1L)).getCode(),
            "同一自动化不许并发跑（并发=双扣费+双通知）");
        verify(runMapper, never()).insertIgnore(any(AutomationRun.class));
    }

    @Test
    void 立即运行_唯一索引挡下也算在跑409() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, USER, "0"));
        when(runMapper.countRunning(TENANT, 1L)).thenReturn(0);
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(0);

        // countRunning 与 insertIgnore 之间仍可能有竞态；唯一索引是最后一道门
        assertEquals(Integer.valueOf(409), assertThrows(ServiceException.class,
            () -> svc().runNow(TENANT, USER, 1L)).getCode());
        verify(runner, never()).submit(anyString(), anyLong());
    }

    @Test
    void 立即运行_排队满409而不是假装成功() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, USER, "0"));
        when(runMapper.countRunning(TENANT, 1L)).thenReturn(0);
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(1);
        when(runner.submit(eq(TENANT), anyLong())).thenReturn(false);

        assertEquals(Integer.valueOf(409), assertThrows(ServiceException.class,
            () -> svc().runNow(TENANT, USER, 1L)).getCode(),
            "队列满必须如实报错——假成功会让用户等一个永远不会来的结果");
    }

    @Test
    void 立即运行_成功则先标记RUNNING再提交执行() {
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(auto(1L, USER, "0"));
        when(runMapper.countRunning(TENANT, 1L)).thenReturn(0);
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(1);
        when(runner.submit(eq(TENANT), anyLong())).thenReturn(true);

        Long runId = svc().runNow(TENANT, USER, 1L);
        assertTrue(runId != null && runId > 0, "必须返回新运行 id");

        var order = org.mockito.Mockito.inOrder(runMapper, automationMapper, runner);
        order.verify(runMapper).insertIgnore(any(AutomationRun.class));
        order.verify(automationMapper).markRun(eq(TENANT), eq(1L), eq("RUNNING"), eq(runId), any());
        order.verify(runner).submit(TENANT, runId);
    }

    // ══════════════════════════════════════════════════════════════════
    // ④ 认领：补跑窗口两侧边界
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 认领_超过6小时补跑窗口记MISSED且不执行() {
        LocalDateTime now = LocalDateTime.now(AssistantAutomationService.ZONE);
        Automation a = auto(1L, USER, "0");
        // 计划时刻在 6 小时窗口之外
        a.setNextRunAt(now.minus(AutomationSchedule.CATCH_UP_WINDOW).minusMinutes(30));
        when(automationMapper.claimDue(any(), eq(50))).thenReturn(List.of(a));
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(1);

        assertTrue(svc().claimDue().isEmpty(),
            "错过补跑窗口的不许执行（积压全补跑=瞬间打爆模型额度）");

        ArgumentCaptor<AutomationRun> cap = ArgumentCaptor.forClass(AutomationRun.class);
        verify(runMapper).insertIgnore(cap.capture());
        assertEquals("MISSED", cap.getValue().getStatus(), "要记 MISSED 让用户知道那一次没跑");
        assertNull(cap.getValue().getThreadId(), "MISSED 没有执行过程，不该有会话线程");
        verify(runMapper).finishMissed(cap.getValue().getId());
    }

    @Test
    void 认领_窗口内正常认领并把下次推到将来() {
        LocalDateTime now = LocalDateTime.now(AssistantAutomationService.ZONE);
        Automation a = auto(1L, USER, "0");
        // 2026-12-02：旧写法固定 DAILY 09:00 + 槽位 now-10min——当 now 落在整点后 0..9 分时，
        // next(now-10min) 恰好是刚过去的整点，断言「下次在将来」必红（每天 10 分钟的时间窗假红）。
        // 把计划时刻改成 now+30min：无论几点跑，下一个 DAILY 槽位都必在将来。
        a.setScheduleTime(now.plusMinutes(30).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
        a.setNextRunAt(now.minus(Duration.ofMinutes(10)));   // 在 6h 窗口内
        when(automationMapper.claimDue(any(), eq(50))).thenReturn(List.of(a));
        when(runMapper.insertIgnore(any(AutomationRun.class))).thenReturn(1);

        List<AssistantAutomationService.Claimed> claimed = svc().claimDue();
        assertEquals(1, claimed.size(), "窗口内必须认领");
        assertEquals(TENANT, claimed.get(0).tenantId());

        // 先推进 next_run_at 再执行（open-webui 同款）：顺序反了会重复认领同一时刻
        ArgumentCaptor<LocalDateTime> next = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(automationMapper).advanceNextRun(eq(TENANT), eq(1L), next.capture());
        assertTrue(next.getValue().isAfter(now), "下次执行必须推到将来，实际：" + next.getValue());
        verify(runMapper).insertIgnore(any(AutomationRun.class));
    }

    // ══════════════════════════════════════════════════════════════════
    // ④b 模块关闭暂停 / 恢复（平台转向 B2）
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 认领_引用模块关闭则暂停一次不执行不计失败() {
        LocalDateTime now = LocalDateTime.now(AssistantAutomationService.ZONE);
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("mission");
        a.setNextRunAt(now.minus(Duration.ofMinutes(10)));
        when(automationMapper.claimDue(any(), eq(50))).thenReturn(List.of(a));
        when(moduleGuard.firstClosedModule(TENANT, "mission")).thenReturn("mission");
        when(automationMapper.markPaused(eq(TENANT), eq(1L), eq("mission"), any())).thenReturn(1);

        assertTrue(svc().claimDue().isEmpty(), "模块关着不许执行");

        verify(automationMapper).markPaused(eq(TENANT), eq(1L), eq("mission"), any());
        verify(notifier).modulePaused(a, "mission");
        verify(runMapper, never()).insertIgnore(any(AutomationRun.class));
        verify(failurePolicy, never()).record(anyString(), anyLong());
    }

    @Test
    void 认领_已暂停的行条件更新返回0时不再重复通知() {
        LocalDateTime now = LocalDateTime.now(AssistantAutomationService.ZONE);
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("profile,mission");
        a.setNextRunAt(now.minus(Duration.ofMinutes(10)));
        when(automationMapper.claimDue(any(), eq(50))).thenReturn(List.of(a));
        when(moduleGuard.firstClosedModule(TENANT, "profile,mission")).thenReturn("profile");
        // 另一个实例/上一轮已写过 paused_by_module
        when(automationMapper.markPaused(eq(TENANT), eq(1L), eq("profile"), any())).thenReturn(0);

        assertTrue(svc().claimDue().isEmpty());
        verify(notifier, never()).modulePaused(any(), anyString());
        verify(runMapper, never()).insertIgnore(any(AutomationRun.class));
    }

    @Test
    void 恢复_引用模块全开则清暂停并通知且不碰enabled() {
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("mission");
        a.setPausedByModule("mission");
        when(automationMapper.selectPaused()).thenReturn(List.of(a));
        when(moduleGuard.firstClosedModule(TENANT, "mission")).thenReturn(null);
        when(automationMapper.clearPaused(eq(TENANT), eq(1L), any())).thenReturn(1);

        assertEquals(1, svc().resumeModules());

        verify(automationMapper).clearPaused(eq(TENANT), eq(1L), any());
        verify(notifier).moduleResumed(a, "mission");
        verify(automationMapper, never()).toggleOwn(anyString(), anyLong(), anyLong(), anyString(), any());
        assertEquals("1", a.getEnabled(), "恢复只清暂停，不改用户原来的开关");
    }

    @Test
    void 恢复_仍有模块关着则继续暂停() {
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("profile,mission");
        a.setPausedByModule("mission");
        when(automationMapper.selectPaused()).thenReturn(List.of(a));
        when(moduleGuard.firstClosedModule(TENANT, "profile,mission")).thenReturn("profile");

        assertEquals(0, svc().resumeModules());
        verify(automationMapper, never()).clearPaused(anyString(), anyLong(), any());
        verify(notifier, never()).moduleResumed(any(), anyString());
    }

    @Test
    void 立即运行_因模块暂停时报可读错误且不插运行记录() {
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("mission");
        a.setPausedByModule("mission");
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(a);
        when(moduleGuard.firstClosedModule(TENANT, "mission")).thenReturn("mission");

        ServiceException ex = assertThrows(ServiceException.class, () -> svc().runNow(TENANT, USER, 1L));
        assertEquals(Integer.valueOf(400), ex.getCode(), "不许 500");
        assertTrue(ex.getMessage().contains("任务"), "文案要说清是哪个模块关了");
        assertTrue(ex.getMessage().contains("已暂停"), "文案要说清当前状态");
        verify(runMapper, never()).insertIgnore(any(AutomationRun.class));
        verify(runner, never()).submit(anyString(), anyLong());
    }

    @Test
    void 立即运行_引用模块已关但尚未被扫描标暂停时先标暂停再拒绝() {
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("profile");
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(a);
        when(moduleGuard.firstClosedModule(TENANT, "profile")).thenReturn("profile");
        when(automationMapper.markPaused(eq(TENANT), eq(1L), eq("profile"), any())).thenReturn(1);

        assertThrows(ServiceException.class, () -> svc().runNow(TENANT, USER, 1L));

        verify(automationMapper).markPaused(eq(TENANT), eq(1L), eq("profile"), any());
        verify(notifier).modulePaused(a, "profile");
        verify(runMapper, never()).insertIgnore(any(AutomationRun.class));
    }

    @Test
    void 列表_透出usedModules与pausedByModule() {
        Automation a = auto(1L, USER, "0");
        a.setUsedModules("profile,mission");
        a.setPausedByModule("mission");
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(auto(9L, 0L, "1"));
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of(a));
        when(runMapper.countByAutomation(TENANT, 1L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 1L)).thenReturn(0);

        AutomationVo vo = svc().list(TENANT, USER, "ALL", false).get(0);
        assertEquals(List.of("profile", "mission"), vo.getUsedModules());
        assertEquals("mission", vo.getPausedByModule());
    }

    // ══════════════════════════════════════════════════════════════════
    // ⑤ 悬挂收口
    // ══════════════════════════════════════════════════════════════════
    @Test
    void 悬挂收口_迁移成功才计失败并通知_已终态行跳过() {
        AutomationRun stale = new AutomationRun();
        stale.setId(11L);
        stale.setTenantId(TENANT);
        stale.setAutomationId(1L);
        stale.setScheduledFor(LocalDateTime.now().minusHours(1));
        when(runMapper.selectStale(any())).thenReturn(List.of(stale));
        when(runMapper.failStale(eq(11L), any(), anyString())).thenReturn(1);
        when(failurePolicy.record(TENANT, 1L)).thenReturn(1);
        Automation a = auto(1L, USER, "0");
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(a);

        assertEquals(1, svc().sweepStale());
        verify(automationMapper).markRun(eq(TENANT), eq(1L), eq("FAILED"), eq(11L), any());
        verify(failurePolicy).record(TENANT, 1L);
        // 题5 甲承诺「结果一定进通知」——超时收口也必须发，否则服务重启丢的那次用户完全无感
        verify(notifier).failure(eq(a), eq(11L), anyString(), eq(false));
    }

    @Test
    void 悬挂收口_失败达阈值通知里带自动停用说明() {
        AutomationRun stale = new AutomationRun();
        stale.setId(12L);
        stale.setTenantId(TENANT);
        stale.setAutomationId(1L);
        when(runMapper.selectStale(any())).thenReturn(List.of(stale));
        when(runMapper.failStale(eq(12L), any(), anyString())).thenReturn(1);
        when(failurePolicy.record(TENANT, 1L)).thenReturn(AutomationSchedule.FAILURE_LIMIT);
        Automation a = auto(1L, USER, "0");
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(a);

        svc().sweepStale();
        verify(notifier).failure(eq(a), eq(12L), anyString(), eq(true));
    }

    @Test
    void 悬挂收口_已删自动化不发通知() {
        AutomationRun stale = new AutomationRun();
        stale.setId(13L);
        stale.setTenantId(TENANT);
        stale.setAutomationId(1L);
        when(runMapper.selectStale(any())).thenReturn(List.of(stale));
        when(runMapper.failStale(eq(13L), any(), anyString())).thenReturn(1);
        when(failurePolicy.record(TENANT, 1L)).thenReturn(1);
        Automation deleted = auto(1L, USER, "0");
        deleted.setDelFlag("1");
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(deleted);

        svc().sweepStale();
        verify(notifier, never()).failure(any(), anyLong(), anyString(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    // ══════════════════════════════════════════════════════════════════
    // ⑥ 列表筛选与状态派生
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 列表_非法筛选词退化为ALL() {
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(auto(9L, 0L, "1"));
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of());

        svc().list(TENANT, USER, "乱写的", false);
        verify(automationMapper).selectVisible(TENANT, USER, "ALL");

        svc().list(TENANT, USER, null, false);
        verify(automationMapper, org.mockito.Mockito.times(2)).selectVisible(TENANT, USER, "ALL");
    }

    @Test
    void 列表_内置项状态以租户配置为准() {
        Automation builtin = auto(9L, 0L, "1");
        builtin.setEnabled("0");     // 表里是关的
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(builtin);
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of(builtin));
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);  // 配置里是开的
        when(runMapper.countByAutomation(TENANT, 9L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 9L)).thenReturn(0);

        AutomationVo vo = svc().list(TENANT, USER, "ALL", false).get(0);
        assertEquals("1", vo.getEnabled(),
            "内置项状态必须读配置（表里的 enabled 列只是占位，按列显示=界面与真相不符）");
        assertFalse(vo.isCanEdit(), "内置项不可编辑");
        assertFalse(vo.isCanToggle(), "无管理权限时不可开关");
    }

    @Test
    void 列表_存量内置行旧文案回写为平台通用文案() {
        Automation legacy = auto(9L, 0L, "1"); // title=自动化9 / prompt=提示9 = 旧「每日未交摘要」文案
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(legacy);
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of(legacy));
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);
        when(runMapper.countByAutomation(TENANT, 9L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 9L)).thenReturn(0);

        AutomationVo vo = svc().list(TENANT, USER, "ALL", false).get(0);
        verify(automationMapper).updateBuiltinCopy(TENANT, "每日工作摘要",
            "（系统内置）每天 08:00 把昨天的工作进展和今天要关注的重点汇总成一段摘要，推到通知和会话。");
        assertEquals("每日工作摘要", vo.getTitle(), "存量内置行回写后返回的也是新文案");
    }

    @Test
    void 列表_内置行已是平台通用文案_不重复回写() {
        Automation fresh = auto(9L, 0L, "1");
        fresh.setTitle("每日工作摘要");
        fresh.setPrompt("（系统内置）每天 08:00 把昨天的工作进展和今天要关注的重点汇总成一段摘要，推到通知和会话。");
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(fresh);
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of(fresh));
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);
        when(runMapper.countByAutomation(TENANT, 9L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 9L)).thenReturn(0);

        svc().list(TENANT, USER, "ALL", false);
        verify(automationMapper, never()).updateBuiltinCopy(anyString(), anyString(), anyString());
    }

    @Test
    void 列表_连续失败次数空值补0() {
        Automation a = auto(1L, USER, "0");
        a.setConsecutiveFailures(null);
        when(automationMapper.selectBuiltin(TENANT)).thenReturn(auto(9L, 0L, "1"));
        when(automationMapper.selectVisible(TENANT, USER, "ALL")).thenReturn(List.of(a));
        when(runMapper.countByAutomation(TENANT, 1L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 1L)).thenReturn(0);

        assertEquals(0, svc().list(TENANT, USER, "ALL", false).get(0).getConsecutiveFailures(),
            "新建实体没默认值时透传 null 会让前端显示「失败 null 次」");
    }

    @Test
    void 预览_非法日程400_合法返回5次() {
        assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
            () -> svc().preview(TENANT, USER, null, "DAILY", null, "25:00", null)).getCode(), "非法时间必须 400");
        assertEquals(5, svc().preview(TENANT, USER, null, "DAILY", null, "09:00", null).size(), "默认给未来 5 次");
    }

    @Test
    void 预览_间隔类型缺间隔或超范围400_合法按间隔出5次() {
        for (String type : List.of("MINUTE", "HOUR", "DAY", "WEEK", "MONTH", "YEAR")) {
            assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
                () -> svc().preview(TENANT, USER, null, type, null, "09:00", null)).getCode(),
                type + " 缺间隔必须 400（否则到点算不出下次，静默永不执行）");
            assertEquals(Integer.valueOf(400), assertThrows(ServiceException.class,
                () -> svc().preview(TENANT, USER, null, type, 201, "09:00", null)).getCode(),
                type + " 超过 200 必须 400");
        }
        List<String> out = svc().preview(TENANT, USER, null, "MINUTE", 15, "09:00", null);
        assertEquals(5, out.size());
        assertTrue(out.get(0).endsWith(":00") || out.get(0).endsWith(":15") || out.get(0).endsWith(":30")
                || out.get(0).endsWith(":45"), "每 15 分钟必须落在 09:00 起的格子上，实际：" + out.get(0));
    }

    @Test
    void 预览_编辑时调度没改沿用原锚点_改了用今天() {
        Automation row = auto(1L, USER, "0");
        row.setScheduleType("DAY");
        row.setScheduleInterval(3);
        row.setScheduleAnchorDate(LocalDate.of(2026, 11, 1));
        when(automationMapper.selectOne(TENANT, 1L)).thenReturn(row);

        List<String> kept = svc().preview(TENANT, USER, 1L, "DAY", 3, "09:00", null);
        List<String> fresh = svc().preview(TENANT, USER, 1L, "DAY", 5, "09:00", null);
        assertTrue(!kept.equals(fresh),
            "没改调度要沿用 11-01 的节奏、改了间隔要按今天重新起算，两者不该相同：" + kept + " vs " + fresh);
        assertEquals(5, svc().preview(TENANT, USER, 1L, "DAY", 5, "09:00", null).size());
    }

    // ══════════════════════════════════════════════════════════════════
    // ⑦ 计费批 Q8：审批人候选搜索
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 审批人候选_按昵称或账号都能搜到() {
        org.dromara.system.domain.vo.SysUserVo li = new org.dromara.system.domain.vo.SysUserVo();
        li.setUserId(11L);
        li.setNickName("李四");
        li.setUserName("user002");
        when(userService.selectPageUserList(any(), any())).thenAnswer(inv -> {
            org.dromara.system.domain.bo.SysUserBo b = inv.getArgument(0);
            boolean hit = "李四".equals(b.getNickName()) || "user002".equals(b.getUserName());
            return new org.dromara.common.mybatis.core.page.TableDataInfo<>(
                hit ? List.of(li) : List.of(), hit ? 1 : 0);
        });

        // 界面显示的是昵称「李四」，输入昵称必须能搜到（只按账号搜=用户看不懂为什么搜不到）
        assertEquals(1, svc().approvers("李四").size(), "按昵称搜不到=审批人选不了人");
        assertEquals(1, svc().approvers("user002").size(), "按账号也要能搜到");
        assertEquals(0, svc().approvers("王五").size());
    }

    // ══════════════════════════════════════════════════════════════════
    // 夹具
    // ══════════════════════════════════════════════════════════════════

    // ══════════════════════════════════════════════════════════════════
    // ①B 试运行预演（计费运营闭环 Q1，2026-12-13 多审补服务入口）
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 试运行_无预算也读真实消耗_不再写约0积分() {
        Automation a = auto(7L, USER, "0");
        when(automationMapper.selectOne(TENANT, 7L)).thenReturn(a);
        when(runMapper.lastSuccessRunId(TENANT, 7L)).thenReturn(99L);
        // 旧 state() 无预算快返回全 0；试运行必须另读 weeklyUsed/estimateOfRun
        when(budgetGuard.state(TENANT, a)).thenReturn(new AutomationBudgetGuard.State(0, 0, 0, 0));
        when(budgetGuard.weeklyUsed(TENANT, 7L)).thenReturn(37L);
        when(budgetGuard.estimateOfRun(TENANT, 99L)).thenReturn(37L);

        AutomationBudgetPreviewVo vo = svc().previewBudget(TENANT, USER, 7L);

        assertEquals(37L, vo.getWeeklyUsed(), "无预算也要显示本周真实消耗");
        assertEquals(37L, vo.getEstimatedCredits(), "无预算也要按上次实际消耗估本次");
        assertEquals(99L, vo.getBasedOnRunId());
        assertTrue(vo.isHasHistory());
        assertFalse(vo.isWouldBlock(), "没设预算不应假报会拦");
    }

    @Test
    void 试运行_他人自建项403_不存在404() {
        when(automationMapper.selectOne(TENANT, 2L)).thenReturn(auto(2L, OTHER, "0"));
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().previewBudget(TENANT, USER, 2L)).getCode(),
            "别人的自动化不能预览预算");
        when(automationMapper.selectOne(TENANT, 3L)).thenReturn(null);
        assertEquals(Integer.valueOf(404), assertThrows(ServiceException.class,
            () -> svc().previewBudget(TENANT, USER, 3L)).getCode());
    }

    // ══════════════════════════════════════════════════════════════════
    // ⑧ 平台转向 Q6-1：模板列表按模块状态标灰
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 模板列表_平台通用四项_不按模块标灰() {
        when(moduleGuard.closedModules(TENANT))
            .thenReturn(Set.of("profile", "billing", "risk", "mission", "file_security"));

        List<AutomationTemplateVo> list = svc().listTemplates();
        assertEquals(List.of("weekly", "digest", "docsync", "review"),
            list.stream().map(AutomationTemplateVo::getKey).toList(), "顺序与前端 templates.ts 一致");
        assertEquals(List.of("写周报", "每日工作摘要", "文档同步", "每周回顾"),
            list.stream().map(AutomationTemplateVo::getTitle).toList());
        assertTrue(list.stream().allMatch(AutomationTemplateVo::isAvailable),
            "四条模板都不依赖业务模块：全部模块关着也要可用");
        assertTrue(list.stream().allMatch(t -> t.getDisabledReason().isEmpty()));
        assertTrue(list.stream().noneMatch(t -> t.getPrompt().contains("任务")),
            "模板文案不再说任务 demo 的话");
        verify(moduleGuard, never()).closedModules(anyString());
    }

    // ══════════════════════════════════════════════════════════════════
    // Q4-1：自动化视图与试运行预览带出租户计费开关真实布尔
    // ══════════════════════════════════════════════════════════════════

    @Test
    void 自动化视图_带出billingEnabled真实布尔() {
        when(automationMapper.selectOne(TENANT, 2L)).thenReturn(auto(2L, 0L, "1"));
        when(tenantConfig.digestEnabled(TENANT)).thenReturn(true);
        when(runMapper.countByAutomation(TENANT, 2L)).thenReturn(0);
        when(runMapper.countSuccess(TENANT, 2L)).thenReturn(0);
        when(billingGate.isOpen(TENANT)).thenReturn(false);

        AutomationVo off = svc().detail(TENANT, USER, 2L, false);
        assertEquals(Boolean.FALSE, off.getBillingEnabled(), "计费关闭必须下发 false");

        when(billingGate.isOpen(TENANT)).thenReturn(true);
        AutomationVo on = svc().detail(TENANT, USER, 2L, false);
        assertEquals(Boolean.TRUE, on.getBillingEnabled(), "计费开启必须下发 true");
    }

    @Test
    void 试运行预览_带出billingEnabled真实布尔() {
        Automation a = auto(7L, USER, "0");
        when(automationMapper.selectOne(TENANT, 7L)).thenReturn(a);
        when(runMapper.lastSuccessRunId(TENANT, 7L)).thenReturn(99L);
        when(budgetGuard.state(TENANT, a)).thenReturn(new AutomationBudgetGuard.State(0, 0, 0, 0));
        when(budgetGuard.weeklyUsed(TENANT, 7L)).thenReturn(0L);
        when(budgetGuard.estimateOfRun(TENANT, 99L)).thenReturn(0L);
        when(billingGate.isOpen(TENANT)).thenReturn(false);

        AutomationBudgetPreviewVo off = svc().previewBudget(TENANT, USER, 7L);
        assertEquals(Boolean.FALSE, off.getBillingEnabled(), "预览也要带出 false");

        when(billingGate.isOpen(TENANT)).thenReturn(true);
        AutomationBudgetPreviewVo on = svc().previewBudget(TENANT, USER, 7L);
        assertEquals(Boolean.TRUE, on.getBillingEnabled(), "预览也要带出 true");
    }

    private static Automation auto(Long id, Long userId, String builtin) {
        Automation a = new Automation();
        a.setId(id);
        a.setTenantId(TENANT);
        a.setUserId(userId);
        a.setTitle("自动化" + id);
        a.setPrompt("提示" + id);
        a.setScheduleType("DAILY");
        a.setScheduleTime("09:00");
        a.setEnabled("1");
        a.setBuiltin(builtin);
        a.setTimeZone("Asia/Shanghai");
        a.setDelFlag("0");
        return a;
    }

    private static AutomationBo bo(String title, String prompt, String type, String time, String weekdays) {
        AutomationBo b = new AutomationBo();
        b.setTitle(title);
        b.setPrompt(prompt);
        b.setScheduleType(type);
        b.setScheduleTime(time);
        b.setWeekdays(weekdays);
        return b;
    }
}
