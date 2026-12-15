package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.smartdock.aibilling.domain.vo.WalletReconcileCoverageVo;
import com.smartdock.aibilling.domain.vo.WalletReconcileRequestIdVo;
import com.smartdock.domain.vo.WalletReconcileAssistantVo;
import com.smartdock.domain.vo.WalletReconcileChainBreakVo;
import com.smartdock.domain.vo.WalletReconcileDeductNullVo;
import com.smartdock.domain.vo.WalletReconcileNetVo;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * 钱包对账巡检 Mapper(批C 2026-09-24): 六项只读检查的自定义聚合 SQL。
 *
 * <p>钱包/流水表同属跨租户管理(定时线程无租户上下文), 与
 * {@link TenantWalletMapper} 一致关闭租户拦截器; SQL 在
 * resources/mapper/smartdock/WalletReconcileMapper.xml。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface WalletReconcileMapper {

    /**
     * 检查①: 逐钱包 余额 vs 流水净额(Σ IN - Σ OUT)。
     */
    List<WalletReconcileNetVo> selectWalletNet();

    /**
     * 检查②: 流水链断裂行(同钱包按 ledger_id 排序, balance_before ≠ 前笔 balance_after)。
     */
    List<WalletReconcileChainBreakVo> selectChainBreaks();

    /**
     * 检查③: 按租户统计 DEDUCT 且 biz_id 为空的流水条数(监控修复前存量是否被突破)。
     */
    List<WalletReconcileDeductNullVo> selectDeductNullByTenant();

    /**
     * 检查④(批D D1-⑤): 助手会话计费对账——ASSISTANT_CHAT 成功单 vs AI_ASSISTANT_CHAT 流水
     * (漏扣异常数 + 双方金额合计, 金额按坑68 同精度四舍五入到 4 位比对)。
     *
     * <p>平台转向 §5：只统计 {@code billing_state='BILLED'} 的用量（PAUSED 永远不算漏扣），
     * 用量与流水子查询共用同一个日期窗口起点。</p>
     *
     * @param beginTime 日期窗口起点（用量 create_time 与流水 create_time 都按它过滤）
     */
    List<WalletReconcileAssistantVo> selectAssistantUsageLedgerDiff(@Param("beginTime") Date beginTime);

    /**
     * 两层账本起点（计费运营闭环 Q4）：两张账本最早一条能对上 usage 的流水时间
     * （request_id = 'req-'||usage_id）。旧格式独立雪花号不锚定起点；历史 NULL 行不追；
     * null=还没有两层数据，跳过两项检查。
     */
    Date selectRequestIdSince();

    /**
     * 检查⑤（Q4）：成功、CNY、有成本（cost>0）、未标有意免扣的 usage，在积分与钱包两本账
     * 都找不到 request_id='req-'||usage_id 的流水——按租户返回缺口笔数。
     */
    List<WalletReconcileCoverageVo> selectCoverageMissing(@Param("since") Date since);

    /**
     * 检查⑥（Q4）：request_id 卫生——新 DEDUCT 流水缺 request_id、同一 request_id 在
     * 同一本账重复、同一 request_id 跨租户。
     */
    List<WalletReconcileRequestIdVo> selectRequestIdIssues(@Param("since") Date since);
}
