package com.smartdock.service.support;

import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.aibilling.domain.vo.WalletReconcileCoverageVo;
import com.smartdock.aibilling.domain.vo.WalletReconcileRequestIdVo;
import com.smartdock.config.WalletReconcileProperties;
import com.smartdock.domain.vo.WalletReconcileAssistantVo;
import com.smartdock.domain.vo.WalletReconcileChainBreakVo;
import com.smartdock.domain.vo.WalletReconcileDeductNullVo;
import com.smartdock.domain.vo.WalletReconcileNetVo;
import com.smartdock.common.text.HumanText;
import com.smartdock.mapper.WalletReconcileMapper;
import com.smartdock.shared.module.domain.ModuleEntry;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 钱包对账巡检(批C 2026-09-24 上线, 拍板 Q2:A <b>只报警不动账</b>; 批1 2026-09-25 基线配置化)。
 *
 * <p>每晚 02:30(错开 09:00 低余额扫描)执行六项只读检查:</p>
 * <ol>
 *   <li>逐钱包 余额 vs 流水净额(Σ IN - Σ OUT)——余额被绕过流水改动会在此暴露;</li>
 *   <li>流水链连续性(同钱包按 ledger_id 排序, 本笔 balance_before ≠ 前笔 balance_after);</li>
 *   <li>DEDUCT 空 biz_id 计数——biz_id 接线修复前的历史存量监控, 计数漂移即新异常;</li>
 *   <li>助手会话计费对账(批D D1-⑤ 检查④)——ASSISTANT_CHAT 成功单 vs AI_ASSISTANT_CHAT 流水,
 *       漏扣(无流水且无免扣标记)或金额不平即告警。平台转向后只查 {@code billing_state='BILLED'}
 *       且与流水子查询共用同一个日期窗口。</li>
 *   <li>两层覆盖(计费运营闭环 Q4)——成功 CNY 有成本调用至少要在积分或钱包一本账落过流水;</li>
 *   <li>request_id 卫生(Q4)——新 DEDUCT 缺号 / 同账重复 / 跨租户。</li>
 * </ol>
 *
 * <p><b>基线环境化(批1)</b>: 三项白名单从代码常量改为 {@link WalletReconcileProperties} 配置注入——
 * 开发配置带历史存量基线, 交付配置零基线=客户环境从零对账, 详见该配置类 javadoc。</p>
 *
 * <p><b>平台转向（2026-12-14）</b>：本入口属计费模块——只处理「计费开着」的租户；
 * 状态读不出来按 fail-soft 跳过本轮并记 warn。</p>
 *
 * <p>告警链: 差异 → {@link WalletAlertService#publishReconcileAlert}(事务内) →
 * WalletAlertEvent(WALLET_RECONCILE_MISMATCH) → dcs 侧 WalletAlertNoticeAdapter 同步翻译 →
 * 站内信风险分组。该字面量被 NoticeMapper.xml/NoticeServiceImpl/前端 noticePresentation
 * 硬编码过滤, 禁改字。2026-12-29 Q6.3: 同一差异内容只告一次（去重键按内容摘要，无日期），
 * 差异变化或新增时才再提醒；正文全部人话，不出现内部口令/原始错误。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WalletReconcileJob {

    /** 对账告警时区（与启动参数 -Duser.timezone=GMT+8 同口径） */
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    /** 对账 Mapper(六项检查只读 SQL) */
    private final WalletReconcileMapper reconcileMapper;
    /** 钱包告警服务(事务内发布对账告警) */
    private final WalletAlertService walletAlertService;
    /** 对账基线配置(环境化: dev 带历史存量/交付零基线) */
    private final WalletReconcileProperties reconcileProperties;
    /** 业务模块闸：只处理「计费开着」的租户（平台转向 §4/§5） */
    private final ModuleGate moduleGate;

    /**
     * 每晚 02:30 对账巡检(失败只记日志, 不抛出——定时线程抛异常只会刷屏)。
     * 批2 拍板 Q6:A: @Lock4j 跨节点互斥(范式同 NoticeOutboxRetryScanner), 防多实例双跑双告警。
     */
    @Scheduled(cron = "0 30 2 * * ?")
    @Lock4j(keys = {"'wallet-reconcile-job'"})
    @ModuleEntry("billing")
    public void reconcile() {
        try {
            List<String> openTenants;
            try {
                openTenants = moduleGate.openTenantIds(ModuleKeys.BILLING);
            } catch (ModuleGateException e) {
                // 状态读不出来：本轮跳过（fail-soft），不中断主流程
                log.warn("[WalletReconcile] 计费模块状态读取失败，跳过本轮: {}", e.getMessage());
                return;
            }
            if (openTenants.isEmpty()) {
                log.info("[WalletReconcile] 计费模块全关，跳过本轮");
                return;
            }
            Map<Long, BigDecimal> knownBalanceDiffs = reconcileProperties.getBalanceDiffs();
            Set<Long> knownChainBreakIds = reconcileProperties.getChainBreakLedgerIds();
            Map<String, Long> deductBaseline = reconcileProperties.getDeductNullBaseline();
            // 检查④的日期窗口：用量与流水子查询共用同一个起点（平台转向 §5）
            Date windowBegin = Date.from(LocalDateTime.now(BEIJING)
                .minusDays(reconcileProperties.getWindowDays()).atZone(BEIJING).toInstant());
            List<WalletReconcileNetVo> newBalanceDiffs =
                filterNewBalanceDiffs(keepOpen(openTenants, reconcileMapper.selectWalletNet(),
                    WalletReconcileNetVo::getTenantId), knownBalanceDiffs);
            List<WalletReconcileChainBreakVo> newBreaks =
                filterNewChainBreaks(keepOpen(openTenants, reconcileMapper.selectChainBreaks(),
                    WalletReconcileChainBreakVo::getTenantId), knownChainBreakIds);
            List<WalletReconcileDeductNullVo> newDeductNulls =
                filterNewDeductNulls(keepOpen(openTenants, reconcileMapper.selectDeductNullByTenant(),
                    WalletReconcileDeductNullVo::getTenantId), deductBaseline);
            List<WalletReconcileAssistantVo> assistantDiffs =
                filterNewAssistantDiffs(keepOpen(openTenants,
                    reconcileMapper.selectAssistantUsageLedgerDiff(windowBegin), WalletReconcileAssistantVo::getTenantId));
            // 计费运营闭环 Q4：两层覆盖 + request_id 卫生（只查两层账本起点之后的新数据）。
            // 单独兜异常：旧库未迁移/新 SQL 失败不应让余额、链断裂等既有告警一起哑掉。
            List<WalletReconcileCoverageVo> coverageDiffs = List.of();
            List<WalletReconcileRequestIdVo> idIssues = List.of();
            String requestIdCheckNote;
            try {
                Date requestIdSince = reconcileMapper.selectRequestIdSince();
                if (requestIdSince == null) {
                    requestIdCheckNote = "跳过（尚无带 request_id 且能对上用量单据的流水）";
                } else {
                    coverageDiffs = filterCoverage(keepOpen(openTenants,
                        reconcileMapper.selectCoverageMissing(requestIdSince), WalletReconcileCoverageVo::getTenantId));
                    idIssues = filterRequestIdIssues(keepOpen(openTenants,
                        reconcileMapper.selectRequestIdIssues(requestIdSince), WalletReconcileRequestIdVo::getTenantId));
                    requestIdCheckNote = "通过";
                }
            } catch (Exception e) {
                requestIdCheckNote = "不可用（见错误日志）";
                log.error("[WalletReconcile] 两层覆盖/request_id 检查不可用，其它对账照常", e);
            }
            if (newBalanceDiffs.isEmpty() && newBreaks.isEmpty() && newDeductNulls.isEmpty()
                && assistantDiffs.isEmpty() && coverageDiffs.isEmpty() && idIssues.isEmpty()) {
                log.info("[WalletReconcile] 对账通过: 余额净额一致/链连续/DEDUCT空biz_id与基线一致/两层覆盖与 request_id 卫生: {}", requestIdCheckNote);
                return;
            }
            // 按租户聚合差异明细与计数, 一租户一条告警(extra 计数同桶, 不掺别租户)
            Map<String, List<String>> tenantFindings = new LinkedHashMap<>();
            Map<String, Integer> tenantBalanceDiffs = new LinkedHashMap<>();
            Map<String, Integer> tenantChainBreaks = new LinkedHashMap<>();
            Map<String, Integer> tenantDeductNulls = new LinkedHashMap<>();
            Map<String, Integer> tenantAssistantDiffs = new LinkedHashMap<>();
            Map<String, Integer> tenantCoverageDiffs = new LinkedHashMap<>();
            Map<String, Integer> tenantIdIssues = new LinkedHashMap<>();
            for (WalletReconcileNetVo row : newBalanceDiffs) {
                BigDecimal diff = row.getBalanceAmount().subtract(row.getLedgerNet());
                // 2026-10-30 题4：金额走人话格式化（10.0000 → 10.00；分以下差额保留位数，别报「差 0.00」）
                addFinding(tenantFindings, tenantBalanceDiffs, row.getTenantId(), String.format(
                    "钱包 %d 余额 %s 元，与流水净额差 %s 元（已登记的历史差额 %s 元）", row.getWalletId(),
                    HumanText.money(row.getBalanceAmount()), HumanText.money(diff),
                    HumanText.money(knownBalanceDiffs.getOrDefault(row.getWalletId(), BigDecimal.ZERO))));
            }
            for (WalletReconcileChainBreakVo row : newBreaks) {
                addFinding(tenantFindings, tenantChainBreaks, row.getTenantId(), String.format(
                    "流水链断裂：流水 #%d 期初 %s 元 ≠ 前一笔期末 %s 元", row.getLedgerId(),
                    HumanText.money(row.getBalanceBefore()), HumanText.money(row.getPrevAfter())));
            }
            for (WalletReconcileDeductNullVo row : newDeductNulls) {
                addFinding(tenantFindings, tenantDeductNulls, row.getTenantId(), String.format(
                    "扣费流水缺少业务单号 %d 条（已登记的历史条数 %d 条）", row.getNullBizCount(),
                    deductBaseline.getOrDefault(row.getTenantId(), 0L)));
            }
            for (WalletReconcileAssistantVo row : assistantDiffs) {
                addFinding(tenantFindings, tenantAssistantDiffs, row.getTenantId(), String.format(
                    "助手计费不平：单据 %d 笔、漏扣 %d 笔、外币免扣 %d 笔；单据合计 %s 元，流水合计 %s 元",
                    row.getUsageCount(), row.getDeductMissing(),
                    row.getNonCnyExempt() == null ? 0 : row.getNonCnyExempt(),
                    HumanText.money(row.getUsageSum()), HumanText.money(row.getLedgerSum())));
            }
            for (WalletReconcileCoverageVo row : coverageDiffs) {
                addFinding(tenantFindings, tenantCoverageDiffs, row.getTenantId(), String.format(
                    "扣费记账缺口：%d 笔成功调用在积分和钱包两边都找不到流水（可能两边都没扣）",
                    row.getMissingCount()));
            }
            for (WalletReconcileRequestIdVo row : idIssues) {
                addFinding(tenantFindings, tenantIdIssues, row.getTenantId(),
                    humanizeRequestIdDetail(row.getDetail()) + "：" + row.getCnt() + " 条");
            }
            tenantFindings.keySet().forEach(tenantId -> walletAlertService.publishReconcileAlert(
                tenantId, "钱包对账发现新差异",
                "对账发现以下差异（只提醒，不会自动改账，请核查）：\n" + String.join("\n", tenantFindings.get(tenantId)),
                Map.of("balanceDiffs", tenantBalanceDiffs.getOrDefault(tenantId, 0),
                    "chainBreaks", tenantChainBreaks.getOrDefault(tenantId, 0),
                    "deductNullTenants", tenantDeductNulls.getOrDefault(tenantId, 0),
                    "assistantDiffs", tenantAssistantDiffs.getOrDefault(tenantId, 0),
                    "coverageDiffs", tenantCoverageDiffs.getOrDefault(tenantId, 0),
                    "requestIdIssues", tenantIdIssues.getOrDefault(tenantId, 0))));
            log.warn("[WalletReconcile] 对账发现白名单外差异: 余额差额钱包 {} 个/链断裂 {} 笔/DEDUCT空biz_id租户 {} 个/助手计费不平 {} 个/两层覆盖缺口 {} 个/request_id 异常 {} 条, 已告警",
                newBalanceDiffs.size(), newBreaks.size(), newDeductNulls.size(), assistantDiffs.size(),
                coverageDiffs.size(), idIssues.size());
        } catch (Exception e) {
            log.error("[WalletReconcile] 对账巡检执行失败", e);
        }
    }

    /**
     * 只保留计费模块开着的租户（检查①②③④的读 SQL 都是跨租户聚合，过滤在 Java 侧统一做）。
     */
    private static <T> List<T> keepOpen(List<String> openTenants, List<T> rows, Function<T, String> tenantOf) {
        List<T> kept = new ArrayList<>();
        if (rows == null) {
            return kept;
        }
        for (T row : rows) {
            if (openTenants.contains(tenantOf.apply(row))) {
                kept.add(row);
            }
        }
        return kept;
    }

    /** 差额为 0 不是发现; 基线钱包差额与基线一致静默, 漂移(含归零回正)算新差异。 */
    static List<WalletReconcileNetVo> filterNewBalanceDiffs(List<WalletReconcileNetVo> rows,
                                                            Map<Long, BigDecimal> knownBalanceDiffs) {
        List<WalletReconcileNetVo> findings = new ArrayList<>();
        for (WalletReconcileNetVo row : rows) {
            BigDecimal diff = row.getBalanceAmount().subtract(row.getLedgerNet());
            if (diff.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            BigDecimal known = knownBalanceDiffs.get(row.getWalletId());
            if (known == null || known.compareTo(diff) != 0) {
                findings.add(row);
            }
        }
        return findings;
    }

    /** 白名单内的历史断裂行静默, 新断裂行全报。 */
    static List<WalletReconcileChainBreakVo> filterNewChainBreaks(List<WalletReconcileChainBreakVo> rows,
                                                                  Set<Long> knownChainBreakIds) {
        return rows.stream()
            .filter(row -> !knownChainBreakIds.contains(row.getLedgerId()))
            .toList();
    }

    /** 计数与基线一致静默; 漂移(增加=新漏单, 减少=存量被改动)都算新异常; 基线租户从结果集消失=一次性清零反向兜底。 */
    static List<WalletReconcileDeductNullVo> filterNewDeductNulls(List<WalletReconcileDeductNullVo> rows,
                                                                  Map<String, Long> deductBaseline) {
        List<WalletReconcileDeductNullVo> findings = new ArrayList<>();
        Set<String> presentTenants = new HashSet<>();
        for (WalletReconcileDeductNullVo row : rows) {
            presentTenants.add(row.getTenantId());
            long baseline = deductBaseline.getOrDefault(row.getTenantId(), 0L);
            if (row.getNullBizCount() != baseline) {
                findings.add(row);
            }
        }
        // 基线租户从结果集消失=存量被一次性清零(GROUP BY 不产 count=0 行), 反向比对兜住
        for (Map.Entry<String, Long> entry : deductBaseline.entrySet()) {
            if (!presentTenants.contains(entry.getKey())) {
                WalletReconcileDeductNullVo vanished = new WalletReconcileDeductNullVo();
                vanished.setTenantId(entry.getKey());
                vanished.setNullBizCount(0L);
                findings.add(vanished);
            }
        }
        return findings;
    }

    /**
     * 检查④(批D D1-⑤): 漏扣>0 / 单据流水金额不平(同精度比对) / 非本币免扣>0(敞口可见) 即发现;
     * 该维全新无历史基线。平台转向后 SQL 只统计 billing_state='BILLED' 的窗口内用量——
     * PAUSED 行（计费关闭期间的免费用量）永远不算漏扣，计费重开后不会每晚重复告警。
     */
    static List<WalletReconcileAssistantVo> filterNewAssistantDiffs(List<WalletReconcileAssistantVo> rows) {
        List<WalletReconcileAssistantVo> findings = new ArrayList<>();
        for (WalletReconcileAssistantVo row : rows) {
            if (row.getDeductMissing() != null && row.getDeductMissing() > 0) {
                findings.add(row);
                continue;
            }
            if (row.getNonCnyExempt() != null && row.getNonCnyExempt() > 0) {
                findings.add(row);
                continue;
            }
            if (row.getUsageSum() != null && row.getLedgerSum() != null
                && row.getUsageSum().compareTo(row.getLedgerSum()) != 0) {
                findings.add(row);
            }
        }
        return findings;
    }

    /** Q4 检查⑤：SQL 已按 GROUP BY 出缺口租户；空/0 防御性过滤，保证 0 不告警。 */
    static List<WalletReconcileCoverageVo> filterCoverage(List<WalletReconcileCoverageVo> rows) {
        if (rows == null) {
            return List.of();
        }
        return rows.stream()
            .filter(row -> row.getMissingCount() != null && row.getMissingCount() > 0)
            .toList();
    }

    /**
     * Q6.1: request_id 检查明细兜底人话化——旧模板/SQL 若带内部口令或字段名，进通知前统一替换，
     * 保证用户看到的是「扣费流水」「请求编号」「业务单号」。SQL 本身也已同步改成人话（双保险）。
     */
    static String humanizeRequestIdDetail(String detail) {
        if (detail == null || detail.isBlank()) {
            return "流水请求编号异常";
        }
        String text = detail.replace("DEDUCT", "扣费")
            .replace("request_id", "请求编号")
            .replace("biz_id", "业务单号");
        // 旧模板里英文词两侧带空格（「积分 DEDUCT 流水」），替换后收拢中文之间的空格
        return text.replaceAll("(?<=[\\u4e00-\\u9fa5]) +(?=[\\u4e00-\\u9fa5])", "");
    }

    /** Q4 检查⑥：null/0 防御性过滤；每条正数异常都要进告警正文。 */
    static List<WalletReconcileRequestIdVo> filterRequestIdIssues(List<WalletReconcileRequestIdVo> rows) {
        if (rows == null) {
            return List.of();
        }
        return rows.stream()
            .filter(row -> row.getCnt() != null && row.getCnt() > 0)
            .toList();
    }

    private static void addFinding(Map<String, List<String>> tenantFindings, Map<String, Integer> counter,
                                   String tenantId, String line) {
        tenantFindings.computeIfAbsent(tenantId, k -> new ArrayList<>()).add(line);
        counter.merge(tenantId, 1, Integer::sum);
    }
}
