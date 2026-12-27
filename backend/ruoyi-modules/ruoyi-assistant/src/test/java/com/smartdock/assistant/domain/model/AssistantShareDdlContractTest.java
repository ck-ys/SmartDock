package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q6 / Q8-E / Q8-S / Q10 DDL 契约钉：baseline/01_schema.sql 与三份 20261227 增量迁移同步包含新增列/表/索引/注释/回填；
 * 实体字段经 MyBatis-Plus 推导出的列名与建表语句逐项对得上（防 camelCase 推导错列）。
 */
@Tag("local")
class AssistantShareDdlContractTest {

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && p != null; i++) {
            if (Files.isDirectory(p.resolve("ruoyi-modules/ruoyi-assistant/src/main"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 ruoyi-assistant/src/main）");
    }

    private static String read(String relative) throws Exception {
        return Files.readString(backendRoot().resolve(relative), StandardCharsets.UTF_8);
    }

    private static String tableDdl(String schema, String table) {
        Matcher m = Pattern.compile(
            "CREATE TABLE (?:IF NOT EXISTS )?(?:public\\.)?" + Pattern.quote(table) + "\\s*\\(([\\s\\S]*?)\\n\\);",
            Pattern.CASE_INSENSITIVE).matcher(schema);
        assertThat(m.find()).as("baseline 里要能找到 " + table + " 建表语句").isTrue();
        return m.group(1);
    }

    private static List<String> entityColumns(Class<?> entity) {
        TableInfo info = TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        List<String> columns = new ArrayList<>();
        columns.add(info.getKeyColumn());
        for (TableFieldInfo f : info.getFieldList()) {
            columns.add(f.getColumn());
        }
        return columns;
    }

    @Test
    void baseline新增三列与分享表及唯一索引全部存在() throws Exception {
        String baseline = read("script/sql/baseline/01_schema.sql");
        String convDdl = tableDdl(baseline, "assistant_conversation");
        assertThat(convDdl).containsPattern("(?m)^\\s*archived_at\\s+timestamp");
        assertThat(convDdl).containsPattern("(?m)^\\s*last_read_at\\s+timestamp");
        String msgDdl = tableDdl(baseline, "assistant_message");
        assertThat(msgDdl).containsPattern("(?m)^\\s*superseded_at\\s+timestamp");

        String shareDdl = tableDdl(baseline, "assistant_conversation_share");
        for (String col : new String[]{"id", "tenant_id", "owner_user_id", "conversation_id", "title", "token",
            "permission", "turn_indexes", "expires_at", "revoked_at", "last_access_time", "access_count",
            "create_time"}) {
            assertThat(shareDdl).as("分享表缺列 " + col).containsPattern("(?m)^\\s*" + col + "\\s+");
        }
        assertThat(shareDdl).containsIgnoringCase("PRIMARY KEY (id)");
        assertThat(shareDdl).containsIgnoringCase("CHECK (permission IN ('view', 'import'))");
        assertThat(baseline).containsPattern("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_share_token\\s+ON public\\.assistant_conversation_share");
        assertThat(baseline).containsPattern("CREATE INDEX IF NOT EXISTS idx_asst_conv_share_owner\\s+ON public\\.assistant_conversation_share");
        assertThat(baseline).contains("COMMENT ON TABLE public.assistant_conversation_share");
        assertThat(baseline).contains("COMMENT ON COLUMN public.assistant_conversation.archived_at");
        assertThat(baseline).contains("COMMENT ON COLUMN public.assistant_conversation.last_read_at");
        assertThat(baseline).contains("COMMENT ON COLUMN public.assistant_message.superseded_at");
    }

    @Test
    void 三份增量迁移存在且可重复执行并带回填与注释() throws Exception {
        String superseded = read("script/sql/migration/20261227_assistant_message_superseded.sql");
        assertThat(superseded).containsIgnoringCase("BEGIN;");
        assertThat(superseded).containsPattern("ALTER TABLE public\\.assistant_message\\s+ADD COLUMN IF NOT EXISTS superseded_at timestamp");
        assertThat(superseded).contains("COMMENT ON COLUMN public.assistant_message.superseded_at");
        assertThat(superseded).containsIgnoringCase("COMMIT;");
        assertThat(superseded).contains("SET LOCAL lock_timeout");

        String share = read("script/sql/migration/20261227_assistant_conversation_share.sql");
        assertThat(share).containsIgnoringCase("BEGIN;");
        assertThat(share).contains("CREATE TABLE IF NOT EXISTS public.assistant_conversation_share");
        assertThat(share).contains("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_share_token");
        assertThat(share).contains("CREATE INDEX IF NOT EXISTS idx_asst_conv_share_owner");
        assertThat(share).contains("COMMENT ON TABLE public.assistant_conversation_share");
        assertThat(share).containsIgnoringCase("COMMIT;");
        for (String col : new String[]{"tenant_id", "owner_user_id", "conversation_id", "title", "token",
            "permission", "turn_indexes", "expires_at", "revoked_at", "last_access_time", "access_count",
            "create_time"}) {
            assertThat(share).as("迁移分享表缺列 " + col).contains(col);
        }

        String readMig = read("script/sql/migration/20261227_assistant_conversation_read.sql");
        assertThat(readMig).containsIgnoringCase("BEGIN;");
        assertThat(readMig).containsPattern("ALTER TABLE public\\.assistant_conversation\\s+ADD COLUMN IF NOT EXISTS archived_at timestamp");
        assertThat(readMig).containsPattern("ALTER TABLE public\\.assistant_conversation\\s+ADD COLUMN IF NOT EXISTS last_read_at timestamp");
        assertThat(readMig).contains("UPDATE public.assistant_conversation")
            .contains("SET archived_at = COALESCE(update_time, create_time)")
            .contains("WHERE status = 'ARCHIVED' AND archived_at IS NULL");
        assertThat(readMig).contains("COMMENT ON COLUMN public.assistant_conversation.archived_at");
        assertThat(readMig).contains("COMMENT ON COLUMN public.assistant_conversation.last_read_at");
        assertThat(readMig).containsIgnoringCase("COMMIT;");
    }

    @Test
    void 实体推导列名与DDL逐项对账() throws Exception {
        String baseline = read("script/sql/baseline/01_schema.sql");
        String conv = tableDdl(baseline, "assistant_conversation");
        String msg = tableDdl(baseline, "assistant_message");
        String share = tableDdl(baseline, "assistant_conversation_share");

        List<String> convCols = entityColumns(AssistantConversation.class);
        assertThat(convCols).contains("archived_at", "last_read_at");
        for (String c : convCols) {
            if ("archived_at".equals(c) || "last_read_at".equals(c)) {
                assertThat(conv).as("会话实体列 " + c).containsPattern("(?m)^\\s*" + c + "\\s+");
            }
        }

        List<String> msgCols = entityColumns(AssistantMessage.class);
        assertThat(msgCols).contains("superseded_at");
        assertThat(msg).containsPattern("(?m)^\\s*superseded_at\\s+");

        List<String> shareCols = entityColumns(AssistantConversationShare.class);
        assertThat(shareCols).contains("id", "tenant_id", "owner_user_id", "conversation_id", "title", "token",
            "permission", "turn_indexes", "expires_at", "revoked_at", "last_access_time", "access_count",
            "create_time");
        for (String c : shareCols) {
            assertThat(share).as("分享实体列 " + c + " 必须在建表语句中").containsPattern("(?m)^\\s*" + c + "\\s+");
        }
    }
}
