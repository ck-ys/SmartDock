package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantConversionTask;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 转换任务单 Mapper（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}：工人没有登录上下文，认领 / 回写按任务号走；
 * 所有 SQL 自带 tenant_id 条件或只按主键，越权校验在 service 层做（设计页 §08「租户」）。</p>
 *
 * <p>三条硬规则落在 SQL 里：认领用 {@code FOR UPDATE SKIP LOCKED}；完成 / 失败必须带
 * {@code status='RUNNING' AND lease_owner=#{owner}} 双条件；租约到期由 {@link #failExpired} +
 * {@link #requeueExpired} 放回排队或标死信。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantConversionTaskMapper extends BaseMapper<AssistantConversionTask> {

    @Select("SELECT * FROM assistant_conversion_task WHERE id=#{id} AND del_flag='0'")
    AssistantConversionTask selectOneIgnore(@Param("id") Long id);

    /** 交回期间锁住这一行，校验本次租约到另存文件之间不能被巡检放回队列或换主。 */
    @Select("SELECT * FROM assistant_conversion_task WHERE id=#{id} AND del_flag='0' FOR UPDATE")
    AssistantConversionTask lockForCompletion(@Param("id") Long id);

    @Select("SELECT * FROM assistant_conversion_task WHERE tenant_id=#{tenantId}"
        + " AND idempotency_key=#{key} AND del_flag='0'")
    AssistantConversionTask selectByIdempotency(@Param("tenantId") String tenantId, @Param("key") String key);

    /**
     * 下单：插入与「暂停接单」判断在同一条 SQL 里（沙箱欠账清点板 Q1-1·21，2026-12-10）。
     *
     * <p>原先是 service 里先 {@code isPaused()} 再插行，管理员正好在两次之间点暂停时这一单仍会被收下。
     * 现在 {@code INSERT ... SELECT ... WHERE NOT EXISTS (暂停行)}：数据库自己决定这一单落不落，
     * 与 {@code setPaused} 的单条 upsert 形成先后次序——谁先提交谁生效，不会「查过没暂停、插的时候已经暂停」。</p>
     *
     * @return 0＝被暂停挡下 / 幂等键已存在（两条都由调用方再查一次区分）
     */
    @Insert("INSERT INTO assistant_conversion_task (id, tenant_id, user_id, thread_id, source_path,"
        + " source_name, source_bytes, target_format, status, attempts, max_attempts, idempotency_key,"
        + " create_by, create_time, update_time, del_flag)"
        + " SELECT #{t.id}, #{t.tenantId}, #{t.userId}, #{t.threadId}, #{t.sourcePath},"
        + " #{t.sourceName}, #{t.sourceBytes}, #{t.targetFormat}, 'QUEUED', 0, #{t.maxAttempts},"
        + " #{t.idempotencyKey}, #{t.createBy}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, '0'"
        + " WHERE NOT EXISTS (SELECT 1 FROM assistant_conversion_setting"
        + "   WHERE tenant_id='000000' AND paused='1')"
        + " ON CONFLICT DO NOTHING")
    int insertOne(@Param("t") AssistantConversionTask task);

    /**
     * 心跳续租：只有当前租约主人、且任务还在 RUNNING 才续得上。
     * 工人每 10 秒调一次；人没了租约自然到期，巡检放回排队。
     */
    @Update("UPDATE assistant_conversion_task SET lease_until=#{leaseUntil}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status='RUNNING' AND lease_owner=#{owner} AND del_flag='0'")
    int renewLease(@Param("id") Long id, @Param("owner") String owner,
                   @Param("leaseUntil") LocalDateTime leaseUntil);

    /**
     * 原子认领：只拿排队中、且没有有效租约的那一件；两个工人同时抢只有一个拿得到。
     * attempts 在这里 +1（设计页：租约到期重排也计一次尝试）。
     */
    @Select("UPDATE assistant_conversion_task SET status='RUNNING', lease_owner=#{owner},"
        + " lease_until=#{leaseUntil}, attempts=attempts+1,"
        + " started_at=COALESCE(started_at, CURRENT_TIMESTAMP), update_time=CURRENT_TIMESTAMP"
        + " WHERE id = (SELECT id FROM assistant_conversion_task"
        + "   WHERE del_flag='0' AND status='QUEUED'"
        + "     AND (lease_until IS NULL OR lease_until <= #{now})"
        + "   ORDER BY create_time ASC LIMIT 1 FOR UPDATE SKIP LOCKED)"
        + " RETURNING *")
    AssistantConversionTask claimNext(@Param("now") LocalDateTime now, @Param("owner") String owner,
                                      @Param("leaseUntil") LocalDateTime leaseUntil);

    /** 完成：被换主的迟到工人写不进去（0 行 = 忽略，不覆盖别人的结果）。 */
    @Update("UPDATE assistant_conversion_task SET status='DONE', result_path=#{resultPath},"
        + " result_bytes=#{resultBytes}, lease_owner=NULL, lease_until=NULL,"
        + " error_code=NULL, error_message=NULL, finished_at=CURRENT_TIMESTAMP,"
        + " duration_ms=GREATEST(0, (EXTRACT(EPOCH FROM (CURRENT_TIMESTAMP - started_at)) * 1000)::bigint),"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status='RUNNING' AND lease_owner=#{owner} AND del_flag='0'")
    int markDone(@Param("id") Long id, @Param("owner") String owner,
                 @Param("resultPath") String resultPath, @Param("resultBytes") Long resultBytes);

    /**
     * 失败：还有次数就回排队，没次数就彻底失败（死信）。
     * {@code isFinal=true} 是重试也不会变好的失败（结果太大 / 交回的不是 PDF 等，见 service 的 FINAL_CODES）：
     * 不管还剩几次，直接彻底失败——同一个原件再转一遍结果一模一样，重试只是白占工人。
     * 返回新状态（QUEUED / FAILED）；0 行 = 这条不是当前租约主人的活，返回 null，忽略。
     */
    @Select("UPDATE assistant_conversion_task SET"
        + " status=CASE WHEN #{final} OR attempts >= max_attempts THEN 'FAILED' ELSE 'QUEUED' END,"
        + " error_code=#{code}, error_message=#{message}, lease_owner=NULL, lease_until=NULL,"
        + " finished_at=CASE WHEN #{final} OR attempts >= max_attempts THEN CURRENT_TIMESTAMP ELSE NULL END,"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND status='RUNNING' AND lease_owner=#{owner} AND del_flag='0'"
        + " RETURNING status")
    String markFailed(@Param("id") Long id, @Param("owner") String owner,
                      @Param("code") String code, @Param("message") String message,
                      @Param("final") boolean isFinal);

    /** 巡检①：租约过期且次数用尽 → 彻底失败（死信）。先跑这一条，再跑放回排队。 */
    @Update("UPDATE assistant_conversion_task SET status='FAILED', error_code='WORKER_GONE',"
        + " error_message='工人没有回话，重试次数已用完', lease_owner=NULL, lease_until=NULL,"
        + " finished_at=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE status='RUNNING' AND lease_until < #{now} AND attempts >= max_attempts AND del_flag='0'")
    int failExpired(@Param("now") LocalDateTime now);

    /** 巡检②：租约过期但还有次数 → 回排队（次数在认领时已 +1）。 */
    @Update("UPDATE assistant_conversion_task SET status='QUEUED', lease_owner=NULL, lease_until=NULL,"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE status='RUNNING' AND lease_until < #{now} AND attempts < max_attempts AND del_flag='0'")
    int requeueExpired(@Param("now") LocalDateTime now);

    @Select("SELECT * FROM assistant_conversion_task WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND thread_id=#{threadId} AND del_flag='0' ORDER BY create_time DESC LIMIT 50")
    List<AssistantConversionTask> listThread(@Param("tenantId") String tenantId,
                                             @Param("userId") Long userId,
                                             @Param("threadId") String threadId);

    @Select("<script>"
        + "SELECT * FROM assistant_conversion_task WHERE del_flag='0'"
        + "<if test=\"status != null and status != ''\"> AND status=#{status}</if>"
        + " ORDER BY create_time DESC LIMIT #{limit}"
        + "</script>")
    List<AssistantConversionTask> listAdmin(@Param("status") String status, @Param("limit") int limit);

    @Select("SELECT * FROM assistant_conversion_task WHERE status='QUEUED' AND del_flag='0'"
        + " ORDER BY create_time ASC LIMIT 1")
    AssistantConversionTask selectOldestQueued();

    @Select("SELECT count(1) FROM assistant_conversion_task WHERE status='QUEUED' AND del_flag='0'")
    long countQueued();

    @Select("SELECT COALESCE(EXTRACT(EPOCH FROM (CURRENT_TIMESTAMP - min(create_time)))::bigint, 0)"
        + " FROM assistant_conversion_task WHERE status='QUEUED' AND del_flag='0'")
    long oldestQueuedSeconds();

    @Select("SELECT count(1) FROM assistant_conversion_task WHERE status='DONE'"
        + " AND finished_at >= #{since} AND del_flag='0'")
    long countDoneSince(@Param("since") LocalDateTime since);

    @Select("SELECT count(1) FROM assistant_conversion_task WHERE status='FAILED'"
        + " AND finished_at >= #{since} AND del_flag='0'")
    long countFailedSince(@Param("since") LocalDateTime since);

    /**
     * 死信数 = 状态是 FAILED 的全部。原来还带 {@code attempts >= max_attempts}：那时 FAILED 只有一条来路（次数用完）。
     * 现在重试也不会变好的失败在第一次就判 FAILED（见 {@link #markFailed}），次数可能还剩着——它们也是死信。
     */
    @Select("SELECT count(1) FROM assistant_conversion_task WHERE status='FAILED' AND del_flag='0'")
    long countDeadLetters();

    @Select("SELECT COALESCE(AVG(duration_ms), 0)::bigint FROM assistant_conversion_task"
        + " WHERE status='DONE' AND finished_at >= #{since} AND del_flag='0'")
    long avgDurationSince(@Param("since") LocalDateTime since);

    @Select("SELECT COALESCE(percentile_disc(0.95) WITHIN GROUP (ORDER BY duration_ms), 0)::bigint"
        + " FROM assistant_conversion_task WHERE status='DONE' AND finished_at >= #{since} AND del_flag='0'")
    long p95DurationSince(@Param("since") LocalDateTime since);

    @Update("UPDATE assistant_conversion_task SET status='CANCELED', finished_at=CURRENT_TIMESTAMP,"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND status='QUEUED' AND del_flag='0'")
    int cancelOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId, @Param("id") Long id);

    /** 本人显式重试才回队。保留累计尝试次数，本轮仍有完整的自动重试额度。 */
    @Update("UPDATE assistant_conversion_task SET status='QUEUED', max_attempts=attempts+#{maxAttempts},"
        + " lease_owner=NULL, lease_until=NULL, error_code=NULL, error_message=NULL,"
        + " started_at=NULL, finished_at=NULL, duration_ms=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND status IN ('FAILED','CANCELED') AND del_flag='0'"
        + " AND update_time IS NOT DISTINCT FROM #{updateTime}"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_conversion_setting WHERE tenant_id='000000' AND paused='1')")
    int retry(@Param("tenantId") String tenantId, @Param("userId") Long userId, @Param("id") Long id,
              @Param("maxAttempts") int maxAttempts, @Param("updateTime") LocalDateTime updateTime);

    /** 管理员维持原有口径，只重置失败单，不复活用户已取消的任务。 */
    @Update("UPDATE assistant_conversion_task SET status='QUEUED', attempts=0, max_attempts=#{maxAttempts},"
        + " lease_owner=NULL, lease_until=NULL, error_code=NULL, error_message=NULL,"
        + " started_at=NULL, finished_at=NULL, duration_ms=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='FAILED' AND del_flag='0'")
    int retryAdmin(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("maxAttempts") int maxAttempts);

    /**
     * 已完成但结果文件已经不在了（容器重建 / 清理把会话文件夹抹了）：把同一张单子放回排队重转。
     * 只动 DONE——RUNNING 有工人在跑、QUEUED 本来就在排队。
     */
    @Update("UPDATE assistant_conversion_task SET status='QUEUED', attempts=0, max_attempts=#{maxAttempts},"
        + " lease_owner=NULL, lease_until=NULL, result_path=NULL, result_bytes=NULL,"
        + " error_code=NULL, error_message=NULL, started_at=NULL, finished_at=NULL, duration_ms=NULL,"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='DONE' AND del_flag='0'")
    int reopenDone(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("maxAttempts") int maxAttempts);

    @Update("UPDATE assistant_conversion_task SET status='CANCELED', finished_at=CURRENT_TIMESTAMP,"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='QUEUED' AND del_flag='0'")
    int cancelAdmin(@Param("tenantId") String tenantId, @Param("id") Long id);
}
