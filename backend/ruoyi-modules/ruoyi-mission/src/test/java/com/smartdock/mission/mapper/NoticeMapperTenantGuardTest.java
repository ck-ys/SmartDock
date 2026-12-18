package com.smartdock.mission.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Delete;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NoticeMapper 跨租户清理通道的租户拦截器契约守卫（Q20-1 回修）。
 *
 * <p>{@code purgeUser} 是显式传 {@code tenantId}/{@code userId} 的物理删除。平台超管（默认租户
 * 000000）注销租户 X 时，如果方法仍被租户插件追加 {@code tenant_id='000000'}，删除会静默删
 * 0 行、通知残留。此守卫要求：方法级 {@code @InterceptorIgnore(tenantLine = "true")}，SQL 自带
 * 显式租户与用户谓词；接口级不加 ignore，普通通知读写仍走租户插件过滤。</p>
 *
 * @author smartdock
 */
@Tag("local")
class NoticeMapperTenantGuardTest {

    @Test
    void 清理通知方法忽略租户插件且SQL显式带租户与用户条件() throws Exception {
        Method purge = NoticeMapper.class.getMethod("purgeUser", String.class, Long.class);

        InterceptorIgnore ignore = purge.getAnnotation(InterceptorIgnore.class);
        assertThat(ignore)
            .as("purgeUser 必须标 @InterceptorIgnore(tenantLine=\"true\")，跨租户清理才不会被二次拼接当前会话租户")
            .isNotNull();
        assertThat(ignore.tenantLine()).isEqualTo("true");

        Delete delete = purge.getAnnotation(Delete.class);
        assertThat(delete).isNotNull();
        String sql = String.join("", delete.value());
        assertThat(sql).contains("DELETE FROM notice")
            .contains("tenant_id=#{tenantId}")
            .contains("user_id=#{userId}");
    }

    @Test
    void 接口级不忽略租户_普通通知读写仍按租户隔离() {
        assertThat(NoticeMapper.class.getAnnotation(InterceptorIgnore.class))
            .as("不能在接口级忽略租户，否则 myNotices/unreadCount 等普通查询会失去租户隔离")
            .isNull();
    }
}
