package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 分享表 Mapper 手写 SQL 守卫：无 ${}、每参 #{…} 绑定、显式租户/归属谓词；
 * token 查询唯一键全局按 token，其余读/写一律 tenant_id + owner_user_id；撤销/恢复条件防重复与过期恢复；
 * 公开访问计数不暴露 token。
 */
@Tag("local")
class AssistantConversationShareMapperSqlContractTest {

    private static Method method(String name) {
        for (Method m : AssistantConversationShareMapper.class.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new AssertionError("分享 Mapper 缺方法 " + name);
    }

    private static String sql(String name) {
        Method m = method(name);
        Select sel = m.getAnnotation(Select.class);
        Insert ins = m.getAnnotation(Insert.class);
        Update upd = m.getAnnotation(Update.class);
        Delete del = m.getAnnotation(Delete.class);
        if (sel != null) {
            return String.join(" ", sel.value());
        }
        if (ins != null) {
            return String.join(" ", ins.value());
        }
        if (upd != null) {
            return String.join(" ", upd.value());
        }
        if (del != null) {
            return String.join(" ", del.value());
        }
        throw new AssertionError(name + " 无 SQL 注解");
    }

    private static List<String> params(String name) {
        List<String> out = new ArrayList<>();
        for (var p : method(name).getParameters()) {
            org.apache.ibatis.annotations.Param ann = p.getAnnotation(org.apache.ibatis.annotations.Param.class);
            out.add(ann != null ? ann.value() : p.getName());
        }
        return out;
    }

    @Test
    void 类级关闭租户插件注入且无美元拼接_每参都有井号绑定() throws Exception {
        InterceptorIgnore ignore = AssistantConversationShareMapper.class.getAnnotation(InterceptorIgnore.class);
        assertThat(ignore).isNotNull();
        assertThat(ignore.tenantLine()).isEqualTo("true");

        Method[] methods = AssistantConversationShareMapper.class.getDeclaredMethods();
        int sqlMethods = 0;
        for (Method m : methods) {
            if (m.getAnnotation(Select.class) == null && m.getAnnotation(Insert.class) == null
                && m.getAnnotation(Update.class) == null && m.getAnnotation(Delete.class) == null) {
                continue;
            }
            sqlMethods++;
            String sql = sql(m.getName());
            assertThat(sql).as(m.getName() + " 不得使用 ${}").doesNotContain("${");
            for (String p : params(m.getName())) {
                if (sql.contains("<foreach")) {
                    continue;
                }
                org.apache.ibatis.annotations.Param ann = null;
                for (var parameter : m.getParameters()) {
                    if (parameter.getName().equals(p)) {
                        ann = parameter.getAnnotation(org.apache.ibatis.annotations.Param.class);
                    }
                }
                // insertShare 用 #{s.xxx} 对象属性绑定，单独在 insertShare 用例检查
                if (sql.contains("#{s.")) {
                    continue;
                }
                assertThat(sql).as(m.getName() + " 参数 " + p + " 必须通过 #{…} 绑定")
                    .containsPattern("#\\{\\s*" + java.util.regex.Pattern.quote(p) + "\\s*}");
            }
        }
        assertThat(sqlMethods).as("反射必须扫到分享 Mapper SQL 方法").isGreaterThanOrEqualTo(9);
    }

    @Test
    void 新建分享写入契约全字段且token占位() {
        String sql = sql("insertShare");
        assertThat(sql).containsIgnoringCase("INSERT INTO assistant_conversation_share");
        for (String col : new String[]{"id", "tenant_id", "owner_user_id", "conversation_id", "title", "token",
            "permission", "turn_indexes", "expires_at", "revoked_at", "last_access_time", "access_count",
            "create_time"}) {
            assertThat(sql).as("插入必须写列 " + col).contains(col);
        }
        for (String binding : new String[]{"#{s.id}", "#{s.tenantId}", "#{s.ownerUserId}", "#{s.conversationId}",
            "#{s.title}", "#{s.token}", "#{s.permission}", "#{s.turnIndexes}", "#{s.expiresAt}",
            "#{s.revokedAt}", "#{s.lastAccessTime}", "#{s.accessCount}"}) {
            assertThat(sql).as("插入必须绑定 " + binding).contains(binding);
        }
    }

    @Test
    void 公开按token唯一查询_管理查询只认本人() {
        String byToken = sql("selectByToken").replaceAll("\\s+", " ");
        assertThat(byToken).containsIgnoringCase("SELECT * FROM assistant_conversation_share");
        assertThat(byToken).containsPattern("\\btoken\\s*=\\s*#\\{token}");
        assertThat(byToken).doesNotContain("${");

        String owned = sql("selectOwned").replaceAll("\\s+", " ");
        assertThat(owned).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(owned).containsPattern("id\\s*=\\s*#\\{id}");
        assertThat(owned).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");

        String mine = sql("selectMine").replaceAll("\\s+", " ");
        assertThat(mine).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(mine).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");
        assertThat(mine).contains("title ILIKE");
        assertThat(mine).containsPattern("\\bkeyword\\s*!=\\s*null");
        assertThat(mine).contains("ORDER BY create_time DESC, id DESC");
        assertThat(mine).contains("LIMIT #{limit} OFFSET #{offset}");
        assertThat(mine).doesNotContain("${");

        String count = sql("countMine").replaceAll("\\s+", " ");
        assertThat(count).containsIgnoringCase("COUNT(*)");
        assertThat(count).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(count).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");
        assertThat(count).contains("title ILIKE");
    }

    @Test
    void 撤销恢复删除归属与状态条件_恢复拒绝已过期() {
        String revoke = sql("revoke").replaceAll("\\s+", " ");
        assertThat(revoke).containsIgnoringCase("UPDATE assistant_conversation_share");
        assertThat(revoke).containsPattern("revoked_at\\s*=\\s*CURRENT_TIMESTAMP");
        assertThat(revoke).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(revoke).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");
        assertThat(revoke).containsPattern("revoked_at\\s+IS\\s+NULL");

        String restore = sql("restore").replaceAll("\\s+", " ");
        assertThat(restore).containsIgnoringCase("UPDATE assistant_conversation_share");
        assertThat(restore).containsPattern("revoked_at\\s*=\\s*NULL");
        assertThat(restore).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(restore).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");
        assertThat(restore).containsPattern("revoked_at\\s+IS\\s+NOT\\s+NULL");
        assertThat(restore).as("未过期才能恢复（SQL 兜底并发过期）").contains("expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP");

        String delete = sql("deleteOwned").replaceAll("\\s+", " ");
        assertThat(delete).containsIgnoringCase("DELETE FROM assistant_conversation_share");
        assertThat(delete).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(delete).containsPattern("id\\s*=\\s*#\\{id}");
        assertThat(delete).containsPattern("owner_user_id\\s*=\\s*#\\{ownerUserId}");
    }

    @Test
    void 访问计数与昵称查询不暴露token且昵称回落用户名() {
        String access = sql("recordAccess").replaceAll("\\s+", " ");
        assertThat(access).containsIgnoringCase("UPDATE assistant_conversation_share");
        assertThat(access).containsPattern("access_count\\s*=\\s*COALESCE\\(access_count, 0\\)\\s*\\+\\s*1");
        assertThat(access).containsPattern("last_access_time\\s*=\\s*CURRENT_TIMESTAMP");
        assertThat(access).containsPattern("id\\s*=\\s*#\\{id}");
        assertThat(access).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(access).doesNotContain("token");

        String nick = sql("selectNickname").replaceAll("\\s+", " ");
        assertThat(nick).containsIgnoringCase("FROM sys_user");
        assertThat(nick).contains("nick_name").contains("user_name").contains("COALESCE");
        assertThat(nick).containsPattern("tenant_id\\s*=\\s*#\\{tenantId}");
        assertThat(nick).containsPattern("user_id\\s*=\\s*#\\{userId}");
        assertThat(nick).contains("del_flag");
        assertThat(nick).containsIgnoringCase("LIMIT 1");
        assertThat(nick).doesNotContain("${");
    }
}
