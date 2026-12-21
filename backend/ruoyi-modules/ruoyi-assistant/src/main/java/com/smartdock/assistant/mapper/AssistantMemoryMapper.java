package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AssistantMemory;

import java.util.Date;
import java.util.List;

/**
 * 助手长期记忆 Mapper（二站④ AU-53）。显式租户谓词红线同
 * {@link AssistantFavoriteMapper}（@InterceptorIgnore + SQL 显式 tenant_id）——
 * 助手链路在流线程裸租户上下文跑（PD-2 契约），禁依赖行级插件自动拼租户。
 *
 * <p>ckys3 解锁板题7/题8/题10（2026-11-12）：清单按状态分档（ACTIVE/SUPERSEDED/ARCHIVED）、
 * 编辑改内容、同主题覆盖留痕、last_used_at 回写、90 天归档。所有写语句都带
 * tenant_id+user_id 双谓词（属主越权=影响 0 行）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantMemoryMapper extends BaseMapper<AssistantMemory> {

    /** 用户记忆清单（新→旧；属主+租户双谓词） */
    @Select("SELECT * FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' ORDER BY id DESC")
    List<AssistantMemory> listByUser(@Param("tenantId") String tenantId,
                                        @Param("userId") Long userId);

    /** 按状态取清单（题7/题10：ACTIVE 主列表；SUPERSEDED/ARCHIVED 历史区） */
    @Select("SELECT * FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' AND status=#{status} ORDER BY id DESC")
    List<AssistantMemory> listByUserStatus(@Param("tenantId") String tenantId,
                                              @Param("userId") Long userId,
                                              @Param("status") String status);

    /** 生效中条数（容量闸+记忆页条数用量；只算 ACTIVE） */
    @Select("SELECT COUNT(*) FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' AND status='ACTIVE'")
    int countByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 按内容精确查重（同内容幂等不双落） */
    @Select("SELECT COUNT(*) FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND content=#{content} AND del_flag='0' AND status='ACTIVE'")
    int countByContent(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                       @Param("content") String content);

    /** 同主题的生效中条目（题8：命中则被新条覆盖；可能多条→全归档） */
    @Select("SELECT * FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND topic_key=#{topicKey} AND del_flag='0' AND status='ACTIVE'")
    List<AssistantMemory> listActiveByTopic(@Param("tenantId") String tenantId,
                                               @Param("userId") Long userId,
                                               @Param("topicKey") String topicKey);

    /** 按编号批量取本人的生效记忆（关联编号归属过滤用；显式租户+用户+ACTIVE+未删，不依赖插件） */
    @Select("<script>SELECT * FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND del_flag='0' AND status='ACTIVE' AND id IN"
        + " <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + " ORDER BY id DESC</script>")
    List<AssistantMemory> listActiveByIds(@Param("tenantId") String tenantId,
                                          @Param("userId") Long userId,
                                          @Param("ids") List<Long> ids);

    /** 本人改一条卡片（题7 行内编辑；属主+租户双谓词，改他人=0 行）。
     *  正文 + 结构化 5 字段 + 类型/主题键/来源一条 UPDATE 写完——分两段写会留下「内容新、主题旧」的中间态。 */
    @Update("UPDATE assistant_memory SET content=#{content},"
        + " memory_type=#{memoryType,jdbcType=VARCHAR}, topic_key=#{topicKey,jdbcType=VARCHAR},"
        + " title=#{title,jdbcType=VARCHAR}, summary=#{summary,jdbcType=VARCHAR},"
        + " why=#{why,jdbcType=VARCHAR}, applies_when=#{appliesWhen,jdbcType=VARCHAR},"
        + " related_ids=#{relatedIds,jdbcType=VARCHAR}, source=#{source,jdbcType=VARCHAR},"
        + " update_by=#{userId}, update_time=#{updateTime}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'")
    int updateOwnCard(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                      @Param("id") Long id, @Param("content") String content,
                      @Param("memoryType") String memoryType, @Param("topicKey") String topicKey,
                      @Param("title") String title, @Param("summary") String summary,
                      @Param("why") String why, @Param("appliesWhen") String appliesWhen,
                      @Param("relatedIds") String relatedIds, @Param("source") String source,
                      @Param("updateTime") Date updateTime);

    /**
     * 同主题覆盖留痕（题8：旧条→SUPERSEDED + 指向新条）。
     *
     * <p>WHERE 必须带 {@code status='ACTIVE'}（批 7 多审 P1，scratch 真库探针实证）：
     * 并发输家的陈旧快照会把赢家已腾走/归档任务已处理的行再 UPDATE 一遍——没有这个谓词时
     * rowCount 仍为 1，会记出假「已覆盖」并把 ARCHIVED 翻回 SUPERSEDED；带上后陈旧轮
     * 返回 0 行，调用方据此不进 overwritten/台账。</p>
     */
    @Update("UPDATE assistant_memory SET status='SUPERSEDED', superseded_by=#{newId},"
        + " update_by=#{userId}, update_time=#{updateTime}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id} AND del_flag='0'"
        + " AND status='ACTIVE'")
    int supersedeOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                     @Param("id") Long id, @Param("newId") Long newId,
                     @Param("updateTime") Date updateTime);

    /** 注入命中后回写 last_used_at（题10：归档判据；只动 ACTIVE 行） */
    @Update("<script>UPDATE assistant_memory SET last_used_at=#{now}"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND status='ACTIVE' AND id IN"
        + " <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + "</script>")
    int touchUsed(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                  @Param("ids") List<Long> ids, @Param("now") Date now);

    /**
     * 90 天未用归档（题10 案1）。
     *
     * <p>只归档 last_used_at 非空且早于阈值的 ACTIVE 行——从未被注入过的条目不按创建时间
     * 误伤（拍板页口径：不是按创建时间）。归档不删数据，可恢复。</p>
     */
    @Update("UPDATE assistant_memory SET status='ARCHIVED', archived_at=#{now}"
        + " WHERE status='ACTIVE' AND del_flag='0' AND last_used_at IS NOT NULL"
        + " AND last_used_at < #{before}")
    int archiveStale(@Param("before") Date before, @Param("now") Date now);

    /** 清空本人全部（题10：含归档/历史；物理删——用户明确要求「想重来能清空」） */
    @Delete("DELETE FROM assistant_memory WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int clearAllOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 清除通道：按 (tenant,user) 物理删全部记忆 */
    @Delete("DELETE FROM assistant_memory WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 本人删单条（属主+租户双谓词；物理删——记忆无审计追责诉求，量级小） */
    @Delete("DELETE FROM assistant_memory WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{userId} AND id=#{id}")
    int deleteOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                  @Param("id") Long id);
}
