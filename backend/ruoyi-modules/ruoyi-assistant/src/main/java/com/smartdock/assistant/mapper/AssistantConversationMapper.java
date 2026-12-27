package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AssistantConversation;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 助手会话 Mapper（批G G2）。显式租户谓词红线同 {@code AssistantConfigMapper}。
 *
 * <p>本接口 2026-11-20 由 legacy.mapper 原样迁入（批 7 · 7B，Q2 ★ 按用途三分）：新根
 * query / meta 服务直接用它，规则 8 禁止新根 service/query import legacy。legacy 侧
 * 各服务改为 import 本接口（legacy→新根是合法方向）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantConversationMapper extends BaseMapper<AssistantConversation> {

    /** thread 归属首绑（并发下唯一索引吸收竞态，同键异主由 service 校验拒 403）。
     *  folder_id / folder_task 一并写入；folder_task 缺失时落表默认值 '0'（防 NOT NULL 列报错）。 */
    @Insert("INSERT INTO assistant_conversation (id, tenant_id, user_id, thread_id, title, folder_id, folder_task, expert_id, team_id, create_time)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.userId}, #{c.threadId}, #{c.title}, #{c.folderId},"
        + " COALESCE(#{c.folderTask}, '0'), #{c.expertId,jdbcType=BIGINT}, #{c.teamId,jdbcType=BIGINT}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (tenant_id, thread_id) DO NOTHING")
    int insertIgnoreThread(@Param("c") AssistantConversation conversation);

    /**
     * 草稿会话首绑（Q13）：新会话首次上传自动建草稿（is_draft='1'，列表/统计/配额不出现）。
     * 唯一键吸收并发；同 thread 异主由 service 回查后按不存在处理（防探测）。
     */
    @Insert("INSERT INTO assistant_conversation (id, tenant_id, user_id, thread_id, title, is_draft, is_pinned, expert_id, create_time)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.userId}, #{c.threadId}, #{c.title}, '1', '0',"
        + " #{c.expertId,jdbcType=BIGINT}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (tenant_id, thread_id) DO NOTHING")
    int insertDraftIgnore(@Param("c") AssistantConversation conversation);

    /**
     * 项目任务首建（历史字段名 folder_task；图标接线板 Q1补-1，2026-12-18 时叫「文件夹任务」）：
     * 从左侧项目列表上传本地文件夹新建项目后，建项目下的第一条任务行
     * （is_draft='0'、status='ACTIVE'、folder_task='1'、folder_id=所属项目、is_pinned='0'、del_flag='0'），
     * 文件随后传到该项目共享目录。
     * 唯一键吸收并发连点；同 thread 异主由 service 回查后拒 403。
     */
    @Insert("INSERT INTO assistant_conversation (id, tenant_id, user_id, thread_id, title, folder_id, last_message_time, status,"
        + " is_draft, is_pinned, folder_task, del_flag, create_time, expert_id)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.userId}, #{c.threadId}, #{c.title}, #{c.folderId}, CURRENT_TIMESTAMP, 'ACTIVE',"
        + " '0', '0', '1', '0', CURRENT_TIMESTAMP, #{c.expertId,jdbcType=BIGINT})"
        + " ON CONFLICT (tenant_id, thread_id) DO NOTHING")
    int insertFolderTaskIgnore(@Param("c") AssistantConversation conversation);

    /**
     * 项目草稿首建（契约 §3.7.1）：项目内新任务首句前上传/建草稿时落 is_draft='1'、folder_id=folderId、
     * folder_task='1' 的占位行；首句发送时由 RunLedgerService 转正。唯一键吸收并发；同 thread 异主由 service 回查后拒 403。
     */
    @Insert("INSERT INTO assistant_conversation (id, tenant_id, user_id, thread_id, title, folder_id, folder_task, status,"
        + " is_draft, is_pinned, del_flag, expert_id, create_time, update_time)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.userId}, #{c.threadId}, #{c.title}, #{c.folderId}, '1',"
        + " COALESCE(#{c.status}, 'ACTIVE'), '1', '0', '0', #{c.expertId,jdbcType=BIGINT},"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (tenant_id, thread_id) DO NOTHING")
    int insertProjectDraftIgnore(@Param("c") AssistantConversation conversation);

    /**
     * 普通草稿挂入项目（契约 §3.7.1 / §3.9）：仅 is_draft='1' 且尚未归属项目的本人行可改挂；
     * 返回 1=成功改挂，0=行不存在/异主/已非草稿/已有归属（service 回查区分后 409）。
     */
    @Update("UPDATE assistant_conversation SET folder_id=#{folderId}, folder_task='1', update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId}"
        + " AND is_draft='1' AND folder_id IS NULL AND del_flag='0'")
    int bindDraftFolder(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                        @Param("threadId") String threadId, @Param("folderId") Long folderId);

    /**
     * 旧格式项目任务（folder_task='1' 且 folder_id IS NULL）补挂项目：仅正式本人行可挂，
     * 返回 1=成功，0=不存在/异主/已有归属/仍是草稿（service 回查区分）。
     */
    @Update("UPDATE assistant_conversation SET folder_id=#{folderId}, folder_task='1', update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}"
        + " AND folder_id IS NULL AND del_flag='0' AND is_draft='0'")
    int bindFolder(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                   @Param("id") Long id, @Param("folderId") Long folderId);

    /** 首条消息发送事务转正（Q13）：草稿 → 正式会话，同时补标题/最后消息时间。 */
    @Update("UPDATE assistant_conversation SET is_draft='0',"
        + " title=COALESCE(NULLIF(title, ''), #{title}),"
        + " last_message_time=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId}"
        + " AND is_draft='1' AND del_flag='0'")
    int promoteDraft(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                     @Param("threadId") String threadId, @Param("title") String title);

    /** 按 (tenant, thread) 取会话（显式谓词） */
    @Select("SELECT * FROM assistant_conversation WHERE tenant_id=#{tenantId} AND thread_id=#{threadId} AND del_flag='0'")
    AssistantConversation selectByThread(@Param("tenantId") String tenantId, @Param("threadId") String threadId);


    /** 归属校验取会话（本人可见才返回行） */
    @Select("SELECT * FROM assistant_conversation WHERE tenant_id=#{tenantId} AND id=#{id} AND user_id=#{userId} AND del_flag='0'")
    AssistantConversation selectOwned(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("userId") Long userId);

    /**
     * 消息到达即刷新列表排序键。
     *
     * <p>批 10（2026-11-22）补 {@code user_id} 谓词：原先只有 tenant+id。核实过三条生产调用链
     * （{@code AssistantRunRecorder} 的两处、{@code AssistantCompactionMiddleware} 的
     * {@code resolve}、{@code AutomationRunner}），conversationId 一律来自 run 登记行或
     * {@code conversationByThread} 的服务端查询，**没有一条来自客户端入参**——所以这是
     * <b>纵深防御缺失，不是可利用的越权</b>。补谓词的理由是别让它成为将来某条新调用链的陷阱：
     * 排序键被异主刷新本身不泄数据，但「按 id 就能改别人的行」这个形态不该留在 mapper 上。</p>
     *
     * <p>批 10 多审 SQL 席 P2（2026-11-22）：补 {@code del_flag='0'} 与同文件
     * {@link #selectByThread} / {@link #selectOwned} / {@link #updateTitleIfMatch} /
     * {@link #updateTodo} 的谓词形态对齐。当前能到达本方法的链路其会话行必然未删
     * （上游查询全部带该谓词），故无行为变化；补齐是为了消除「同文件五种写法」的形态不一致——
     * 软删行被迟到消息刷新排序键还会推迟 {@link #deleteExpired} 的物理清理。</p>
     */
    @Update("UPDATE assistant_conversation SET last_message_time=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND user_id=#{userId} AND del_flag='0'")
    int touch(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("userId") Long userId);

    /** 标题侧车 CAS 写回（ZCode 对齐 Q1，批A 2026-10-10）：仅当标题仍是初始截断值时覆盖——
     *  用户已重命名或已被写过时 0 行命中，静默放弃（零加列实现 titleSource 语义） */
    @Update("UPDATE assistant_conversation SET title=#{newTitle}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND thread_id=#{threadId} AND title=#{expectedTitle} AND del_flag='0'")
    int updateTitleIfMatch(@Param("tenantId") String tenantId, @Param("threadId") String threadId,
                           @Param("expectedTitle") String expectedTitle, @Param("newTitle") String newTitle);

    /** TODO 清单整表替换落库（ZCode 对齐 Q2，批A；JSON 数组字符串） */
    @Update("UPDATE assistant_conversation SET todo_items=#{todoJson}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND thread_id=#{threadId} AND del_flag='0'")
    int updateTodo(@Param("tenantId") String tenantId, @Param("threadId") String threadId,
                   @Param("todoJson") String todoJson);

    /** 保留期清理：按上限分批物理删（conversation 按最后活动 180 天；置顶豁免、草稿走 7 天专清） */
    @Delete("DELETE FROM assistant_conversation WHERE id IN (SELECT id FROM assistant_conversation"
        + " WHERE COALESCE(last_message_time, create_time) < (CURRENT_TIMESTAMP - INTERVAL '180 days')"
        + " AND is_pinned='0' AND is_draft='0' LIMIT #{batch})")
    int deleteExpired(@Param("batch") int batch);

    /** 草稿 7 天清理候选：无消息、无附件记录、未置顶的草稿且建 > N 天（盘上文件由服务先核再删）。
     *  按 id 游标分页（afterId 之后取下一批），避免首屏全是有文件的草稿时后面可删行永远饿死。 */
    @Select("SELECT * FROM assistant_conversation c WHERE c.is_draft='1' AND c.del_flag='0' AND c.is_pinned='0'"
        + " AND c.folder_id IS NULL"
        + " AND c.create_time < (CURRENT_TIMESTAMP - make_interval(days => #{days}))"
        + " AND c.id > #{afterId}"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_message m WHERE m.conversation_id=c.id)"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_attachment a WHERE a.tenant_id=c.tenant_id"
        + "   AND a.thread_id=c.thread_id AND a.del_flag='0')"
        + " ORDER BY c.id ASC LIMIT #{batch}")
    List<AssistantConversation> selectStaleDrafts(@Param("days") int days, @Param("batch") int batch,
                                                  @Param("afterId") long afterId);

    /** 草稿物理删除（仅 is_draft='1' 且未归属项目守卫，防误删已转正/项目草稿会话）。 */
    @Delete("DELETE FROM assistant_conversation WHERE id=#{id} AND is_draft='1' AND folder_id IS NULL")
    int deleteDraft(@Param("id") Long id);

    /** 置顶/取消置顶（本人会话；返回 0=不存在或异主）。 */
    @Update("UPDATE assistant_conversation SET is_pinned=#{pinned}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND user_id=#{userId} AND del_flag='0'")
    int updatePinned(@Param("tenantId") String tenantId, @Param("id") Long id,
                     @Param("userId") Long userId, @Param("pinned") String pinned);

    /** 租户清除通道：按 (tenant,user) 物理删 */
    @Delete("DELETE FROM assistant_conversation WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 保留期到期前 7 天提醒候选：最近活动落在 180 天窗口前 7 天内的非置顶正式会话。
     *  按 (tenant_id, user_id) 游标分页稳定推进，窗口天数由保留期常量传入（不硬编码）。 */
    @Select("<script>"
        + "SELECT tenant_id, user_id, MIN(COALESCE(last_message_time, create_time)) AS expire_at"
        + " FROM assistant_conversation WHERE del_flag='0' AND is_draft='0' AND is_pinned='0'"
        + " AND COALESCE(last_message_time, create_time) &lt; (CURRENT_TIMESTAMP - make_interval(days =&gt; #{beforeDays}))"
        + " AND COALESCE(last_message_time, create_time) &gt;= (CURRENT_TIMESTAMP - make_interval(days =&gt; #{retentionDays}))"
        + "<if test='afterTenantId != null and afterUserId != null'>"
        + " AND (tenant_id &gt; #{afterTenantId} OR (tenant_id = #{afterTenantId} AND user_id &gt; #{afterUserId}))"
        + "</if>"
        + " GROUP BY tenant_id, user_id ORDER BY tenant_id ASC, user_id ASC LIMIT #{batch}"
        + "</script>")
    List<Map<String, Object>> selectExpiringSoon(@Param("beforeDays") int beforeDays,
        @Param("retentionDays") int retentionDays, @Param("batch") int batch,
        @Param("afterTenantId") String afterTenantId, @Param("afterUserId") Long afterUserId);

    /** 本人数据导出：本人全部会话（含草稿/归档，只读）。 */
    @Select("SELECT * FROM assistant_conversation WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND del_flag='0' ORDER BY id ASC")
    List<AssistantConversation> selectAllOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 080/ISSUE-R13-3 修配套：清人前取该用户全部 thread（含已归档/软删行——悬挂缓存
     *  按_thread_键驻留，与行可见性无关）；purgeUser 删行后据此逐 thread 清内存缓存 */
    @Select("SELECT thread_id FROM assistant_conversation WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    List<String> threadIdsOfUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内新建的正式会话数（草稿不算） */
    @Select("SELECT count(1) FROM assistant_conversation WHERE tenant_id=#{tenantId}"
        + " AND del_flag='0' AND is_draft='0' AND create_time >= #{from} AND create_time < #{to}")
    long countCreatedBetween(@Param("tenantId") String tenantId,
                             @Param("from") Date from, @Param("to") Date to);
}
