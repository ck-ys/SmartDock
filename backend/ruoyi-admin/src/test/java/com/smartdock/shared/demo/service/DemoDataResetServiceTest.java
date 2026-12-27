package com.smartdock.shared.demo.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.shared.demo.config.DemoSchedulingConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 04:00 演示数据复原（多审回修 F8 对齐 PurgeService）：
 * 只作用于「默认租户 + 配置用户名 + 启用未删 demo_member 角色」的演示用户本人；找不到演示账号时什么都不做；
 * Redis 额度键与框架会话必须等数据库事务提交后才清。
 */
@Tag("local")
class DemoDataResetServiceTest {

    private static final Long DEMO_UID = 9100000004L;

    private JdbcTemplate jdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(2);
        return jdbc;
    }

    @Test
    void 找不到演示账号时一条删除都不执行也不清Redis() {
        JdbcTemplate jdbc = jdbc();
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any())).thenReturn(List.of());
        DemoAccountService account = mock(DemoAccountService.class);
        when(account.username()).thenReturn("demo");
        PurgeService purge = mock(PurgeService.class);
        List<String> clearedKeys = new ArrayList<>();

        DemoDataResetService svc = new DemoDataResetService(jdbc, account, purge, clearedKeys::add);
        DemoDataResetService.ResetSummary r = svc.resetNow();

        assertEquals(0, r.deletedRows());
        assertEquals(0, r.quotaKeysCleared());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(purge, never()).purgeUser(anyString(), anyLong());
        verify(purge, never()).purgeAgentscopeSessions(anyString(), anyLong());
        assertTrue(clearedKeys.isEmpty());

        // 定位 SQL 本身必须钉死：默认租户、未删用户、demo_member 角色且未删未停用
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(Long.class), eq("000000"), eq("demo"), eq("demo_member"));
        String locateSql = sql.getValue();
        assertTrue(locateSql.contains("u.del_flag = '0'"), "定位必须排除已删用户: " + locateSql);
        assertTrue(locateSql.contains("r.del_flag = '0'") && locateSql.contains("r.status = '0'"),
            "定位必须排除已删/停用角色: " + locateSql);
    }

    @Test
    void 用户名为空白时直接跳过不查库() {
        JdbcTemplate jdbc = jdbc();
        DemoAccountService account = mock(DemoAccountService.class);
        when(account.username()).thenReturn("   ");
        PurgeService purge = mock(PurgeService.class);

        new DemoDataResetService(jdbc, account, purge).resetNow();

        verify(jdbc, never()).queryForList(anyString(), eq(Long.class), any(), any(), any());
        verify(purge, never()).purgeUser(anyString(), anyLong());
    }

    @Test
    void 复用PurgeService并补删反馈与收藏_只按演示用户id与默认租户_清三把额度键与框架会话() {
        JdbcTemplate jdbc = jdbc();
        DemoAccountService account = mock(DemoAccountService.class);
        when(account.username()).thenReturn("demo");
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any())).thenReturn(List.of(DEMO_UID));
        PurgeService purge = mock(PurgeService.class);
        when(purge.purgeUser("000000", DEMO_UID)).thenReturn(10);
        List<String> clearedKeys = new ArrayList<>();

        DemoDataResetService.ResetSummary r =
            new DemoDataResetService(jdbc, account, purge, clearedKeys::add).resetNow();

        assertEquals(14, r.deletedRows(), "PurgeService 计数 + 两张补充表删除计数都要计入");
        assertEquals(3, r.quotaKeysCleared());

        verify(purge, times(1)).purgeUser("000000", DEMO_UID);
        verify(purge, times(1)).purgeAgentscopeSessions("000000", DEMO_UID);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> tenantArg = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> userArg = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, times(2)).update(sql.capture(), tenantArg.capture(), userArg.capture());
        for (int i = 0; i < 2; i++) {
            assertEquals("000000", tenantArg.getAllValues().get(i));
            assertEquals(DEMO_UID, userArg.getAllValues().get(i));
            assertEquals("DELETE FROM " + DemoDataResetService.EXTRA_PERSONAL_TABLES.get(i)
                + " WHERE tenant_id = ? AND user_id = ?", sql.getAllValues().get(i));
        }

        String day = LocalDate.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        assertEquals(List.of(
            "t:000000:quota:turn:" + DEMO_UID + ":" + day,
            "t:000000:quota:websearch:" + DEMO_UID + ":" + day,
            "t:000000:quota:memauto:" + day + ":" + DEMO_UID
        ), clearedKeys, "三把额度键必须与 AssistantUserQuotaService.resetToday 完全一致");
    }

    @Test
    void 有事务同步时Redis键与框架会话必须等afterCommit才清() {
        JdbcTemplate jdbc = jdbc();
        DemoAccountService account = mock(DemoAccountService.class);
        when(account.username()).thenReturn("demo");
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any())).thenReturn(List.of(DEMO_UID));
        PurgeService purge = mock(PurgeService.class);
        List<String> clearedKeys = new ArrayList<>();

        TransactionSynchronizationManager.initSynchronization();
        try {
            new DemoDataResetService(jdbc, account, purge, clearedKeys::add).resetNow();
            assertTrue(clearedKeys.isEmpty(), "提交前绝不能清 Redis");
            verify(purge, never()).purgeAgentscopeSessions(anyString(), anyLong());

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, syncs.size());
            syncs.get(0).afterCommit();

            assertEquals(3, clearedKeys.size());
            verify(purge, times(1)).purgeAgentscopeSessions("000000", DEMO_UID);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 定时任务注解钉在每天四点且带互斥锁与调度开关() throws Exception {
        Method m = DemoDataResetJob.class.getMethod("resetDaily");
        Scheduled sc = m.getAnnotation(Scheduled.class);
        assertNotNull(sc, "缺 @Scheduled");
        assertEquals("0 0 4 * * ?", sc.cron());
        assertEquals("Asia/Shanghai", sc.zone());
        assertNotNull(m.getAnnotation(Lock4j.class), "缺 @Lock4j 跨实例互斥");
        assertNotNull(DemoSchedulingConfig.class.getAnnotation(EnableScheduling.class), "缺 @EnableScheduling");

        DemoDataResetService failing = mock(DemoDataResetService.class);
        when(failing.resetNow()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> new DemoDataResetJob(failing).resetDaily(), "失败只记日志不外抛");
    }
}
