package com.smartdock.shared.invite.domain;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import com.smartdock.shared.invite.mapper.SysUserInviteMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q5-1 SQL 口径：哈希唯一、DB 时钟判过期、原子消费条件、跨租户显式条件、
 * CAS 转交负责人、角色同步幂等；以及 baseline + 增量 migration 同时落盘。
 *
 * @author smartdock
 */
@Tag("local")
class InviteSqlContractTest {

    private static String sql(Class<?> mapper, String methodName, Class<?>... params) throws Exception {
        Method method = mapper.getDeclaredMethod(methodName, params);
        Insert insert = method.getAnnotation(Insert.class);
        if (insert != null) {
            assertTenantIgnored(method);
            return String.join(" ", insert.value());
        }
        Select select = method.getAnnotation(Select.class);
        if (select != null) {
            assertTenantIgnored(method);
            return String.join(" ", select.value());
        }
        Update update = method.getAnnotation(Update.class);
        if (update != null) {
            assertTenantIgnored(method);
            return String.join(" ", update.value());
        }
        Delete delete = method.getAnnotation(Delete.class);
        if (delete != null) {
            assertTenantIgnored(method);
            return String.join(" ", delete.value());
        }
        throw new AssertionError("没有 SQL 注解: " + mapper.getSimpleName() + "." + methodName);
    }

    private static void assertTenantIgnored(Method method) {
        InterceptorIgnore ignore = method.getAnnotation(InterceptorIgnore.class);
        assertTrue(ignore != null && "true".equals(ignore.tenantLine()),
            "手写表 SQL 必须显式 @InterceptorIgnore(tenantLine = \"true\") 且自带租户条件: " + method.getName());
    }

    private static String read(String relative) throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))) {
                return Files.readString(p.resolve(relative), StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根");
    }

    @Test
    void 邀请插入SQL的每个占位参数都必须在实体上有对应属性() throws Exception {
        String insert = sql(SysUserInviteMapper.class, "insertInvite", UserInvite.class);
        var matcher = java.util.regex.Pattern.compile("#\\{([A-Za-z0-9_]+)\\}").matcher(insert);
        while (matcher.find()) {
            String prop = matcher.group(1);
            boolean exists = false;
            for (Class<?> c = UserInvite.class; c != null && !exists; c = c.getSuperclass()) {
                try {
                    c.getDeclaredMethod("get" + Character.toUpperCase(prop.charAt(0)) + prop.substring(1));
                    exists = true;
                } catch (NoSuchMethodException ignored) {
                    // 继续找父类
                }
            }
            assertTrue(exists, "insertInvite 占位 #{" + prop + "} 在 UserInvite 上没有 getter——MyBatis 实跑必报 ReflectionException");
        }
    }

    @Test
    void 邀请表_SQL只用哈希与DB时钟_撤销与列表显式租户条件() throws Exception {
        String insert = sql(SysUserInviteMapper.class, "insertInvite", UserInvite.class);
        assertTrue(insert.contains("token_hash"));
        assertTrue(insert.contains("clock_timestamp() + interval '24 hours'"), "过期时间必须 DB 时钟 +24h");
        assertFalse(insert.contains(" #{token} "), "库里不许有明文 token 列");

        String selectValid = sql(SysUserInviteMapper.class, "selectValidByHash", String.class);
        assertTrue(selectValid.contains("token_hash = #{tokenHash}"));
        assertTrue(selectValid.contains("used_at is null"));
        assertTrue(selectValid.contains("revoked_at is null"));
        assertTrue(selectValid.contains("expire_at > clock_timestamp()"));

        String consume = sql(SysUserInviteMapper.class, "consume", String.class, Long.class, Long.class);
        assertTrue(consume.contains("token_hash = #{tokenHash}"));
        assertTrue(consume.contains("used_at is null"));
        assertTrue(consume.contains("revoked_at is null"));
        assertTrue(consume.contains("expire_at > clock_timestamp()"));
        assertTrue(consume.contains("used_by_user_id = #{usedByUserId}"));

        String revoke = sql(SysUserInviteMapper.class, "revoke", Long.class, String.class, Long.class);
        assertTrue(revoke.contains("tenant_id = #{tenantId}"), "撤销必须带当前租户条件防跨租户");
        assertTrue(revoke.contains("used_at is null and revoked_at is null"));

        String page = sql(SysUserInviteMapper.class, "selectInvitePage", Page.class, String.class);
        assertTrue(page.contains("where i.tenant_id = #{tenantId}"));
        assertFalse(page.toLowerCase().contains("token_hash"), "列表查询不查哈希列");
        assertFalse(page.contains("i.token"), "列表查询不返回 token");
        assertTrue(page.contains("clock_timestamp()"), "状态按 DB 时钟推导");

        String cleanup = sql(SysUserInviteMapper.class, "deleteExpiredBatch", int.class);
        assertTrue(cleanup.contains("interval '30 days'"));
        assertTrue(cleanup.contains("interval '7 days'"));
        assertTrue(cleanup.contains("limit #{limit}"));
    }

    @Test
    void 负责人转交SQL_锁CAS与角色幂等绑定() throws Exception {
        String transfer = sql(SysDeploymentMapper.class, "transferOwner", Long.class, Long.class, Long.class);
        assertTrue(transfer.contains("owner_user_id = #{newOwnerUserId}"));
        assertTrue(transfer.contains("version = version + 1"));
        assertTrue(transfer.contains("where id = 1 and version = #{expectedVersion}"), "必须 CAS 版本条件");

        String delete = sql(SysDeploymentMapper.class, "deletePlatformAdminBindings", Long.class);
        assertTrue(delete.contains("role_key in ('platform_admin', 'superadmin')"));
        assertTrue(delete.contains("user_id = #{userId}"));

        String grant = sql(SysDeploymentMapper.class, "grantRoleIfAbsent", Long.class, Long.class);
        assertTrue(grant.contains("where not exists"), "角色绑定必须幂等");
        assertTrue(grant.contains("user_id = #{userId}") && grant.contains("role_id = #{roleId}"));

        String role = sql(SysDeploymentMapper.class, "selectRoleIdByKeyAndTenant", String.class, String.class);
        assertTrue(role.contains("tenant_id = #{tenantId}") && role.contains("role_key = #{roleKey}"));
    }

    @Test
    void 基线与增量迁移都写入邀请表_迁移可重复执行() throws Exception {
        String baseline = read("backend/script/sql/baseline/01_schema.sql");
        assertTrue(baseline.contains("CREATE TABLE public.sys_user_invite"));
        int start = baseline.indexOf("CREATE TABLE public.sys_user_invite");
        int end = baseline.indexOf(");", start);
        assertTrue(end > start);
        String tableBlock = baseline.substring(start, end);
        assertTrue(tableBlock.contains("token_hash character(64) NOT NULL"));
        assertTrue(tableBlock.contains("expire_at timestamp(6) without time zone NOT NULL"));
        assertTrue(tableBlock.contains("used_at"));
        assertTrue(tableBlock.contains("used_by_user_id"));
        assertTrue(tableBlock.contains("revoked_at"));
        assertTrue(tableBlock.contains("tenant_id"));
        assertTrue(tableBlock.contains("inviter_user_id"));
        assertTrue(tableBlock.contains("role_id"));
        assertFalse(tableBlock.contains("token character"), "表里不能有明文 token 列");
        assertTrue(baseline.contains("CREATE UNIQUE INDEX uk_sys_user_invite_token_hash"));

        String migration = read("backend/script/sql/migration/20261216_q5_user_invite.sql");
        assertTrue(migration.contains("CREATE TABLE IF NOT EXISTS public.sys_user_invite"));
        assertTrue(migration.contains("CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_user_invite_token_hash"));
        assertTrue(migration.contains("CREATE INDEX IF NOT EXISTS idx_sys_user_invite_tenant_created"));
        assertTrue(migration.contains("CREATE INDEX IF NOT EXISTS idx_sys_user_invite_expire_at"));
    }
}
