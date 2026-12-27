package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantConversationShare;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 会话分享 Mapper（Q8-S，2026-12-27 契约 §5）。
 *
 * <p>手写 SQL 全带显式租户/归属谓词，类级关闭租户插件注入；公开读取只按唯一 token，不暴露归属字段。
 * 不提供按 token 的写操作：访问计数只按 id + tenant_id，避免日志/参数面外泄 token。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantConversationShareMapper extends BaseMapper<AssistantConversationShare> {

    /** 新建分享记录（token 唯一索引兜底）。 */
    @Insert("INSERT INTO assistant_conversation_share (id, tenant_id, owner_user_id, conversation_id, title, token,"
        + " permission, turn_indexes, expires_at, revoked_at, last_access_time, access_count, create_time)"
        + " VALUES (#{s.id}, #{s.tenantId}, #{s.ownerUserId}, #{s.conversationId}, #{s.title}, #{s.token},"
        + " #{s.permission}, #{s.turnIndexes}, #{s.expiresAt}, #{s.revokedAt}, #{s.lastAccessTime},"
        + " #{s.accessCount}, CURRENT_TIMESTAMP)")
    int insertShare(@Param("s") AssistantConversationShare share);

    /** 公开访问按全局唯一 token 查一条（是否失效由 service 统一判 404）。 */
    @Select("SELECT * FROM assistant_conversation_share WHERE token=#{token}")
    AssistantConversationShare selectByToken(@Param("token") String token);

    /** 管理端按 id 取本人记录（异主与不存在同判 null）。 */
    @Select("SELECT * FROM assistant_conversation_share WHERE tenant_id=#{tenantId} AND id=#{id}"
        + " AND owner_user_id=#{ownerUserId}")
    AssistantConversationShare selectOwned(@Param("tenantId") String tenantId, @Param("id") Long id,
                                           @Param("ownerUserId") Long ownerUserId);

    /** 我的分享分页列表（按创建时间倒序，id 决胜；keyword 仅按标题 ILIKE）。 */
    @Select("<script>SELECT * FROM assistant_conversation_share"
        + " WHERE tenant_id=#{tenantId} AND owner_user_id=#{ownerUserId}"
        + "<if test='keyword != null and keyword != \"\"'> AND title ILIKE CONCAT('%', #{keyword}, '%')</if>"
        + " ORDER BY create_time DESC, id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AssistantConversationShare> selectMine(@Param("tenantId") String tenantId,
                                                @Param("ownerUserId") Long ownerUserId,
                                                @Param("keyword") String keyword,
                                                @Param("limit") int limit, @Param("offset") int offset);

    /** 我的分享总数（与列表同过滤）。 */
    @Select("<script>SELECT COUNT(*) FROM assistant_conversation_share"
        + " WHERE tenant_id=#{tenantId} AND owner_user_id=#{ownerUserId}"
        + "<if test='keyword != null and keyword != \"\"'> AND title ILIKE CONCAT('%', #{keyword}, '%')</if>"
        + "</script>")
    long countMine(@Param("tenantId") String tenantId, @Param("ownerUserId") Long ownerUserId,
                   @Param("keyword") String keyword);

    /** 撤销：只撤销本人未撤销记录（已撤销幂等由 service 判，不重复写）。 */
    @Update("UPDATE assistant_conversation_share SET revoked_at=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND owner_user_id=#{ownerUserId} AND revoked_at IS NULL")
    int revoke(@Param("tenantId") String tenantId, @Param("id") Long id,
               @Param("ownerUserId") Long ownerUserId);

    /** 恢复：只恢复本人已撤销且未过期记录（过期由 service 400，SQL 兜底并发过期）。 */
    @Update("UPDATE assistant_conversation_share SET revoked_at=NULL"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND owner_user_id=#{ownerUserId}"
        + " AND revoked_at IS NOT NULL AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP)")
    int restore(@Param("tenantId") String tenantId, @Param("id") Long id,
                @Param("ownerUserId") Long ownerUserId);

    /** 物理删除本人分享记录。 */
    @Delete("DELETE FROM assistant_conversation_share WHERE tenant_id=#{tenantId} AND id=#{id}"
        + " AND owner_user_id=#{ownerUserId}")
    int deleteOwned(@Param("tenantId") String tenantId, @Param("id") Long id,
                    @Param("ownerUserId") Long ownerUserId);

    /** 公开访问/导入计数 +1（按 id + tenant_id，不暴露 token）。 */
    @Update("UPDATE assistant_conversation_share SET access_count=COALESCE(access_count, 0) + 1,"
        + " last_access_time=CURRENT_TIMESTAMP WHERE id=#{id} AND tenant_id=#{tenantId}")
    int recordAccess(@Param("id") Long id, @Param("tenantId") String tenantId);

    /** 分享者公开昵称：昵称去空白后回落用户名，再空由 service 回落「用户」；只取未删除用户。 */
    @Select("SELECT COALESCE(NULLIF(u.nick_name, ''), NULLIF(u.user_name, '')) FROM sys_user u"
        + " WHERE u.tenant_id=#{tenantId} AND u.user_id=#{userId} AND u.del_flag='0' LIMIT 1")
    String selectNickname(@Param("tenantId") String tenantId, @Param("userId") Long userId);
}
