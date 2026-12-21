package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryConsolidationBatch;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;
import java.util.List;

/**
 * 记忆自动整理批次 Mapper（P3-2，2026-12-20）。
 *
 * <p>全部 SQL 显式写租户 + 用户条件（{@code @InterceptorIgnore} 绕开租户插件，红线同
 * {@link AssistantMemoryMapper}）：定时任务 / 整理执行跑在无租户上下文的线程里，禁依赖行级插件。
 * 整理事务跨 {@code assistant_memory_consolidation_batch} 与 {@code assistant_memory} 两张表，
 * 两条表的写语句都收在本接口里（显式 tenant_id + user_id 双谓词，改他人 = 0 行）。</p>
 *
 * <p>并发护栏：每人同时只许一个 PLANNED 批次（部分唯一索引 {@code uk_asst_mem_consol_planned}
 * 仲裁，{@link #insertPlanned} 撞了返回 0 不报错）；记忆表的写语句都带 {@code status='ACTIVE'}
 * 与内容 CAS（{@code content=expectedContent}），快照之后被改过的行 0 行命中、由服务层跳过。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantMemoryConsolidationBatchMapper extends BaseMapper<AssistantMemoryConsolidationBatch> {

    /**
     * 扫描候选（跨租户一条 SQL，定时任务调用）：每次最多 {@code limit} 人。
     *
     * <p>候选 = 租户记忆开着（{@code assistant_config.memory_enabled='1'}，缺行 = 平台默认关）、
     * 本人没关着（{@code assistant_memory_pref.enabled='0'} 缺行 = 默认开，与
     * {@code AssistantMemoryService.isUserEnabled} 同口径）、近 24 小时没有任何整理批次（任何状态都算）、
     * 且 生效记忆 ≥40 条（{@code COUNT_40}）或 生效记忆 ≥2 条且近 24 小时本人发言 ≥5 条（{@code DAILY_5}）。
     * 两条都满足取 {@code COUNT_40}。{@code tenantFilter} 非空时只扫该租户（真库探针用，生产传 null）。</p>
     */
    @Select("SELECT m.tenant_id AS tenant_id, m.user_id AS user_id,"
        + " CASE WHEN COUNT(*) >= 40 THEN 'COUNT_40' ELSE 'DAILY_5' END AS trigger_reason"
        + " FROM assistant_memory m"
        + " JOIN assistant_config c ON c.tenant_id = m.tenant_id AND c.memory_enabled = '1'"
        + " WHERE m.status = 'ACTIVE' AND m.del_flag = '0'"
        + " AND (#{tenantFilter,jdbcType=VARCHAR} IS NULL OR m.tenant_id = #{tenantFilter,jdbcType=VARCHAR})"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_memory_pref p"
        + "   WHERE p.tenant_id = m.tenant_id AND p.user_id = m.user_id AND p.enabled = '0')"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_memory_consolidation_batch b"
        + "   WHERE b.tenant_id = m.tenant_id AND b.user_id = m.user_id AND b.del_flag = '0'"
        + "   AND b.create_time > now() - interval '24 hours')"
        + " GROUP BY m.tenant_id, m.user_id"
        + " HAVING COUNT(*) >= 2"
        + " AND (COUNT(*) >= 40 OR (SELECT COUNT(*) FROM assistant_message msg"
        + "   WHERE msg.tenant_id = m.tenant_id AND msg.user_id = m.user_id"
        + "   AND msg.role = 'user' AND msg.create_time > now() - interval '24 hours') >= 5)"
        + " ORDER BY (COUNT(*) >= 40) DESC, COUNT(*) DESC, m.tenant_id ASC, m.user_id ASC"
        + " LIMIT #{limit}")
    List<ConsolidationCandidate> listCandidates(@Param("limit") int limit,
                                                @Param("tenantFilter") String tenantFilter);

    /**
     * 建「计划中」批次行；撞部分唯一索引（同人已有 PLANNED 批次）时返回 0、不报错。
     */
    @Insert("INSERT INTO assistant_memory_consolidation_batch (id, tenant_id, user_id, trigger_reason, mode, status,"
        + " snapshot_count, merged_groups, archived_count, rule_dedup_count, model_calls,"
        + " create_by, create_time, update_by, update_time, del_flag)"
        + " VALUES (#{b.id}, #{b.tenantId}, #{b.userId}, #{b.triggerReason}, #{b.mode}, 'PLANNED',"
        + " #{b.snapshotCount}, 0, 0, 0, 0, #{b.createBy}, #{b.createTime}, #{b.updateBy}, #{b.updateTime}, '0')"
        + " ON CONFLICT (tenant_id, user_id) WHERE status = 'PLANNED' AND del_flag = '0' DO NOTHING")
    int insertPlanned(@Param("b") AssistantMemoryConsolidationBatch batch);

    /** 回收超时仍停在 PLANNED 的占位行（进程在计划阶段中途退出）：标 FAILED，避免该用户以后永远 PLANNED_EXISTS */
    @Update("UPDATE assistant_memory_consolidation_batch SET status='FAILED', update_time=#{now}"
        + " WHERE status='PLANNED' AND del_flag='0' AND create_time < #{cutoff}")
    int recoverStalePlanned(@Param("cutoff") Date cutoff, @Param("now") Date now);

    /** 本人一批（应用 / 丢弃 / 还原前的归属与状态校验；他人 / 不存在返回 null） */
    @Select("SELECT * FROM assistant_memory_consolidation_batch WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    AssistantMemoryConsolidationBatch selectOwn(@Param("tenantId") String tenantId,
                                                @Param("userId") Long userId,
                                                @Param("id") Long id);

    /** 本人最近 N 批（整理记录列表；新→旧） */
    @Select("SELECT * FROM assistant_memory_consolidation_batch WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' ORDER BY create_time DESC, id DESC LIMIT #{limit}")
    List<AssistantMemoryConsolidationBatch> listRecent(@Param("tenantId") String tenantId,
                                                       @Param("userId") Long userId,
                                                       @Param("limit") int limit);

    /** 概览「上次整理」：本人最近一批已生效 / 待看 / 已还原 / 部分成功批次的 create_time（没有返回 null） */
    @Select("SELECT create_time FROM assistant_memory_consolidation_batch WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0'"
        + " AND status IN ('APPLIED', 'PARTIAL', 'RESTORED', 'PREVIEW')"
        + " ORDER BY create_time DESC, id DESC LIMIT 1")
    Date latestActivityAt(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 概览「待你看的批次数」：本人该状态批次数 */
    @Select("SELECT COUNT(*) FROM assistant_memory_consolidation_batch WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' AND status=#{status}")
    int countByStatus(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                      @Param("status") String status);

    /**
     * 计划收口：PLANNED → PREVIEW（只出不改）/ APPLIED（自动应用，事务内）。
     * 仅当仍是 PLANNED 才更新（返回 0 = 已被其它路径收口，调用方决定是否回滚）。
     */
    @Update("UPDATE assistant_memory_consolidation_batch SET status=#{status},"
        + " plan_json=#{planJson,jdbcType=VARCHAR}, changes_json=#{changesJson,jdbcType=VARCHAR},"
        + " merged_groups=#{mergedGroups}, archived_count=#{archivedCount},"
        + " rule_dedup_count=#{ruleDedupCount}, model_calls=#{modelCalls},"
        + " applied_at=#{appliedAt,jdbcType=TIMESTAMP}, update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND status='PLANNED' AND del_flag='0'")
    int finishPlanning(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                       @Param("status") String status, @Param("planJson") String planJson,
                       @Param("changesJson") String changesJson, @Param("mergedGroups") int mergedGroups,
                       @Param("archivedCount") int archivedCount, @Param("ruleDedupCount") int ruleDedupCount,
                       @Param("modelCalls") int modelCalls, @Param("appliedAt") Date appliedAt,
                       @Param("now") Date now);

    /** 计划没出成 / 数据库异常收口：PLANNED → FAILED 或 DISCARDED（绝不留 PLANNED 行） */
    @Update("UPDATE assistant_memory_consolidation_batch SET status=#{status},"
        + " changes_json=#{changesJson,jdbcType=VARCHAR}, model_calls=#{modelCalls},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND status='PLANNED' AND del_flag='0'")
    int abortPlanned(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                     @Param("status") String status, @Param("changesJson") String changesJson,
                     @Param("modelCalls") int modelCalls, @Param("now") Date now);

    /** 用户点「应用」：PREVIEW → APPLIED（计数列按实际执行结果回填） */
    @Update("UPDATE assistant_memory_consolidation_batch SET status='APPLIED',"
        + " changes_json=#{changesJson,jdbcType=VARCHAR}, merged_groups=#{mergedGroups},"
        + " archived_count=#{archivedCount}, rule_dedup_count=#{ruleDedupCount},"
        + " model_calls=#{modelCalls}, applied_at=#{appliedAt,jdbcType=TIMESTAMP},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND status='PREVIEW' AND del_flag='0'")
    int markApplied(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                    @Param("changesJson") String changesJson, @Param("mergedGroups") int mergedGroups,
                    @Param("archivedCount") int archivedCount, @Param("ruleDedupCount") int ruleDedupCount,
                    @Param("modelCalls") int modelCalls, @Param("appliedAt") Date appliedAt,
                    @Param("now") Date now);

    /** 用户点「丢弃」：PREVIEW → DISCARDED（记忆表一行不改） */
    @Update("UPDATE assistant_memory_consolidation_batch SET status='DISCARDED',"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND status='PREVIEW' AND del_flag='0'")
    int markDiscarded(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                      @Param("now") Date now);

    /** 用户点「撤销/还原」：APPLIED / PARTIAL → RESTORED 或 PARTIAL（部分成功） */
    @Update("UPDATE assistant_memory_consolidation_batch SET status=#{status},"
        + " restored_at=#{restoredAt,jdbcType=TIMESTAMP}, update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND status IN ('APPLIED', 'PARTIAL') AND del_flag='0'")
    int markRestored(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                     @Param("status") String status, @Param("restoredAt") Date restoredAt,
                     @Param("now") Date now);

    /** 本人全部记忆行（含历史状态；应用 / 还原前按当前行重新校验用；显式租户+用户双谓词） */
    @Select("SELECT * FROM assistant_memory WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND del_flag='0'")
    List<AssistantMemory> listMemoriesOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 同主题生效中条数（合并 / 还原前校验唯一索引冲突；excludeId 排除被校验行本身） */
    @Select("SELECT COUNT(*) FROM assistant_memory WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND del_flag='0' AND status='ACTIVE' AND topic_key=#{topicKey} AND id <> #{excludeId}")
    int countActiveByTopic(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                           @Param("topicKey") String topicKey, @Param("excludeId") Long excludeId);

    /**
     * 合并：保留条写入合并后的 5 个文字字段 + 重算后的类型 / 主题键。
     * WHERE 带 ACTIVE + 完整 5 字段 CAS（{@code IS NOT DISTINCT FROM}，空值与空值相等）+ 同主题冲突守卫
     * （撞 {@code uk_asst_memory_active_topic} 时 0 行，由调用方整批回滚）。
     */
    @Update("UPDATE assistant_memory SET content=#{content},"
        + " title=#{title,jdbcType=VARCHAR}, summary=#{summary,jdbcType=VARCHAR},"
        + " why=#{why,jdbcType=VARCHAR}, applies_when=#{appliesWhen,jdbcType=VARCHAR},"
        + " memory_type=#{memoryType}, topic_key=#{topicKey,jdbcType=VARCHAR},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status='ACTIVE'"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}"
        + " AND (#{topicKey,jdbcType=VARCHAR} IS NULL OR NOT EXISTS (SELECT 1 FROM assistant_memory x"
        + "   WHERE x.tenant_id=#{tenantId} AND x.user_id=#{userId} AND x.del_flag='0'"
        + "   AND x.status='ACTIVE' AND x.topic_key=#{topicKey,jdbcType=VARCHAR} AND x.id <> #{id}))")
    int mergeKeeperText(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                        @Param("content") String content, @Param("title") String title,
                        @Param("summary") String summary, @Param("why") String why,
                        @Param("appliesWhen") String appliesWhen, @Param("memoryType") String memoryType,
                        @Param("topicKey") String topicKey,
                        @Param("expectedContent") String expectedContent,
                        @Param("expectedTitle") String expectedTitle,
                        @Param("expectedSummary") String expectedSummary,
                        @Param("expectedWhy") String expectedWhy,
                        @Param("expectedAppliesWhen") String expectedAppliesWhen,
                        @Param("now") Date now);

    /**
     * 被并入 / 规则去重被替代：ACTIVE → SUPERSEDED（{@code superseded_by} 指向保留条）。
     * 完整 5 字段 CAS + ACTIVE 守卫：快照之后被改过 / 已非生效的行 0 行命中。
     */
    @Update("UPDATE assistant_memory SET status='SUPERSEDED', superseded_by=#{keeperId},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status='ACTIVE'"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}")
    int supersedeMemory(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                        @Param("keeperId") Long keeperId,
                        @Param("expectedContent") String expectedContent,
                        @Param("expectedTitle") String expectedTitle,
                        @Param("expectedSummary") String expectedSummary,
                        @Param("expectedWhy") String expectedWhy,
                        @Param("expectedAppliesWhen") String expectedAppliesWhen,
                        @Param("now") Date now);

    /** 归档：ACTIVE → ARCHIVED（{@code archived_at} = now，不删数据、可恢复）；带完整 5 字段 CAS */
    @Update("UPDATE assistant_memory SET status='ARCHIVED', archived_at=#{now},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status='ACTIVE'"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}")
    int archiveMemory(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                      @Param("expectedContent") String expectedContent,
                      @Param("expectedTitle") String expectedTitle,
                      @Param("expectedSummary") String expectedSummary,
                      @Param("expectedWhy") String expectedWhy,
                      @Param("expectedAppliesWhen") String expectedAppliesWhen,
                      @Param("now") Date now);

    /**
     * 还原：保留条文字写回整理前 5 个字段 + 重算类型 / 主题键。
     * WHERE 带 ACTIVE + 完整 5 字段 CAS（当前 5 字段 = 合并后的文字；整理后又被用户改过则不覆盖）
     * + 同主题冲突守卫。
     */
    @Update("UPDATE assistant_memory SET content=#{content},"
        + " title=#{title,jdbcType=VARCHAR}, summary=#{summary,jdbcType=VARCHAR},"
        + " why=#{why,jdbcType=VARCHAR}, applies_when=#{appliesWhen,jdbcType=VARCHAR},"
        + " memory_type=#{memoryType}, topic_key=#{topicKey,jdbcType=VARCHAR},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status='ACTIVE'"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}"
        + " AND (#{topicKey,jdbcType=VARCHAR} IS NULL OR NOT EXISTS (SELECT 1 FROM assistant_memory x"
        + "   WHERE x.tenant_id=#{tenantId} AND x.user_id=#{userId} AND x.del_flag='0'"
        + "   AND x.status='ACTIVE' AND x.topic_key=#{topicKey,jdbcType=VARCHAR} AND x.id <> #{id}))")
    int restoreKeeperText(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                          @Param("content") String content, @Param("title") String title,
                          @Param("summary") String summary, @Param("why") String why,
                          @Param("appliesWhen") String appliesWhen, @Param("memoryType") String memoryType,
                          @Param("topicKey") String topicKey,
                          @Param("expectedContent") String expectedContent,
                          @Param("expectedTitle") String expectedTitle,
                          @Param("expectedSummary") String expectedSummary,
                          @Param("expectedWhy") String expectedWhy,
                          @Param("expectedAppliesWhen") String expectedAppliesWhen,
                          @Param("now") Date now);

    /**
     * 还原：被并入 / 被归档 / 去重被替代的条目恢复为 ACTIVE（清 superseded_by / archived_at）。
     * 完整 5 字段 CAS 防覆盖用户编辑；同主题冲突时 0 行（调用方改为留作归档并记部分成功）。
     */
    @Update("UPDATE assistant_memory SET status='ACTIVE', superseded_by=NULL, archived_at=NULL,"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status IN ('SUPERSEDED', 'ARCHIVED')"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}"
        + " AND (topic_key IS NULL OR NOT EXISTS (SELECT 1 FROM assistant_memory x"
        + "   WHERE x.tenant_id=#{tenantId} AND x.user_id=#{userId} AND x.del_flag='0'"
        + "   AND x.status='ACTIVE' AND x.topic_key=assistant_memory.topic_key AND x.id <> #{id}))")
    int reactivateMemory(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                         @Param("expectedContent") String expectedContent,
                         @Param("expectedTitle") String expectedTitle,
                         @Param("expectedSummary") String expectedSummary,
                         @Param("expectedWhy") String expectedWhy,
                         @Param("expectedAppliesWhen") String expectedAppliesWhen,
                         @Param("now") Date now);

    /** 还原撞同主题冲突的一条：留作 ARCHIVED（清 superseded_by、补 archived_at）；带完整 5 字段 CAS */
    @Update("UPDATE assistant_memory SET status='ARCHIVED', superseded_by=NULL, archived_at=#{now},"
        + " update_by=#{userId}, update_time=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND del_flag='0' AND status IN ('SUPERSEDED', 'ARCHIVED')"
        + " AND content IS NOT DISTINCT FROM #{expectedContent,jdbcType=VARCHAR}"
        + " AND title IS NOT DISTINCT FROM #{expectedTitle,jdbcType=VARCHAR}"
        + " AND summary IS NOT DISTINCT FROM #{expectedSummary,jdbcType=VARCHAR}"
        + " AND why IS NOT DISTINCT FROM #{expectedWhy,jdbcType=VARCHAR}"
        + " AND applies_when IS NOT DISTINCT FROM #{expectedAppliesWhen,jdbcType=VARCHAR}")
    int archiveConflictOnRestore(@Param("id") Long id, @Param("tenantId") String tenantId,
                                 @Param("userId") Long userId,
                                 @Param("expectedContent") String expectedContent,
                                 @Param("expectedTitle") String expectedTitle,
                                 @Param("expectedSummary") String expectedSummary,
                                 @Param("expectedWhy") String expectedWhy,
                                 @Param("expectedAppliesWhen") String expectedAppliesWhen,
                                 @Param("now") Date now);

    /** 清除通道 / 真库探针清理：按 (租户, 用户) 物理删整理批次行 */
    @Delete("DELETE FROM assistant_memory_consolidation_batch WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 候选扫描结果行（字段名与 SQL 别名 snake_case → camelCase 对应） */
    class ConsolidationCandidate {
        private String tenantId;
        private Long userId;
        private String triggerReason;

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long userId) {
            this.userId = userId;
        }

        public String getTriggerReason() {
            return triggerReason;
        }

        public void setTriggerReason(String triggerReason) {
            this.triggerReason = triggerReason;
        }
    }
}
