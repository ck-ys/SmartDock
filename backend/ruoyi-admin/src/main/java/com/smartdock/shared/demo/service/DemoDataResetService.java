package com.smartdock.shared.demo.service;

import com.smartdock.assistant.service.PurgeService;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.redisson.api.RBucket;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 演示账号数据复原（顶栏承诺「数据每天 04:00 自动复原」，2026-12-25 多审回修 F8 对齐个人清除口径）。
 *
 * <p><b>只清演示账号自己的数据</b>：先按 {@code tenant_id='000000' + 配置用户名 + 角色 demo_member（未删未停用）}
 * 精确定位演示用户 id，找不到（或用户名为空）就什么都不做。随后复用 {@link PurgeService#purgeUser} 的个人清除口径
 * （会话/消息/附件/记忆/偏好/通知/自动化/压缩/运行问题/子智能体/联网日志/项目文件夹、停活跃子任务、清工作区文件、
 * 审计归属匿名化），再补删 PurgeService 未覆盖的 {@code assistant_feedback} 与 {@code assistant_favorite}；
 * 数据库事务提交后清 {@code agentscope} 框架会话与该用户当天的回合计数、联网日额度、自动记忆额度三个 Redis 键。
 * 绝不碰管理员或其他成员的数据。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
public class DemoDataResetService {

    private static final ZoneId TZ = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** PurgeService 个人清除之外、带 user_id 归属且属于个人内容的补充表（表名为硬编码白名单） */
    static final List<String> EXTRA_PERSONAL_TABLES = List.of("assistant_feedback", "assistant_favorite");

    private final JdbcTemplate jdbcTemplate;
    private final DemoAccountService demoAccountService;
    private final PurgeService purgeService;
    private final ConsumerKeyClearer quotaKeyClearer;

    /** 兼容 Java 函数式接口（单测传 lambda 断言被清了哪几个 Redis 键） */
    @FunctionalInterface
    public interface ConsumerKeyClearer {
        void clear(String redisKey);
    }

    @Autowired
    public DemoDataResetService(JdbcTemplate jdbcTemplate, DemoAccountService demoAccountService,
                                PurgeService purgeService) {
        this(jdbcTemplate, demoAccountService, purgeService, null);
    }

    public DemoDataResetService(JdbcTemplate jdbcTemplate, DemoAccountService demoAccountService,
                                PurgeService purgeService, ConsumerKeyClearer quotaKeyClearer) {
        this.jdbcTemplate = jdbcTemplate;
        this.demoAccountService = demoAccountService;
        this.purgeService = purgeService;
        this.quotaKeyClearer = quotaKeyClearer;
    }

    /** 复原结果汇总 */
    public record ResetSummary(int deletedRows, int quotaKeysCleared) {
    }

    @Transactional(rollbackFor = Exception.class)
    public ResetSummary resetNow() {
        return DemoAccountService.callInTenantPreserving(TenantConstants.DEFAULT_TENANT_ID, this::doReset);
    }

    private ResetSummary doReset() {
        String configuredUsername = demoAccountService.username();
        if (StringUtils.isBlank(configuredUsername)) {
            log.info("[DemoReset] 演示用户名未配置，本次跳过");
            return new ResetSummary(0, 0);
        }
        List<Long> ids = jdbcTemplate.queryForList(
            "SELECT u.user_id FROM sys_user u "
                + "JOIN sys_user_role ur ON ur.user_id = u.user_id "
                + "JOIN sys_role r ON r.role_id = ur.role_id "
                + "WHERE u.tenant_id = ? AND u.user_name = ? AND u.del_flag = '0' "
                + "AND r.role_key = ? AND r.del_flag = '0' AND r.status = '0' AND r.tenant_id = u.tenant_id",
            Long.class, TenantConstants.DEFAULT_TENANT_ID, configuredUsername, DemoAccountService.DEMO_ROLE_KEY);
        if (ids == null || ids.isEmpty()) {
            log.info("[DemoReset] 未找到启用的演示账号（带 {} 角色），本次跳过", DemoAccountService.DEMO_ROLE_KEY);
            return new ResetSummary(0, 0);
        }
        Long userId = ids.get(0);

        // 复用助手个人清除：会话/消息/附件/记忆/偏好/通知/自动化/子任务/联网日志/文件夹 + 停子体 + 清工作区文件 + 审计匿名化
        int total = purgeService.purgeUser(TenantConstants.DEFAULT_TENANT_ID, userId);
        for (String table : EXTRA_PERSONAL_TABLES) {
            total += jdbcTemplate.update("DELETE FROM " + table + " WHERE tenant_id = ? AND user_id = ?",
                TenantConstants.DEFAULT_TENANT_ID, userId);
        }

        String day = LocalDate.now(TZ).format(DAY);
        List<String> keys = new ArrayList<>(List.of(
            String.format("t:%s:quota:turn:%s:%s", TenantConstants.DEFAULT_TENANT_ID, userId, day),
            String.format("t:%s:quota:websearch:%s:%s", TenantConstants.DEFAULT_TENANT_ID, userId, day),
            String.format("t:%s:quota:memauto:%s:%s", TenantConstants.DEFAULT_TENANT_ID, day, userId)
        ));
        // Redis 与框架表不参与业务事务：等事务提交后再清，避免「清了缓存/会话、DB 却回滚了」的不一致
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    purgeService.purgeAgentscopeSessions(TenantConstants.DEFAULT_TENANT_ID, userId);
                    clearRedisKeys(keys);
                }
            });
        } else {
            purgeService.purgeAgentscopeSessions(TenantConstants.DEFAULT_TENANT_ID, userId);
            clearRedisKeys(keys);
        }
        log.info("[DemoReset] 演示账号数据复原已执行 userId={} 清理/匿名化行数={}（Redis 与框架会话待提交后清理）", userId, total);
        return new ResetSummary(total, keys.size());
    }

    private void clearRedisKeys(List<String> keys) {
        for (String key : keys) {
            try {
                if (quotaKeyClearer != null) {
                    quotaKeyClearer.clear(key);
                } else {
                    TenantHelper.ignore(() -> {
                        RBucket<Object> bucket = RedisUtils.getClient().getBucket(key);
                        return bucket.delete();
                    });
                }
            } catch (Exception e) {
                log.warn("[DemoReset] 清 Redis 额度键失败（26h 内自然过期） key={} err={}", key, e.getMessage());
            }
        }
    }
}
