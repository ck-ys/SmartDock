package com.smartdock.service.support;

import com.smartdock.aibilling.domain.vo.WalletReconcileCoverageVo;
import com.smartdock.aibilling.domain.vo.WalletReconcileRequestIdVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计费运营闭环 Q4（2026-12-13）：对账新增两项的过滤口径。
 *
 * <p>SQL 自带 GROUP BY，本测试钉「0/空不能进告警」——否则每晚都会发空告警，
 * 运维很快会把整条告警静音。</p>
 */
class WalletReconcileCreditUnitTest {

    @Test
    @Tag("local")
    void 覆盖缺口_只保留正数() {
        WalletReconcileCoverageVo zero = coverage("t0", 0L);
        WalletReconcileCoverageVo nul = coverage("t1", null);
        WalletReconcileCoverageVo hit = coverage("t2", 3L);

        List<WalletReconcileCoverageVo> out =
            WalletReconcileJob.filterCoverage(List.of(zero, nul, hit));

        assertThat(out).containsExactly(hit);
    }

    @Test
    @Tag("local")
    void request_id异常_只保留正数并保留明细() {
        WalletReconcileRequestIdVo dup = issue("t1", "DUP", "同一 request_id 在积分账本重复: req-9", 1L);
        WalletReconcileRequestIdVo zero = issue("t2", "NULL_ID", "积分 DEDUCT 流水缺 request_id", 0L);

        List<WalletReconcileRequestIdVo> out =
            WalletReconcileJob.filterRequestIdIssues(List.of(dup, zero));

        assertThat(out).containsExactly(dup);
        assertThat(out.get(0).getDetail()).contains("req-9");
    }

    @Test
    @Tag("local")
    void 空结果_返回空表不抛异常() {
        assertThat(WalletReconcileJob.filterCoverage(null)).isEmpty();
        assertThat(WalletReconcileJob.filterRequestIdIssues(null)).isEmpty();
    }

    private static WalletReconcileCoverageVo coverage(String tenantId, Long count) {
        WalletReconcileCoverageVo vo = new WalletReconcileCoverageVo();
        vo.setTenantId(tenantId);
        vo.setMissingCount(count);
        return vo;
    }

    private static WalletReconcileRequestIdVo issue(String tenantId, String kind, String detail, Long cnt) {
        WalletReconcileRequestIdVo vo = new WalletReconcileRequestIdVo();
        vo.setTenantId(tenantId);
        vo.setKind(kind);
        vo.setDetail(detail);
        vo.setCnt(cnt);
        return vo;
    }
}
