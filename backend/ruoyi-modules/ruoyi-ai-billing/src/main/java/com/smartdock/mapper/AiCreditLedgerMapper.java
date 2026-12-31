package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.aibilling.domain.vo.TankDeductionVo;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * AI 积分流水 Mapper（五需求批 R5）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}：计费装饰器在反应式线程落账
 * 无登录租户上下文，全部谓词显式带 tenantId（钱包 Mapper 同款口径）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AiCreditLedgerMapper extends BaseMapperPlus<AiCreditLedger, AiCreditLedger> {

    /**
     * DEDUCT 行按来源列求和（一次查询拿周池/窗口两本账共用）：since 起的
     * weekly_credits 与 tank_credits 总量 + 窗口内最早一笔时间（窗口恢复时刻的锚点，
     * dspro P1-2：恒等式 now-(now-h) 永远算不出真实恢复时长）。周池=每 7 天滚动周期起，窗口=now-5h 起。
     * 六审回修（dspro P1-2 续）：oldest 只锚 weekly 来源行——纯 tank 行（周池尽后走加油包）
     * 不限窗，混入锚点会把恢复时长话术低估到最长一个窗口（FILTER 须 PG9.4+）。
     */
    @Select("SELECT COALESCE(SUM(weekly_credits), 0) AS weekly, COALESCE(SUM(tank_credits), 0) AS tank,"
        + " MIN(create_time) FILTER (WHERE weekly_credits > 0) AS oldest"
        + " FROM ai_credit_ledger"
        + " WHERE tenant_id = #{tenantId} AND biz_type = 'DEDUCT' AND create_time >= #{since}")
    Map<String, Object> sumDeductSince(@Param("tenantId") String tenantId, @Param("since") java.util.Date since);

    /**
     * 2026-12-31 定价优化 Q4：某租户全部加油包发放批次（可用余额 FIFO 分配 + 30 天临期提醒共用）。
     * 按发放时间升序、id 兜底稳定顺序；expires_at 为 NULL 的存量 BOOST 行由分配器按不过期处理。
     */
    @Select("SELECT id, tenant_id, biz_type, credits, create_time, expires_at FROM ai_credit_ledger"
        + " WHERE tenant_id = #{tenantId} AND biz_type = 'BOOST'"
        + " ORDER BY create_time ASC, id ASC")
    List<AiCreditLedger> selectBoostGrants(@Param("tenantId") String tenantId);

    /**
     * 2026-12-31 定价优化 Q4：某租户 tank 消耗事件流（时间线重放用）。
     * 只取发生时刻与从加油包扣的积分；按时间升序、id 兜底，保证同刻扣费顺序稳定。
     */
    @Select("SELECT create_time, tank_credits AS credits FROM ai_credit_ledger"
        + " WHERE tenant_id = #{tenantId} AND biz_type = 'DEDUCT' AND tank_credits > 0"
        + " ORDER BY create_time ASC, id ASC")
    List<TankDeductionVo> selectTankDeductions(@Param("tenantId") String tenantId);

    /** 幂等键存在性（计费重放短路判定） */
    @Select("SELECT COUNT(*) FROM ai_credit_ledger WHERE idempotency_key = #{key}")
    int existsByIdempotencyKey(@Param("key") String key);

    /**
     * 同租户积分结算串行化（两层账本批 dspro P1-1）：周池/加油包余量是
     * 「先读 summary 再插入 DEDUCT」的 check-then-act，无锁并发会各自读到同一余量、
     * 双双全额扣成功（超扣后账本显示已超上限）。事务级 advisory 锁，随事务提交释放。
     */
    @Select("SELECT pg_advisory_xact_lock(hashtextextended('ai-credit:' || #{tenantId}, 0))")
    String lockTenantCredit(@Param("tenantId") String tenantId);

    /** 近 N 条流水（用户侧明细弹层）。
     *  六审回修（glm53flash 视觉）：create_time 与雪花 id 在补数据/时钟修正场景可能脱序，
     *  对账视图按业务时间排——id 仅作次序稳定器 */
    @Select("SELECT * FROM ai_credit_ledger WHERE tenant_id = #{tenantId} ORDER BY create_time DESC, id DESC LIMIT #{limit}")
    List<AiCreditLedger> recentOf(@Param("tenantId") String tenantId, @Param("limit") int limit);

    /**
     * 幂等插入（六审回修 dspro P0-1 方案A 前置）：deduct 并入 usage 落账事务后，
     * 不能再用 catch(DuplicateKeyException) 吸收重放——PG 同事务内唯一冲突会把事务置
     * aborted，usage 插入也随之 25P02 回滚。改 ON CONFLICT 消化（须带部分索引的
     * WHERE 谓词才能命中 uk_credit_ledger_idem）。返回 0=重放被吸收。
     *
     * <p>额度三级管控批（Q17=1）起多三列快照（model_name / credit_multiplier / unit_price）；
     * 2026-12-31 定价优化 Q4 起多一列 expires_at（仅 BOOST 行有值，DEDUCT 恒 NULL）：
     * <b>显式列 INSERT，不许改成 INSERT ... SELECT *</b>——列序一变就静默错位。</p>
     */
    @Insert("INSERT INTO ai_credit_ledger (id, tenant_id, biz_type, credits, weekly_credits, tank_credits,"
        + " scene, remark, idempotency_key, request_id, automation_run_id, create_by, create_time,"
        + " model_name, credit_multiplier, unit_price, expires_at)"
        + " VALUES (#{id}, #{tenantId}, #{bizType}, #{credits}, #{weeklyCredits}, #{tankCredits},"
        + " #{scene}, #{remark}, #{idempotencyKey}, #{requestId}, #{automationRunId}, #{createBy}, #{createTime},"
        + " #{modelName}, #{creditMultiplier}, #{unitPrice}, #{expiresAt})"
        + " ON CONFLICT (idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING")
    int insertIgnoreIdem(AiCreditLedger row);

    /**
     * 业务批8 Q6 双视角流水：批量查用户昵称（消耗人列）。sys_user 跨租户查询——
     * 本 Mapper 类级 @InterceptorIgnore(tenantLine) 使本方法不受租户插件拦截；
     * 不过滤 del_flag（已删用户的流水也要能显示是谁）。
     * E2E 实锤修复（2026-10-14）：PG 把不带引号的别名折成小写（userId→userid），
     * nickNameMap 按 "userId" 取键恒 null，消耗人列全程回退「用户 N」——别名必须加引号。
     */
    @Select("<script>SELECT user_id AS \"userId\", nick_name AS \"nickName\" FROM sys_user"
        + " WHERE user_id IN <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach></script>")
    List<Map<String, Object>> selectNickNames(@Param("ids") Collection<Long> ids);

    /** 业务批8 Q6：近 since 起该租户有流水的操作人（按人筛选下拉数据源；dspro P2-6 上限防大租户全量） */
    @Select("SELECT DISTINCT l.create_by FROM ai_credit_ledger l"
        + " WHERE l.tenant_id = #{tenantId} AND l.create_by IS NOT NULL AND l.create_time >= #{since}"
        + " LIMIT 200")
    List<Long> distinctOperators(@Param("tenantId") String tenantId, @Param("since") java.util.Date since);

    // ---------------------------------------------------------------- 计费批 Q8/Q9：自动化预算与导出

    /** 某条自动化（按运行号集合）在窗口内已扣积分合计（周池+加油包） */
    @Select("<script>SELECT COALESCE(SUM(credits), 0) FROM ai_credit_ledger"
        + " WHERE tenant_id = #{tenantId} AND biz_type = 'DEDUCT'"
        + " AND automation_run_id IN <foreach collection='runIds' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + "</script>")
    long sumCreditsByRunIds(@Param("tenantId") String tenantId,
                            @Param("runIds") Collection<Long> runIds);

    /** 单次运行实际扣了多少积分（预付层口径；纯钱包租户为 0） */
    @Select("SELECT COALESCE(SUM(credits), 0) FROM ai_credit_ledger"
        + " WHERE tenant_id = #{tenantId} AND biz_type = 'DEDUCT' AND automation_run_id = #{runId}")
    long sumCreditsByRunId(@Param("tenantId") String tenantId, @Param("runId") Long runId);

    /** 导出用：按运行号分组给每行「套餐积分」 */
    @Select("<script>SELECT automation_run_id AS \"runId\", COALESCE(SUM(credits), 0) AS credits"
        + " FROM ai_credit_ledger WHERE tenant_id = #{tenantId} AND biz_type = 'DEDUCT'"
        + " AND automation_run_id IN <foreach collection='runIds' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + " GROUP BY automation_run_id</script>")
    List<Map<String, Object>> sumGroupedByRunIds(@Param("tenantId") String tenantId,
                                                 @Param("runIds") Collection<Long> runIds);
}
