package com.smartdock.mission.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.mission.domain.Notice;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 微核心: 站内通知 Mapper(无 jsonb 列, MP 标准方法全够; 幂等键插入除外)。
 *
 * @author smartdock
 */
@Mapper
public interface NoticeMapper extends BaseMapper<Notice> {

    /**
     * 带业务幂等键的插入（批4 回修）：同 (tenant_id, user_id, dedup_key) 已存在则跳过。
     *
     * <p>ON CONFLICT 语法与 ProfileEventMapper.insertIgnore 同款（租户拦截器兼容先例）；
     * 部分唯一索引限定 dedup_key IS NOT NULL，普通通知（无键）不受约束。</p>
     */
    @Insert("""
        INSERT INTO notice
            (id, tenant_id, user_id, notice_type, title, content, task_id, read_flag, create_time, dedup_key, ref_url)
        VALUES
            (#{n.id}, #{n.tenantId}, #{n.userId}, #{n.noticeType}, #{n.title}, #{n.content},
             #{n.taskId}, #{n.readFlag}, #{n.createTime}, #{n.dedupKey}, #{n.refUrl})
        ON CONFLICT (tenant_id, user_id, dedup_key) WHERE dedup_key IS NOT NULL DO NOTHING
        """)
    int insertIgnoreDedup(@Param("n") Notice n);

    /** 清除通道（Q20-1）：个人通知按 (tenant,user) 物理删除。
     *  显式传租户跨租户清理（平台超管注销租户 X），方法级忽略租户插件防二次拼接当前会话租户；
     *  其他通知读写仍保留插件租户过滤。 */
    @InterceptorIgnore(tenantLine = "true")
    @Delete("DELETE FROM notice WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);
}
