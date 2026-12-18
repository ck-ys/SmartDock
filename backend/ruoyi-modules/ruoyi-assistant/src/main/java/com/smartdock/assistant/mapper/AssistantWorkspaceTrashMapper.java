package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantWorkspaceTrash;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话文件回收站 Mapper（三张板并行 Q1，2026-12-17）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}：写方 / 清理任务可能没有请求上下文，
 * 面向会话 / 用户的写查删都显式传参、SQL 自带租户与归属谓词（与 {@code AssistantSkillUsageMapper} 同口径）；
 * 仅供后台清理任务使用的 {@code listExpired} / {@code deleteById} 按过期时间 / 主键跨租户处理，不接受外部入参。
 * {@code trash_key} 有唯一索引，按 key 的查 / 删仍带 tenant/user/thread 三重归属谓词，防越权。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantWorkspaceTrashMapper extends BaseMapper<AssistantWorkspaceTrash> {

    /** 某会话的全部回收站条目（按删除时间倒序，新的在前） */
    @Select("SELECT * FROM assistant_workspace_trash"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId}"
        + " ORDER BY deleted_at DESC, id DESC")
    List<AssistantWorkspaceTrash> listBySession(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                                @Param("threadId") String threadId);

    /** 按 trashKey 取某会话的一条（带归属谓词） */
    @Select("SELECT * FROM assistant_workspace_trash"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId} AND trash_key=#{trashKey}")
    AssistantWorkspaceTrash findByKey(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                      @Param("threadId") String threadId, @Param("trashKey") String trashKey);

    /** 删某会话的一条台账（幂等） */
    @Delete("DELETE FROM assistant_workspace_trash"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId} AND trash_key=#{trashKey}")
    int deleteByKey(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                    @Param("threadId") String threadId, @Param("trashKey") String trashKey);

    /** 删某会话的全部台账（草稿会话清理；显式归属谓词，幂等） */
    @Delete("DELETE FROM assistant_workspace_trash"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId}")
    int deleteBySession(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                        @Param("threadId") String threadId);

    /** 删某用户的全部台账（个人数据清除 / 租户注销；显式归属谓词，幂等） */
    @Delete("DELETE FROM assistant_workspace_trash WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int deleteByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 全租户已过期条目（expires_at <= now，按过期时间升序，最多 limit 条）：清理任务分批取 */
    @Select("SELECT * FROM assistant_workspace_trash"
        + " WHERE expires_at <= #{now} ORDER BY expires_at ASC, id ASC LIMIT #{limit}")
    List<AssistantWorkspaceTrash> listExpired(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 按主键删一条（清理任务删完物理文件后落账；幂等） */
    @Delete("DELETE FROM assistant_workspace_trash WHERE id=#{id}")
    int deleteById(@Param("id") Long id);
}
