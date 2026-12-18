package com.smartdock.aibilling.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.aibilling.support.AiUsageCostSupport;
import com.smartdock.domain.AiUsage;
import com.smartdock.domain.bo.AiUsageQueryBo;
import com.smartdock.domain.vo.AiUsageVo;
import com.smartdock.mapper.AiUsageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.DateUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q22-1 成本看板账本查询（按显式租户隔离）。
 *
 * <p>与 {@code AiBillingService} 的读口保持同一查询口径（筛选条件、1 万行上限、汇总算法），
 * 但租户完全由调用方按统一 {@code TenantContext} 解析后传入，不再各自读取登录态；
 * 平台写口仍归 AiBillingService / UsageRecorder。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiUsageQueryService {

    /** 与成本总览/管理台一致的业务时区：日键按北京时间切日，不用 UTC 日期 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AiUsageMapper usageMapper;

    /** 分页查询指定租户的 AI 消耗台账 */
    public TableDataInfo<AiUsageVo> usagePage(String tenantId, AiUsageQueryBo bo, PageQuery pageQuery) {
        LambdaQueryWrapper<AiUsage> lqw = usageWrapper(bo, tenantId);
        Page<AiUsageVo> page = usageMapper.selectVoPage(pageQuery.build(), lqw);
        if (page != null && page.getRecords() != null) {
            for (AiUsageVo v : page.getRecords()) {
                v.setCostKnown(AiUsageCostSupport.isCostKnown(v.getCostAmount(), v.getPricingSnapshot()));
            }
        }
        return TableDataInfo.build(page);
    }

    /** 导出指定租户筛选全量明细（上限 1 万行防呆，与管理台对账场景一致） */
    public List<AiUsage> usageExportList(String tenantId, AiUsageQueryBo bo) {
        return usageMapper.selectList(usageWrapper(bo, tenantId).last("LIMIT 10000"));
    }

    /** 指定租户 AI 消耗统计（总量/总金额(仅 CNY)/成功率/各调用方分布/近7天每日） */
    public Map<String, Object> usageSummary(String tenantId) {
        Map<String, Object> totals = usageMapper.summarizeUsage(tenantId);
        long totalCalls = longOf(totals, "total_calls");
        long successCalls = longOf(totals, "success_calls");
        boolean costKnown = longOf(totals, "unknown_count") <= 0;
        BigDecimal totalCost = decimalOf(totals, "known_cost");

        Map<String, Long> byCaller = new LinkedHashMap<>();
        Map<String, BigDecimal> costByCaller = new LinkedHashMap<>();
        List<Map<String, Object>> callerRows = usageMapper.summarizeUsageByCaller(tenantId);
        if (callerRows != null) {
            for (Map<String, Object> row : callerRows) {
                if (row == null) {
                    continue;
                }
                Object rawCaller = row.get("caller");
                String key = StrUtil.blankToDefault(
                    rawCaller == null ? null : String.valueOf(rawCaller), "UNKNOWN");
                byCaller.put(key, longOf(row, "calls"));
                costByCaller.put(key, costOrNull(row));
            }
        }
        Map<String, BigDecimal> dailyCost = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(ZONE);
        // 按上海自然日取「含今天在内的 7 个完整日历日」：窗口下界在 SQL 里按 create_time 比较
        LocalDateTime since = today.minusDays(6).atStartOfDay();
        List<Map<String, Object>> dayRows = usageMapper.summarizeUsageDailySince(tenantId, since);
        if (dayRows != null) {
            for (Map<String, Object> row : dayRows) {
                if (row == null || row.get("day") == null) {
                    continue;
                }
                dailyCost.put(String.valueOf(row.get("day")), costOrNull(row));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalCalls", totalCalls);
        result.put("successCalls", successCalls);
        result.put("totalCost", costKnown ? totalCost.setScale(4, RoundingMode.HALF_UP) : null);
        result.put("currency", "CNY");
        result.put("costKnown", costKnown);
        result.put("successRate", totalCalls == 0 ? 0 : Math.round((double) successCalls / totalCalls * 10000) / 100.0);
        result.put("byCaller", byCaller);
        result.put("costByCaller", costByCaller);
        result.put("dailyCost", dailyCost);
        return result;
    }

    /** 聚合行的成本：存在未知成本 CNY 行、或没有已知成本 CNY 行时返回 null（与旧逐行汇总口径一致）。 */
    private static BigDecimal costOrNull(Map<String, Object> row) {
        if (longOf(row, "unknown_count") > 0 || longOf(row, "known_count") <= 0) {
            return null;
        }
        return decimalOf(row, "known_cost");
    }

    private static long longOf(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) {
            return 0L;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        return new BigDecimal(String.valueOf(v).trim()).longValue();
    }

    private static BigDecimal decimalOf(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal b) {
            return b;
        }
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        return new BigDecimal(String.valueOf(v).trim());
    }

    private LambdaQueryWrapper<AiUsage> usageWrapper(AiUsageQueryBo bo, String tenantId) {
        LambdaQueryWrapper<AiUsage> lqw = new LambdaQueryWrapper<AiUsage>()
            .eq(AiUsage::getTenantId, tenantId)
            .orderByDesc(AiUsage::getCreateTime);
        if (bo != null) {
            if (StrUtil.isNotBlank(bo.getCaller())) lqw.eq(AiUsage::getCaller, bo.getCaller());
            if (StrUtil.isNotBlank(bo.getScene())) lqw.like(AiUsage::getScene, bo.getScene());
            if (bo.getConfigId() != null) lqw.eq(AiUsage::getConfigId, bo.getConfigId());
            if (StrUtil.isNotBlank(bo.getSuccess())) lqw.eq(AiUsage::getSuccess, bo.getSuccess());
            Date begin = parseTime("beginTime", bo.getBeginTime());
            Date end = parseTime("endTime", bo.getEndTime());
            if (begin != null) lqw.ge(AiUsage::getCreateTime, begin);
            // create_time 是带毫秒的 timestamp：按秒边界补 .999，否则漏掉最后一秒
            if (end != null) lqw.le(AiUsage::getCreateTime, new Date(end.getTime() + 999));
            // Q22-1 拦截：BO 里的 tenantId 只作前端绑定载体，不参与过滤，避免请求参数直改租户
        }
        return lqw;
    }

    private Date parseTime(String field, String text) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        Date parsed = DateUtils.parseDate(text);
        if (parsed == null) {
            log.warn("AI 用量查询时间参数无法解析，已忽略该条件: {}={}", field, text);
        }
        return parsed;
    }
}
