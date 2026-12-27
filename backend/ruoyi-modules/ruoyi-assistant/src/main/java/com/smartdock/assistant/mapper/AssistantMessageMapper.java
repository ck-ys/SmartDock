package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AssistantMessage;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

/**
 * 助手对话原文 Mapper（批G G2）。保留期 90 天；purge 一条龙成员之一。
 *
 * <p>本接口 2026-11-20 由 legacy.mapper 原样迁入（批 7 · 7B，Q2 ★ 按用途三分）：同
 * {@link AssistantConversationMapper}——新根 query 服务直接用它，legacy 侧改为 import 本接口。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantMessageMapper extends BaseMapper<AssistantMessage> {

    /** 本人数据导出：本人全部消息（按时间序）。 */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND user_id=#{userId} ORDER BY id ASC")
    List<AssistantMessage> selectAllOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 历史消息分页读取（本人会话；id 升序=时间序） */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId}"
        + " AND user_id=#{userId} AND superseded_at IS NULL ORDER BY id ASC LIMIT #{limit} OFFSET #{offset}")
    List<AssistantMessage> selectPageOwned(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId,
        @Param("limit") int limit, @Param("offset") int offset);

    /** 尾页读取（本人会话；id 降序取最新 N 条）。批A 二审 P1 回修：ASC 首页在
     *  >100 条长会话上会把「最新回答+压缩分隔条」截掉——压缩后的历史重载必须取尾部 */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId}"
        + " AND user_id=#{userId} AND superseded_at IS NULL ORDER BY id DESC LIMIT #{limit}")
    List<AssistantMessage> selectPageOwnedDesc(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId,
        @Param("limit") int limit);

    /** Q8-S 公开分享读取：本会话未退出消息（按 id 升序=时间序），显式租户+会话+用户谓词；
     *  D-05：只取分享所需列，不带 tool_steps / followup_suggestions 大字段。 */
    @Select("SELECT id, role, content, end_reason, create_time, superseded_at FROM assistant_message"
        + " WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId}"
        + " AND user_id=#{userId} AND superseded_at IS NULL ORDER BY id ASC")
    List<AssistantMessage> selectActiveByConversation(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /** 更早一页（2026-12-01 查漏板 G11）：「加载更早的消息」按 id 游标向前翻——id 降序取
     *  N 条，service 反转回时间序。游标用当前最早一条的 id：翻页期间新消息插入不会错位
     *  （offset 翻页会因新行插入整体后移，翻出重复/漏行）。 */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId}"
        + " AND user_id=#{userId} AND superseded_at IS NULL AND id < #{beforeId} ORDER BY id DESC LIMIT #{limit}")
    List<AssistantMessage> selectBeforeOwned(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId,
        @Param("beforeId") Long beforeId, @Param("limit") int limit);

    /** 按编号取本人一条消息（P1 自动记锚点校验；显式租户+用户双谓词，不依赖插件） */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND id=#{id}")
    AssistantMessage selectByIdOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                     @Param("id") Long id);

    /** 锚点之前、同会话同本人、最近 N 条（P1 自动记读对话尾巴；id 倒序取，调用方翻转回时间序） */
    @Select("SELECT * FROM assistant_message WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId}"
        + " AND user_id=#{userId} AND superseded_at IS NULL AND id < #{beforeId} ORDER BY id DESC LIMIT #{limit}")
    List<AssistantMessage> selectTailBefore(@Param("tenantId") String tenantId,
                                            @Param("conversationId") Long conversationId,
                                            @Param("userId") Long userId,
                                            @Param("beforeId") Long beforeId,
                                            @Param("limit") int limit);

    /** 保留期清理：message>90 天分批物理删（X-04：副本同批删由 job 编排） */
    @Delete("DELETE FROM assistant_message WHERE id IN (SELECT id FROM assistant_message"
        + " WHERE create_time < (CURRENT_TIMESTAMP - INTERVAL '90 days') LIMIT #{batch})")
    int deleteExpired(@Param("batch") int batch);

    /** 租户清除通道成员：按会话集删（先查会话归属再删，service 编排） */
    @Delete("DELETE FROM assistant_message WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 本会话最新一条 assistant 消息（批5 Q7-3：前端 done 后拉追问建议，messageId+followups；
     *  批B B2：补 total_tokens 一列——status 端点带 threadId 时透出上下文占用（环数据源）；
     *  三席审查：仍只取小列，避免每次拉取全量 content/tool_steps 大字段 */
    @Select("SELECT id, followup_suggestions, total_tokens FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='assistant'"
        + " AND superseded_at IS NULL ORDER BY id DESC LIMIT 1")
    AssistantMessage selectLatestAssistant(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /** 批B B1 修：环专用——最新一条 total_tokens 非空的 assistant 行（单行单列）。
     *  与 selectLatestAssistant 刻意不同口径：truncated/中断行 tokens 恒空，若取「最新行」
     *  会被空值行遮蔽，环从有效读数跌回「待测」；此处取「最新有值行」=cline 语义
     *  （最近一次可测量的上下文占用），全空会话返回 null 走环空态 */
    @Select("SELECT total_tokens FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='assistant'"
        + " AND superseded_at IS NULL AND total_tokens IS NOT NULL ORDER BY id DESC LIMIT 1")
    Long selectLatestContextTokens(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /** 专家团 leadTokens 窗口起点：本轮提问（开团记录创建前最近一条 user 消息）的时间（无则 null） */
    @Select("SELECT create_time FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='user'"
        + " AND superseded_at IS NULL AND create_time <= #{before} ORDER BY create_time DESC, id DESC LIMIT 1")
    LocalDateTime selectLatestUserTimeBefore(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId,
        @Param("before") LocalDateTime before);

    /** 专家团 leadTokens 窗口终点：本轮首条 assistant 回复（开团记录创建后最近一条 assistant 消息）的时间（无则 null） */
    @Select("SELECT create_time FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='assistant'"
        + " AND superseded_at IS NULL AND create_time >= #{after} ORDER BY create_time ASC, id ASC LIMIT 1")
    LocalDateTime selectFirstAssistantTimeAfter(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId,
        @Param("after") LocalDateTime after);

    /** 本会话最新一条 user 提问（批5 Q7-3 回修：DESC LIMIT 1 单行单列——七席共识 P1，
     *  原实现借 selectPageOwned ASC 拉最旧 500 行倒扫，>500 条会话会取到远古问题） */
    @Select("SELECT content FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='user'"
        + " AND superseded_at IS NULL ORDER BY id DESC LIMIT 1")
    String selectLatestUserContent(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /** 本会话最新一条 user 消息行 id（2026-11-11 问题表挂靠锚点：run 终态落问题时，
     *  按 thread 串行语义此刻的最新 user 行即该轮提问；同 thread 双 RUNNING 被咨询锁挡住） */
    @Select("SELECT id FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND conversation_id=#{conversationId} AND user_id=#{userId} AND role='user'"
        + " AND superseded_at IS NULL ORDER BY id DESC LIMIT 1")
    Long selectLatestUserMessageId(@Param("tenantId") String tenantId,
        @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    /** 侧车回写追问建议（批5 Q7-3：回答完成后异步 UPDATE，失败=保留空列回退静态池；
     *  tenant_id 谓词=三席共识纵深防御——雪花全局唯一本无越权面，与同 mapper 风格对齐） */
    @Update("UPDATE assistant_message SET followup_suggestions=#{suggestions}"
        + " WHERE id=#{id} AND tenant_id=#{tenantId}")
    int updateFollowupSuggestions(@Param("id") Long id, @Param("tenantId") String tenantId,
        @Param("suggestions") String suggestions);

    /** Q8-E 回退：把该会话该用户 messageId 及其后所有未退出消息标记 superseded（append-only，不物理删）。 */
    @Update("UPDATE assistant_message SET superseded_at=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND conversation_id=#{conversationId} AND user_id=#{userId}"
        + " AND superseded_at IS NULL AND id >= #{messageId}")
    int markSuperseded(@Param("tenantId") String tenantId, @Param("conversationId") Long conversationId,
                       @Param("userId") Long userId, @Param("messageId") Long messageId);

    /** 批6-#2：partial 行原地更新/终局化（content/toolSteps 过 PII 掩码后由调用方传入；
     *  COALESCE 空值=保留原值——收割竞态下缓冲已清时仅转 end_reason 不抹内容） */
    @Update("UPDATE assistant_message SET content=COALESCE(#{content}, content),"
        + " tool_steps=COALESCE(#{toolSteps}, tool_steps), end_reason=#{endReason}"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND role='assistant' AND end_reason='partial'"
        + " AND superseded_at IS NULL")
    int updatePartial(@Param("id") Long id, @Param("tenantId") String tenantId,
        @Param("content") String content, @Param("toolSteps") String toolSteps,
        @Param("endReason") String endReason);

    /** 批6-#2：终道路径删本 run 的 partial 行（真实段落行落库前清重叠内容；
     *  条件 end_reason='partial' 防误删已终局化行 */
    @Delete("DELETE FROM assistant_message WHERE id=#{id} AND tenant_id=#{tenantId}"
        + " AND role='assistant' AND end_reason='partial' AND superseded_at IS NULL")
    int deletePartial(@Param("id") Long id, @Param("tenantId") String tenantId);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内新增消息条数 */
    @Select("SELECT count(1) FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND create_time >= #{from} AND create_time < #{to}")
    long countBetween(@Param("tenantId") String tenantId, @Param("from") Date from, @Param("to") Date to);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内发过消息的活跃成员数 */
    @Select("SELECT count(DISTINCT user_id) FROM assistant_message WHERE tenant_id=#{tenantId}"
        + " AND create_time >= #{from} AND create_time < #{to}")
    long countActiveUsersBetween(@Param("tenantId") String tenantId, @Param("from") Date from, @Param("to") Date to);
}
