package com.smartdock.assistant.service;

import com.smartdock.assistant.mapper.AssistantMessageMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q8-E 消息表 SQL 契约钉：历史回放 / 最新消息 / partial 更新删除全部过滤 {@code superseded_at IS NULL}；
 * markSuperseded 是唯一退出通道（UPDATE 标记，绝不 DELETE），范围必须是 {@code id >= #{messageId}} 且带租户+会话+用户归属谓词；
 * 公开分享读取 selectActiveByConversation 也必须排除已退出消息。
 */
@Tag("local")
class AssistantMessageMapperSqlContractTest {

    private static String sql(String methodName) throws Exception {
        Method target = null;
        for (Method m : AssistantMessageMapper.class.getDeclaredMethods()) {
            if (m.getName().equals(methodName)) {
                target = m;
                break;
            }
        }
        assertThat(target).as("AssistantMessageMapper 缺方法 " + methodName).isNotNull();
        Select sel = target.getAnnotation(Select.class);
        Update upd = target.getAnnotation(Update.class);
        Delete del = target.getAnnotation(Delete.class);
        if (sel != null) {
            return String.join(" ", sel.value());
        }
        if (upd != null) {
            return String.join(" ", upd.value());
        }
        if (del != null) {
            return String.join(" ", del.value());
        }
        throw new AssertionError(methodName + " 没有 SQL 注解");
    }

    private static List<String> paramNames(String methodName) {
        for (Method m : AssistantMessageMapper.class.getDeclaredMethods()) {
            if (!m.getName().equals(methodName)) {
                continue;
            }
            List<String> names = new ArrayList<>();
            for (var p : m.getParameters()) {
                org.apache.ibatis.annotations.Param ann =
                    p.getAnnotation(org.apache.ibatis.annotations.Param.class);
                names.add(ann != null ? ann.value() : p.getName());
            }
            return names;
        }
        throw new AssertionError("缺方法 " + methodName);
    }

    @Test
    void 历史与最新消息读取和partial写路径全部过滤superseded() throws Exception {
        List<String> filtered = List.of(
            "selectPageOwned", "selectPageOwnedDesc", "selectBeforeOwned", "selectTailBefore",
            "selectLatestAssistant", "selectLatestContextTokens", "selectLatestUserTimeBefore",
            "selectFirstAssistantTimeAfter", "selectLatestUserContent", "selectLatestUserMessageId",
            "updatePartial", "deletePartial");
        for (String name : filtered) {
            String sql = sql(name).replaceAll("\\s+", " ");
            assertThat(sql).as(name + " 必须过滤已退出消息").containsPattern("superseded_at\\s+IS\\s+NULL");
        }
    }

    @Test
    void markSuperseded只做UPDATE标记_范围是该条及之后所有消息_带归属谓词与未退出条件() throws Exception {
        String sql = sql("markSuperseded").replaceAll("\\s+", " ");
        String lower = sql.toLowerCase();

        assertThat(sql).containsIgnoringCase("UPDATE assistant_message");
        assertThat(lower).doesNotContain("delete");
        assertThat(sql).containsPattern("superseded_at\\s*=\\s*CURRENT_TIMESTAMP");
        assertThat(sql).containsPattern("tenant_id\\s*=\\s*#\\{tenantId\\}");
        assertThat(sql).containsPattern("conversation_id\\s*=\\s*#\\{conversationId\\}");
        assertThat(sql).containsPattern("user_id\\s*=\\s*#\\{userId\\}");
        assertThat(sql).containsPattern("id\\s*>=\\s*#\\{messageId\\}");
        assertThat(sql).containsPattern("superseded_at\\s+IS\\s+NULL");
        assertThat(sql).as("退出范围含该用户消息之后的所有 assistant 消息，不得按 role 过滤")
            .doesNotContainIgnoringCase("role");
        assertThat(sql).doesNotContain("${");

        List<String> params = paramNames("markSuperseded");
        assertThat(params).containsExactlyInAnyOrder("tenantId", "conversationId", "userId", "messageId");
        for (String p : params) {
            assertThat(sql).as("参数 " + p + " 必须绑定").containsPattern(
                "#\\{\\s*" + java.util.regex.Pattern.quote(p) + "\\s*}");
        }
    }

    @Test
    void selectActiveByConversation按id升序且只取未退出消息并带归属谓词() throws Exception {
        String sql = sql("selectActiveByConversation").replaceAll("\\s+", " ");
        assertThat(sql).containsPattern("tenant_id\\s*=\\s*#\\{tenantId\\}");
        assertThat(sql).containsPattern("conversation_id\\s*=\\s*#\\{conversationId\\}");
        assertThat(sql).containsPattern("user_id\\s*=\\s*#\\{userId\\}");
        assertThat(sql).containsPattern("superseded_at\\s+IS\\s+NULL");
        assertThat(sql).contains("ORDER BY id ASC");
        assertThat(sql).as("D-05：公开分享读取只取所需列，不拉大字段").doesNotContain("SELECT *")
            .doesNotContain("tool_steps").doesNotContain("followup_suggestions");
        assertThat(sql).contains("id, role, content, end_reason, create_time, superseded_at");
        assertThat(paramNames("selectActiveByConversation"))
            .containsExactlyInAnyOrder("tenantId", "conversationId", "userId");
    }

    @Test
    void 本人数据导出selectAllOwned保留全量_不因退出消息丢审计() throws Exception {
        String sql = sql("selectAllOwned");
        assertThat(sql).doesNotContain("superseded_at");
    }
}
