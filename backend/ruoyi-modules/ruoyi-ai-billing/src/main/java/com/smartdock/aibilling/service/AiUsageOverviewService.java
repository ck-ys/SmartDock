package com.smartdock.aibilling.service;

import cn.hutool.core.util.StrUtil;
import com.smartdock.aibilling.domain.vo.AiUsageByOperatorRowVo;
import com.smartdock.aibilling.domain.vo.AiUsageByOperatorVo;
import com.smartdock.aibilling.domain.vo.AiUsageOverviewVo;
import com.smartdock.mapper.AiUsageAnalysisMapper;
import com.smartdock.service.support.AiUsageAnalysisService;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Q4-1 成本可见性（成本看板默认开、只记不拦）。
 *
 * <p>与计费模块开关解耦：无论计费开不开，统计接口都照常返回用量与估算成本；
 * {@code billingEnabled} 只是把计费模块实际开关如实带出去。</p>
 *
 * <p>角色分层（权限串与菜单 SQL 同步）：</p>
 * <ul>
 *   <li>普通成员（{@code smartdock:usage:view}）：只看本人（operator_id = 当前 userId）；</li>
 *   <li>租户管理员/owner（{@code smartdock:usage:tenant}）：看本租户全员（含 operator_id 空桶）；</li>
 *   <li>平台管理员（{@code smartdock:usage:platform} 或 {@link PermissionService#isPlatformAdmin}）：
 *       可按选中 tenantId 查看同一汇总，缺省用当前登录租户。</li>
 * </ul>
 *
 * <p>越权一律 403：普通成员查别人、非平台角色传其它租户 tenantId。</p>
 */
@Service
public class AiUsageOverviewService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String PERM_VIEW = "smartdock:usage:view";
    private static final String PERM_TENANT = "smartdock:usage:tenant";
    private static final String PERM_PLATFORM = "smartdock:usage:platform";
    private static final String SUPER_PERM = "*:*:*";
    private static final String SYSTEM_OPERATOR_NAME = "系统/未归属";

    private final AiUsageAnalysisMapper analysisMapper;
    private final PermissionService permissionService;
    private final BillingGate billingGate;
    private final TenantContext tenantContext;

    /** Spring 注入统一租户上下文（含租户停用/到期校验） */
    @Autowired
    public AiUsageOverviewService(AiUsageAnalysisMapper analysisMapper, PermissionService permissionService,
                                  BillingGate billingGate, TenantContext tenantContext) {
        this.analysisMapper = analysisMapper;
        this.permissionService = permissionService;
        this.billingGate = billingGate;
        this.tenantContext = tenantContext;
    }

    /** 兼容既有纯单测：保留统一解析但无租户表校验 */
    public AiUsageOverviewService(AiUsageAnalysisMapper analysisMapper, PermissionService permissionService,
                                  BillingGate billingGate) {
        this(analysisMapper, permissionService, billingGate, new TenantContext(permissionService));
    }

    /**
     * 今日 / 本自然月概览。
     *
     * @param requestedTenantId 平台管理员可选：查看哪个租户；其他角色传别的租户会 403
     */
    public AiUsageOverviewVo overview(String requestedTenantId) {
        Scope scope = resolveScope(requestedTenantId, null);
        LocalDate today = LocalDate.now(ZONE);
        LocalDate monthStart = today.withDayOfMonth(1);
        Date todayBegin = Date.from(today.atStartOfDay(ZONE).toInstant());
        Date todayEnd = Date.from(today.plusDays(1).atStartOfDay(ZONE).toInstant());
        Date monthBegin = Date.from(monthStart.atStartOfDay(ZONE).toInstant());
        Date monthEnd = Date.from(monthStart.plusMonths(1).atStartOfDay(ZONE).toInstant());

        Map<String, Object> row = analysisMapper.selectUsageOverview(scope.tenantId(), scope.operatorId(),
            todayBegin, todayEnd, monthBegin, monthEnd);
        AiUsageOverviewVo vo = new AiUsageOverviewVo();
        vo.setTodayTokens(longOf(row, "today_tokens"));
        long todayUnknown = longOf(row, "today_unknown_count");
        vo.setTodayCostKnown(todayUnknown <= 0);
        vo.setTodayCostAmount(todayUnknown > 0 ? null : decimalOf(row, "today_known_cost"));
        long monthUnknown = longOf(row, "month_unknown_count");
        vo.setMonthCostKnown(monthUnknown <= 0);
        vo.setMonthCostAmount(monthUnknown > 0 ? null : decimalOf(row, "month_known_cost"));
        vo.setBillingEnabled(billingGate.isOpen(scope.tenantId()));
        return vo;
    }

    /**
     * 按人汇总（含 operator_id 为空的系统/未归属桶）。
     *
     * @param requestedTenantId 平台管理员可选：查看哪个租户
     * @param operatorId        可选过滤；普通成员传别人 403，不传强制本人
     * @param beginDate         起始日（yyyy-MM-dd，缺省/非法回退近 30 天）
     * @param endDate           结束日（yyyy-MM-dd）
     */
    public AiUsageByOperatorVo byOperator(String requestedTenantId, Long operatorId,
                                          String beginDate, String endDate) {
        Scope scope = resolveScope(requestedTenantId, operatorId);
        AiUsageAnalysisService.Range range = AiUsageAnalysisService.parseRange(beginDate, endDate);
        List<Map<String, Object>> rows = analysisMapper.selectUsageByOperator(scope.tenantId(),
            scope.operatorId(), range.beginAt(), range.endExclAt());
        List<AiUsageByOperatorRowVo> out = new ArrayList<>(rows == null ? 0 : rows.size());
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                out.add(toOperatorRow(row));
            }
        }
        AiUsageByOperatorVo vo = new AiUsageByOperatorVo();
        vo.setRows(out);
        vo.setTotal(out.size());
        // Q5.7：回显实际统计窗口（缺省近 30 天）与调用合计，供前端标注并与明细对账
        vo.setBeginDate(range.begin().toString());
        vo.setEndDate(range.end().toString());
        vo.setWindowDays(ChronoUnit.DAYS.between(range.begin(), range.end()) + 1);
        vo.setCallsTotal(out.stream().mapToLong(AiUsageByOperatorRowVo::getCalls).sum());
        return vo;
    }

    private static AiUsageByOperatorRowVo toOperatorRow(Map<String, Object> row) {
        AiUsageByOperatorRowVo vo = new AiUsageByOperatorRowVo();
        Long opId = longOrNull(row == null ? null : row.get("operator_id"));
        vo.setOperatorId(opId);
        String name = row == null || row.get("operator_name") == null
            ? null : String.valueOf(row.get("operator_name")).trim();
        if (StrUtil.isBlank(name)) {
            name = opId == null ? SYSTEM_OPERATOR_NAME : "用户 " + opId;
        }
        vo.setOperatorName(name);
        vo.setCalls(longOf(row, "calls"));
        vo.setTokens(longOf(row, "tokens"));
        long unknown = longOf(row, "unknown_count");
        vo.setCostKnown(unknown <= 0);
        vo.setCostAmount(unknown > 0 ? null : decimalOf(row, "known_cost"));
        return vo;
    }

    /**
     * 解析当前登录人的可查看范围并校验越权。
     */
    private Scope resolveScope(String requestedTenantId, Long requestedOperatorId) {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        Set<String> perms = permissionService.getMenuPermission(userId);
        boolean platform = Boolean.TRUE.equals(permissionService.isPlatformAdmin(userId))
            || hasPerm(perms, PERM_PLATFORM) || hasPerm(perms, SUPER_PERM);
        boolean tenant = platform || hasPerm(perms, PERM_TENANT);
        boolean view = tenant || hasPerm(perms, PERM_VIEW);
        if (!view) {
            throw new ServiceException("无权查看用量与成本", 403);
        }

        // Q22-1：目标租户统一走 TenantContext（平台管理员选中租户/动态租户优先，非平台强制登录租户，
        // 租户停用或到期拒绝）；平台标识沿用本服务「isPlatformAdmin 或 usage:platform/通配」的跨租户权限口径
        String targetTenant = tenantContext.resolveTenantId(requestedTenantId, platform);
        Long operatorFilter;
        if (platform) {
            operatorFilter = requestedOperatorId;
        } else if (tenant) {
            operatorFilter = requestedOperatorId;
        } else {
            if (requestedOperatorId != null && !requestedOperatorId.equals(userId)) {
                throw new ServiceException("无权查看其他成员的用量与成本", 403);
            }
            operatorFilter = userId;
        }
        if (StrUtil.isBlank(targetTenant)) {
            throw new ServiceException("租户上下文缺失，无法查看用量与成本", 403);
        }
        return new Scope(targetTenant, operatorFilter);
    }

    private static boolean hasPerm(Set<String> perms, String perm) {
        return perms != null && perms.contains(perm);
    }

    private static long longOf(Map<String, Object> row, String key) {
        Long v = longOrNull(row == null ? null : row.get(key));
        return v == null ? 0L : v;
    }

    private static Long longOrNull(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return new BigDecimal(String.valueOf(v).trim()).longValue();
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal decimalOf(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        if (v instanceof BigDecimal d) {
            return d.setScale(4, RoundingMode.HALF_UP);
        }
        return new BigDecimal(String.valueOf(v).trim()).setScale(4, RoundingMode.HALF_UP);
    }

    /** 解析后的数据范围：目标租户 + 操作人过滤（null=全员） */
    private record Scope(String tenantId, Long operatorId) {
    }
}
