package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AssistantUserPref;

import java.util.Date;

/**
 * 常规偏好 Mapper（批C Q8 案1，2026-11-15；2027-01-02 Q3-1 加 patch / initial 写入）。
 *
 * <p>读写都带 tenant_id + user_id 双谓词；缺行=全部默认值。三条写路径都走唯一键
 * {@code uk_asst_user_pref (tenant_id, user_id)}，首写并发不撞键：
 * upsertOwn=全量覆盖（旧客户端默认）；patchOwn=只改传入非 null 的列（其余列保留原值，缺行按默认补齐）；
 * insertInitialOwn=只在缺行时插入（冲突 DO NOTHING，防首次拉取的旧默认回填覆盖另一设备）。</p>
 *
 * <p>注意：{@code @InterceptorIgnore} 在接口级生效，连 BaseMapper 的 insert/selectById 也绕过租户插件——
 * 本接口只允许调下面几个手写方法，禁止直接用 BaseMapper 方法（否则租户条件会丢）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantUserPrefMapper extends BaseMapper<AssistantUserPref> {

    /** 读本人偏好；无行返回 null（服务层填默认值） */
    @Select("SELECT * FROM assistant_user_pref WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    AssistantUserPref selectOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 清除通道：删本人常规偏好 */
    @Delete("DELETE FROM assistant_user_pref WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /**
     * 全量覆盖写（并发安全 UPSERT）；回答偏好三态也在同一条 SQL 内完成：
     * 插入时 null→''（默认风格）；冲突更新时 null（旧客户端未传）→保留库中原值、空串→显式清空。
     */
    @Update("INSERT INTO assistant_user_pref (id, tenant_id, user_id, send_key, stream_output, tools_open,"
        + " auto_retry, motion, answer_size, ask_auto_continue, answer_preference, create_time, update_time)"
        + " VALUES (#{id}, #{tenantId}, #{userId}, #{sendKey}, #{streamOutput}, #{toolsOpen},"
        + " #{autoRetry}, #{motion}, #{answerSize}, #{askAutoContinue},"
        + " COALESCE(#{answerPreference,jdbcType=VARCHAR}, ''), #{now}, #{now})"
        + " ON CONFLICT (tenant_id, user_id) DO UPDATE SET"
        + " send_key=EXCLUDED.send_key, stream_output=EXCLUDED.stream_output, tools_open=EXCLUDED.tools_open,"
        + " auto_retry=EXCLUDED.auto_retry, motion=EXCLUDED.motion, answer_size=EXCLUDED.answer_size,"
        + " ask_auto_continue=EXCLUDED.ask_auto_continue,"
        + " answer_preference=CASE WHEN #{answerPreference,jdbcType=VARCHAR} IS NULL"
        + " THEN assistant_user_pref.answer_preference ELSE EXCLUDED.answer_preference END,"
        + " update_time=EXCLUDED.update_time")
    int upsertOwn(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                  @Param("sendKey") String sendKey, @Param("streamOutput") String streamOutput,
                  @Param("toolsOpen") String toolsOpen, @Param("autoRetry") String autoRetry,
                  @Param("motion") String motion, @Param("answerSize") String answerSize,
                  @Param("askAutoContinue") String askAutoContinue,
                  @Param("answerPreference") String answerPreference, @Param("now") java.util.Date now);

    /**
     * 局部更新写（writeMode=patch，2027-01-02 Q3-1）：单条 UPSERT 原子完成，不先读后改。
     * 传入 null 的列在冲突时保留库中原值（COALESCE）、缺行插入时按默认值补齐；
     * 显式空串（回答偏好）是「已传」值，会把库里改成空串。
     * 字符列 COALESCE 显式 ::text，避免 varchar 与 bpchar 混用时的类型推断歧义。
     */
    @Update("INSERT INTO assistant_user_pref (id, tenant_id, user_id, send_key, stream_output, tools_open,"
        + " auto_retry, motion, answer_size, ask_auto_continue, answer_preference, create_time, update_time)"
        + " VALUES (#{id}, #{tenantId}, #{userId},"
        + " COALESCE(#{sendKey,jdbcType=VARCHAR}, 'enter'),"
        + " COALESCE(#{streamOutput,jdbcType=VARCHAR}, '1'),"
        + " COALESCE(#{toolsOpen,jdbcType=VARCHAR}, '0'),"
        + " COALESCE(#{autoRetry,jdbcType=VARCHAR}, '1'),"
        + " COALESCE(#{motion,jdbcType=VARCHAR}, 'system'),"
        + " COALESCE(#{answerSize,jdbcType=VARCHAR}, 'standard'),"
        + " COALESCE(#{askAutoContinue,jdbcType=VARCHAR}, '1'),"
        + " COALESCE(#{answerPreference,jdbcType=VARCHAR}, ''),"
        + " #{now}, #{now})"
        + " ON CONFLICT (tenant_id, user_id) DO UPDATE SET"
        + " send_key=COALESCE(#{sendKey,jdbcType=VARCHAR}, assistant_user_pref.send_key),"
        + " stream_output=COALESCE(#{streamOutput,jdbcType=VARCHAR}, assistant_user_pref.stream_output::text),"
        + " tools_open=COALESCE(#{toolsOpen,jdbcType=VARCHAR}, assistant_user_pref.tools_open::text),"
        + " auto_retry=COALESCE(#{autoRetry,jdbcType=VARCHAR}, assistant_user_pref.auto_retry::text),"
        + " motion=COALESCE(#{motion,jdbcType=VARCHAR}, assistant_user_pref.motion),"
        + " answer_size=COALESCE(#{answerSize,jdbcType=VARCHAR}, assistant_user_pref.answer_size),"
        + " ask_auto_continue=COALESCE(#{askAutoContinue,jdbcType=VARCHAR}, assistant_user_pref.ask_auto_continue::text),"
        + " answer_preference=COALESCE(#{answerPreference,jdbcType=VARCHAR}, assistant_user_pref.answer_preference),"
        + " update_time=EXCLUDED.update_time")
    int patchOwn(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                 @Param("sendKey") String sendKey, @Param("streamOutput") String streamOutput,
                 @Param("toolsOpen") String toolsOpen, @Param("autoRetry") String autoRetry,
                 @Param("motion") String motion, @Param("answerSize") String answerSize,
                 @Param("askAutoContinue") String askAutoContinue,
                 @Param("answerPreference") String answerPreference, @Param("now") Date now);

    /**
     * 首次初始化写（writeMode=initial，2027-01-02 Q3-1）：只在缺行时插入；冲突 DO NOTHING，
     * 防止某台设备首次拉取的旧默认值回填时覆盖另一台设备已保存的偏好。
     */
    @Update("INSERT INTO assistant_user_pref (id, tenant_id, user_id, send_key, stream_output, tools_open,"
        + " auto_retry, motion, answer_size, ask_auto_continue, answer_preference, create_time, update_time)"
        + " VALUES (#{id}, #{tenantId}, #{userId}, #{sendKey}, #{streamOutput}, #{toolsOpen},"
        + " #{autoRetry}, #{motion}, #{answerSize}, #{askAutoContinue},"
        + " COALESCE(#{answerPreference,jdbcType=VARCHAR}, ''), #{now}, #{now})"
        + " ON CONFLICT (tenant_id, user_id) DO NOTHING")
    int insertInitialOwn(@Param("id") Long id, @Param("tenantId") String tenantId, @Param("userId") Long userId,
                         @Param("sendKey") String sendKey, @Param("streamOutput") String streamOutput,
                         @Param("toolsOpen") String toolsOpen, @Param("autoRetry") String autoRetry,
                         @Param("motion") String motion, @Param("answerSize") String answerSize,
                         @Param("askAutoContinue") String askAutoContinue,
                         @Param("answerPreference") String answerPreference, @Param("now") Date now);
}
