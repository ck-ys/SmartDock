package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantActionLogVo;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * 助手动作账本 Mapper（批G G3）。幂等键唯一索引=双发防线（@RepeatSubmit 替代件）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantActionMapper extends BaseMapper<AssistantAction> {

    /** 账本落行（幂等键冲突=同键重试，DO NOTHING 后由 service 读回原行判定）；
     *  三批③：多落 release_mode（confirm/once/auto/allow；历史/拒绝行为空）；
     *  Q22-1⑤：多落真实操作人/登录租户/目标租户/平台管理员标记（跨租户写操作留痕） */
    @Insert("INSERT INTO assistant_action (id, tenant_id, user_id, run_id, thread_id, tool_name, args_json,"
        + " status, idempotency_key, release_mode, operator_name, login_tenant_id, target_tenant_id,"
        + " platform_admin, create_time) VALUES (#{a.id}, #{a.tenantId}, #{a.userId}, #{a.runId},"
        + " #{a.threadId}, #{a.toolName}, #{a.argsJson}, #{a.status}, #{a.idempotencyKey}, #{a.releaseMode},"
        + " #{a.operatorName}, #{a.loginTenantId}, #{a.targetTenantId}, #{a.platformAdmin}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (idempotency_key) DO NOTHING")
    int insertIgnoreKey(@Param("a") AssistantAction action);

    /** 拒绝留痕行（G1 乙类#2）：多带 result_summary（拒绝原因）；幂等键=双发防线；
     *  Q22-1⑤：同步落目标租户与可选留痕字段（旧调用方 trace 为空时落 null，查询侧回退） */
    @Insert("INSERT INTO assistant_action (id, tenant_id, user_id, run_id, thread_id, tool_name,"
        + " status, result_summary, idempotency_key, operator_name, login_tenant_id, target_tenant_id,"
        + " platform_admin, create_time) VALUES (#{a.id}, #{a.tenantId}, #{a.userId}, #{a.runId},"
        + " #{a.threadId}, #{a.toolName}, #{a.status}, #{a.resultSummary}, #{a.idempotencyKey},"
        + " #{a.operatorName}, #{a.loginTenantId}, #{a.targetTenantId}, #{a.platformAdmin}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (idempotency_key) DO NOTHING")
    int insertRejected(@Param("a") AssistantAction action);

    /** 幂等键读回（重试判定：DONE=回执复述；EXECUTING=拒绝重复触发） */
    @Select("SELECT * FROM assistant_action WHERE idempotency_key=#{key}")
    AssistantAction selectByKey(@Param("key") String key);

    /** 状态流转（EXECUTING→DONE/FAILED；PENDING→REJECTED） */
    @Update("UPDATE assistant_action SET status=#{status}, result_summary=#{summary}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id}")
    int mark(@Param("id") Long id, @Param("status") String status, @Param("summary") String summary);

    /** 按 run 查账本（断线重连恢复数据源，spec §18 action/list） */
    @Select("SELECT * FROM assistant_action WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND (#{runId}::varchar IS NULL OR run_id=#{runId}) AND (#{threadId}::varchar IS NULL OR thread_id=#{threadId})"
        + " ORDER BY id DESC LIMIT 100")
    List<AssistantAction> selectForUser(@Param("tenantId") String tenantId,
        @Param("userId") Long userId, @Param("runId") String runId, @Param("threadId") String threadId);

    /** 保留期清理：action>180 天分批物理删（归档=删除前计数进 job 日志，P2 冷备） */
    @Delete("DELETE FROM assistant_action WHERE id IN (SELECT id FROM assistant_action"
        + " WHERE create_time < (CURRENT_TIMESTAMP - INTERVAL '180 days') LIMIT #{batch})")
    int deleteExpired(@Param("batch") int batch);

    /** 二站① AU-52：管理端运行记录——按租户倒序分页（操作人昵称左连；雪花 user_id 全局唯一）
     * 2026-10-11 日常查询：keyword 模糊命中 动作/结果摘要/操作人昵称 三列（ILIKE 免大小写）+ status 精确 + create_time 起闭区间 */
    @Select("<script>SELECT a.id, a.tool_name, a.status, a.result_summary, a.thread_id, a.create_time,"
        + " COALESCE(u.nick_name, '') AS user_name,"
        + " COALESCE(NULLIF(a.operator_name, ''), u.nick_name, u.user_name, '') AS operator_name,"
        + " COALESCE(NULLIF(a.login_tenant_id, ''), u.tenant_id, a.tenant_id) AS login_tenant_id,"
        + " lt.company_name AS login_tenant_name,"
        + " COALESCE(NULLIF(a.target_tenant_id, ''), a.tenant_id) AS target_tenant_id,"
        + " tt.company_name AS target_tenant_name,"
        + " COALESCE(a.platform_admin, '0') = '1' AS platform_admin"
        + " FROM assistant_action a"
        + " LEFT JOIN sys_user u ON u.user_id = a.user_id"
        + " LEFT JOIN sys_tenant lt ON lt.tenant_id ="
        + " COALESCE(NULLIF(a.login_tenant_id, ''), u.tenant_id, a.tenant_id)"
        + " LEFT JOIN sys_tenant tt ON tt.tenant_id = COALESCE(NULLIF(a.target_tenant_id, ''), a.tenant_id)"
        + " WHERE a.tenant_id = #{tenantId}"
        + " <if test='keyword != null and keyword != \"\"'>AND (a.tool_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.result_summary ILIKE '%' || #{keyword} || '%'"
        + " OR u.nick_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.operator_name ILIKE '%' || #{keyword} || '%')</if>"
        + " <if test='status != null and status != \"\"'>AND a.status = #{status}</if>"
        + " <if test='beginTime != null and beginTime != \"\"'>AND a.create_time &gt;= CAST(#{beginTime} AS timestamp)</if>"
        + " <if test='endTime != null and endTime != \"\"'>AND a.create_time &lt;= CAST(#{endTime} AS timestamp)</if>"
        + " ORDER BY a.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AssistantActionLogVo> selectLogPage(
        @Param("tenantId") String tenantId, @Param("limit") int limit, @Param("offset") int offset,
        @Param("keyword") String keyword, @Param("status") String status,
        @Param("beginTime") String beginTime, @Param("endTime") String endTime);

    /** 二站① AU-52：运行记录总数（分页 total）；2026-10-11 与 selectLogPage 同条件口径，防止筛选后 total 与行数对不上 */
    @Select("<script>SELECT COUNT(*) FROM assistant_action a"
        + " LEFT JOIN sys_user u ON u.user_id = a.user_id"
        + " WHERE a.tenant_id = #{tenantId}"
        + " <if test='keyword != null and keyword != \"\"'>AND (a.tool_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.result_summary ILIKE '%' || #{keyword} || '%'"
        + " OR u.nick_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.operator_name ILIKE '%' || #{keyword} || '%')</if>"
        + " <if test='status != null and status != \"\"'>AND a.status = #{status}</if>"
        + " <if test='beginTime != null and beginTime != \"\"'>AND a.create_time &gt;= CAST(#{beginTime} AS timestamp)</if>"
        + " <if test='endTime != null and endTime != \"\"'>AND a.create_time &lt;= CAST(#{endTime} AS timestamp)</if>"
        + " </script>")
    long countForTenant(@Param("tenantId") String tenantId,
        @Param("keyword") String keyword, @Param("status") String status,
        @Param("beginTime") String beginTime, @Param("endTime") String endTime);

    /** 三批③（2026-11-01）：写操作审计分页——四维筛选（keyword=成员昵称 ILIKE / toolName
     * 精确 / releaseMode 精确 / create_time 闭区间），ORDER BY id DESC；不选 args_json
     * （管理面只看动作与结果）。不复用 selectLogPage：维度不同（该查昵称/工具/放行方式），
     * 且本组查询要 release_mode/user_id 出参。
     * Q22-1⑤：补充真实操作人/登录租户/目标租户/平台管理员标记；行 tenant_id=目标租户，
     * 被操作单位管理员按本租户查询即可见；旧行缺列时回退 sys_user/sys_tenant。 */
    @Select("<script>SELECT a.id, a.tool_name, a.status, a.result_summary, a.thread_id, a.create_time,"
        + " a.release_mode, a.user_id, COALESCE(u.nick_name, '') AS user_name,"
        + " COALESCE(NULLIF(a.operator_name, ''), u.nick_name, u.user_name, '') AS operator_name,"
        + " COALESCE(NULLIF(a.login_tenant_id, ''), u.tenant_id, a.tenant_id) AS login_tenant_id,"
        + " lt.company_name AS login_tenant_name,"
        + " COALESCE(NULLIF(a.target_tenant_id, ''), a.tenant_id) AS target_tenant_id,"
        + " tt.company_name AS target_tenant_name,"
        + " COALESCE(a.platform_admin, '0') = '1' AS platform_admin"
        + " FROM assistant_action a"
        + " LEFT JOIN sys_user u ON u.user_id = a.user_id"
        + " LEFT JOIN sys_tenant lt ON lt.tenant_id ="
        + " COALESCE(NULLIF(a.login_tenant_id, ''), u.tenant_id, a.tenant_id)"
        + " LEFT JOIN sys_tenant tt ON tt.tenant_id = COALESCE(NULLIF(a.target_tenant_id, ''), a.tenant_id)"
        + " WHERE a.tenant_id = #{tenantId}"
        + " <if test='keyword != null and keyword != \"\"'>AND (u.nick_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.operator_name ILIKE '%' || #{keyword} || '%')</if>"
        + " <if test='toolName != null and toolName != \"\"'>AND a.tool_name = #{toolName}</if>"
        + " <if test='releaseMode != null and releaseMode != \"\"'>AND a.release_mode = #{releaseMode}</if>"
        + " <if test='beginTime != null and beginTime != \"\"'>AND a.create_time &gt;= CAST(#{beginTime} AS timestamp)</if>"
        + " <if test='endTime != null and endTime != \"\"'>AND a.create_time &lt;= CAST(#{endTime} AS timestamp)</if>"
        + " ORDER BY a.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AssistantActionLogVo> selectAuditPage(
        @Param("tenantId") String tenantId, @Param("limit") int limit, @Param("offset") int offset,
        @Param("keyword") String keyword, @Param("toolName") String toolName,
        @Param("releaseMode") String releaseMode,
        @Param("beginTime") String beginTime, @Param("endTime") String endTime);

    /** 三批③：审计总数（与 selectAuditPage 同条件口径，防止筛选后 total 与行数对不上） */
    @Select("<script>SELECT COUNT(*) FROM assistant_action a"
        + " LEFT JOIN sys_user u ON u.user_id = a.user_id"
        + " WHERE a.tenant_id = #{tenantId}"
        + " <if test='keyword != null and keyword != \"\"'>AND (u.nick_name ILIKE '%' || #{keyword} || '%'"
        + " OR a.operator_name ILIKE '%' || #{keyword} || '%')</if>"
        + " <if test='toolName != null and toolName != \"\"'>AND a.tool_name = #{toolName}</if>"
        + " <if test='releaseMode != null and releaseMode != \"\"'>AND a.release_mode = #{releaseMode}</if>"
        + " <if test='beginTime != null and beginTime != \"\"'>AND a.create_time &gt;= CAST(#{beginTime} AS timestamp)</if>"
        + " <if test='endTime != null and endTime != \"\"'>AND a.create_time &lt;= CAST(#{endTime} AS timestamp)</if>"
        + " </script>")
    long countAuditForTenant(@Param("tenantId") String tenantId,
        @Param("keyword") String keyword, @Param("toolName") String toolName,
        @Param("releaseMode") String releaseMode,
        @Param("beginTime") String beginTime, @Param("endTime") String endTime);

    /**
     * 清除通道（Q20-1）：写操作审计默认保留并匿名化——不再删除审计行。
     * 把个人标识与可能含 PII 的入参/摘要/会话标识匿名化，保留工具名、状态、时间供审计。
     * Q22-1⑤：operator_name 也属个人标识，随匿名化清空；登录/目标租户与平台管理员标记属组织审计保留。
     */
    @Update("UPDATE assistant_action SET user_id=0, run_id='purged', thread_id=NULL, args_json=NULL,"
        + " result_summary='[已匿名化]', operator_name=NULL, revoked_by=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId,@Param("userId") Long userId);

    /**
     * 撤回第一步：先把这一行改成「待撤回」（REVOKING），单独一条 UPDATE 立刻提交
     * （{@code AssistantActionService.revoke} 已不再整套包事务——沙箱欠账清点板 Q1-1·14，2026-12-10）。
     *
     * <p>为什么：撤回要同时动数据库和磁盘，做不到一个事务。先把意图写进库，进程在「盘改了、库没改」
     * 的中间被杀，巡检还能看到这一行并补做；不改状态就动手，崩了以后库里仍是 DONE、盘上已经恢复，
     * 两边永远对不上而且没人知道。允许 REVOKING 再进（重试幂等）与 REVOKE_FAILED（手动再来一次）。</p>
     */
    @Update("UPDATE assistant_action SET status='REVOKING', revoked_by=#{revokedBy}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status IN ('DONE','REVOKING','REVOKE_FAILED')")
    int markRevoking(@Param("id") Long id, @Param("revokedBy") Long revokedBy);

    /** 撤回第二步：待撤回 → 已撤回（业务动作成功后落）；兼容历史上直接 DONE→REVOKED 的行 */
    @Update("UPDATE assistant_action SET status='REVOKED', revoked_by=#{revokedBy},"
        + " revoked_at=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status IN ('DONE','REVOKING')")
    int markRevoked(@Param("id") Long id, @Param("revokedBy") Long revokedBy);

    /** 用户当场撤回失败：待撤回退回 DONE（没撤成，和原来一样还能再点），不把「待撤回」假象留在页面上 */
    @Update("UPDATE assistant_action SET status='DONE', update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status='REVOKING'")
    int markRevokeBack(@Param("id") Long id);

    /** 巡检补做失败：待撤回 → 撤回失败（可再点一次重试；不冒充已撤回，也不永远停在待撤回） */
    @Update("UPDATE assistant_action SET status='REVOKE_FAILED',"
        + " result_summary=LEFT(COALESCE(result_summary,'') || ' [撤回未完成：' || #{reason} || ']', 1000),"
        + " update_time=CURRENT_TIMESTAMP WHERE id=#{id} AND status='REVOKING'")
    int markRevokeFailed(@Param("id") Long id, @Param("reason") String reason);

    /** 巡检：捞待撤回的行（跨租户全局扫，方法自带归属字段；绕过租户插件在接口级已声明） */
    @Select("SELECT * FROM assistant_action WHERE status='REVOKING'"
        + " AND update_time < (CURRENT_TIMESTAMP - INTERVAL '1 minute') ORDER BY id LIMIT #{limit}")
    List<AssistantAction> selectRevoking(@Param("limit") int limit);

    /**
     * 三批④：完成帧按 run 取可撤行（DONE + 可撤工具 + 有「（记录 #id）」尾段）。
     *
     * <p><b>租户锚：按 run_id 全局直查、不带租户条件</b>——同一 run 的账本行租户来源有三：
     * 执行行=登录快照（AgentFactory→hook→ToolIdentity.from 即建行时快照）、REJECTED 行=
     * run 登记行租户（enricher 用 run.getTenantId()）、run 登记行本身=动态优先
     * （resolver resolveTenantId）——超管切租户会话里三类行可分落两租户，带租户条件查
     * 完成帧会查空→通知卡静默不发（fail-soft 但功能性缺陷）。run_id 全局唯一（run 登记
     * 行首绑校验过），单 run 行数个位数，弃用 idx_asst_act_run 的租户前缀可接受。
     * 工具白名单由 service 传参（REVOCABLE_TOOLS 单一来源，不在此处硬编码防清单漂移）。</p>
     */
    @Select("<script>SELECT id, tool_name, result_summary FROM assistant_action"
        + " WHERE run_id=#{runId} AND status='DONE' AND result_summary LIKE '%（记录 #%）'"
        + " AND tool_name IN <foreach collection='tools' item='t' open='(' separator=',' close=')'>#{t}</foreach>"
        + " ORDER BY id</script>")
    List<AssistantAction> selectRevocableByRun(@Param("runId") String runId,
                                                            @Param("tools") Collection<String> tools);

    /**
     * 写文件总板 v1.2 Q7-1：第四档「自动改文件」的收尾卡按 run 取行——执行成功 + 写 / 改文件 +
     * 摘要带「（文件 路径#vN）」尾段（{@code WorkspaceWriteTools.finish} 拼的，撤回时按它找文件和版本）。
     *
     * <p>与 {@link #selectRevocableByRun} 是<b>两条查询</b>：那条的尾段是「（记录 #id）」、工具白名单只有存记忆 /
     * 建任务，写文件的行永远不在里面（第二轮多审 hy4fh P1-1：收尾卡原来从那条取行，所以永远出不来）。
     * 租户锚同那条：按 run_id 全局直查、不带租户条件；撤回时再按账本行的租户 / 用户核归属。</p>
     */
    @Select("<script>SELECT id, tool_name, result_summary FROM assistant_action"
        + " WHERE run_id=#{runId} AND status='DONE' AND result_summary LIKE '%（文件 %）'"
        + " AND tool_name IN <foreach collection='tools' item='t' open='(' separator=',' close=')'>#{t}</foreach>"
        + " ORDER BY id</script>")
    List<AssistantAction> selectFileAutoByRun(@Param("runId") String runId,
                                              @Param("tools") Collection<String> tools);
}
