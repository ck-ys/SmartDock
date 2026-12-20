package org.dromara.test.deploy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目工作区（assistant_folder + assistant_conversation.folder_id）SQL 守卫：
 * 迁移 {@code 20261220_folder_workspace.sql} 的表/列/主键/索引/回填/回滚段齐全且关键语义
 * （只回填 folder_task='1' 且 del_flag='0' 且 folder_id IS NULL、ON CONFLICT DO NOTHING、
 * 软删旧会话不参与）不被放宽；基线 01_schema 与部署 initdb 01/08 同步；verify-schema 期望清单
 * 含新表、新列与 icon 列。检测函数带反向探针，防止断言自己静默失效。
 */
@Tag("local")
class FolderWorkspaceSqlGuardTest {

    private static final String MIGRATION = "backend/script/sql/migration/20261220_folder_workspace.sql";
    private static final String BASELINE = "backend/script/sql/baseline/01_schema.sql";
    private static final String INITDB_01 = "deploy/sql/initdb/01_schema.sql";
    private static final String INITDB_08 = "deploy/sql/initdb/08_migrations.sql";
    private static final String VERIFY_SCHEMA = "deploy/sql/verify-schema.sql";

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))
                && Files.isRegularFile(p.resolve(MIGRATION))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根或缺少迁移 " + MIGRATION + "（从 "
            + Paths.get("").toAbsolutePath() + " 向上没看到）");
    }

    private static String norm(String path) throws IOException {
        return Files.readString(repoRoot().resolve(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    void 迁移文件表列主键索引与回填回滚段齐全() throws IOException {
        List<String> problems = migrationProblems(norm(MIGRATION));
        assertTrue(problems.isEmpty(), "20261220_folder_workspace.sql 缺关键内容：\n  "
            + String.join("\n  ", problems));
    }

    @Test
    void 迁移守卫探针_放宽任一关键语义都会报错() throws IOException {
        String sql = norm(MIGRATION);
        List<String> mutations = List.of(
            // 用 replaceAll：校验注释里的查询也带「AND c.del_flag = '0'」（2026-12-20 字面一致性回修），只换第一处会换到注释上、探针假过
            sql.replaceAll("AND c.del_flag = '0'", ""),
            sql.replace("UPDATE public.assistant_conversation c\n   SET folder_id = f.id\n"
                    + "  FROM public.assistant_folder f\n WHERE c.folder_task = '1'\n   AND c.del_flag = '0'",
                "UPDATE public.assistant_conversation c\n   SET folder_id = f.id\n"
                    + "  FROM public.assistant_folder f\n WHERE c.folder_task = '1'"),
            sql.replace("AND c.folder_id IS NULL\nON CONFLICT", "ON CONFLICT"),
            sql.replace("ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING",
                "ON CONFLICT (tenant_id, user_id, workspace_key) DO UPDATE SET name = EXCLUDED.name"),
            sql.replace("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_folder_workspace",
                "CREATE INDEX IF NOT EXISTS uk_asst_folder_workspace"),
            sql.replace("ADD COLUMN IF NOT EXISTS folder_id bigint", "ADD COLUMN folder_id bigint"),
            sql.replace("-- 回滚（D4：零搬迁，不搬文件、不删文件；本迁移默认不执行，新表/新列可保留，旧代码只看 folder_task）：",
                "-- 没有回滚说明"));
        for (int i = 0; i < mutations.size(); i++) {
            assertFalse(mutations.get(i).equals(sql), "探针第 " + i + " 条变异没改到原文（守卫探针失效）");
            assertFalse(migrationProblems(mutations.get(i)).isEmpty(),
                "迁移守卫漏掉了第 " + i + " 条变异（检测逻辑是空的）");
        }
    }

    @Test
    void 基线含项目表与folder_id列及注释_与部署包01一致() throws IOException {
        String baseline = norm(BASELINE);
        assertTrue(baseline.contains("CREATE TABLE public.assistant_folder ("),
            "基线 01_schema 缺 assistant_folder 建表");
        for (String col : new String[]{
            "id bigint NOT NULL", "tenant_id character varying(20) NOT NULL",
            "user_id bigint NOT NULL", "name character varying(60) NOT NULL",
            "workspace_key character varying(128) NOT NULL", "is_pinned character(1) DEFAULT '0'::bpchar NOT NULL",
            "is_archived character(1) DEFAULT '0'::bpchar NOT NULL", "icon character varying(64)",
            "del_flag character(1) DEFAULT '0'::bpchar NOT NULL"}) {
            assertTrue(baseline.contains(col), "基线 01_schema assistant_folder 缺列定义：" + col);
        }
        assertTrue(baseline.contains("ALTER TABLE ONLY public.assistant_folder"), "基线缺 assistant_folder 主键定义");
        assertTrue(baseline.contains("assistant_folder_pk"), "基线缺 assistant_folder_pk 名字");
        assertTrue(baseline.contains("uk_asst_folder_workspace"), "基线缺唯一索引 uk_asst_folder_workspace");
        assertTrue(baseline.contains("idx_asst_folder_list"), "基线缺列表索引 idx_asst_folder_list");
        assertTrue(baseline.contains("idx_asst_conv_folder"), "基线缺会话挂接索引 idx_asst_conv_folder");
        assertTrue(baseline.contains("COMMENT ON TABLE public.assistant_folder"), "基线缺项目表注释");
        assertTrue(baseline.contains("COMMENT ON COLUMN public.assistant_conversation.folder_id"),
            "基线缺 folder_id 列注释");
        String conversation = baseline.substring(baseline.indexOf("CREATE TABLE public.assistant_conversation ("),
            baseline.indexOf("CREATE TABLE public.assistant_conversation (") + 4000);
        assertTrue(conversation.contains("folder_id bigint"), "基线 assistant_conversation 缺 folder_id bigint 列");

        assertEquals(norm(INITDB_01), baseline, "部署包 01_schema.sql 与权威基线不一致（新环境会缺项目表/列）");
    }

    @Test
    void 部署包08迁移含本迁移原文且verify_schema期望清单含新表新列() throws IOException {
        String migration = norm(MIGRATION);
        String merged = norm(INITDB_08);
        String marker = "-- ===================== 20261220_folder_workspace.sql =====================\n";
        int at = merged.indexOf(marker);
        assertTrue(at >= 0, "08_migrations.sql 缺 20261220_folder_workspace.sql 分隔线");
        assertTrue(merged.substring(at + marker.length()).startsWith(migration),
            "08_migrations.sql 里 20261220_folder_workspace.sql 与迁移原文不一致");

        String verify = norm(VERIFY_SCHEMA);
        assertTrue(verify.contains("('public.assistant_folder')"), "verify-schema 期望表清单缺 assistant_folder");
        assertTrue(verify.contains("public.assistant_conversation.folder_id"),
            "verify-schema 期望列清单缺 assistant_conversation.folder_id");
        assertTrue(verify.contains("public.assistant_folder.icon"),
            "verify-schema 期望列清单缺 assistant_folder.icon");
    }

    /** 返回迁移缺项清单；为空表示关键内容齐全 */
    static List<String> migrationProblems(String sql) {
        List<String> problems = new ArrayList<>();
        require(sql, problems, "CREATE TABLE IF NOT EXISTS public.assistant_folder");
        for (String col : new String[]{
            "id bigint NOT NULL", "tenant_id character varying(20) NOT NULL",
            "user_id bigint NOT NULL", "name character varying(60) NOT NULL",
            "workspace_key character varying(128) NOT NULL", "is_pinned character(1) DEFAULT '0'::bpchar NOT NULL",
            "is_archived character(1) DEFAULT '0'::bpchar NOT NULL", "icon character varying(64)",
            "del_flag character(1) DEFAULT '0'::bpchar NOT NULL"}) {
            require(sql, problems, col);
        }
        require(sql, problems, "assistant_folder_pk");
        require(sql, problems, "PRIMARY KEY (id)");
        require(sql, problems, "ADD COLUMN IF NOT EXISTS icon character varying(64)");
        require(sql, problems, "ALTER TABLE public.assistant_conversation");
        require(sql, problems, "ADD COLUMN IF NOT EXISTS folder_id bigint");
        require(sql, problems, "CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_folder_workspace");
        require(sql, problems, "ON public.assistant_folder USING btree (tenant_id, user_id, workspace_key)");
        require(sql, problems, "CREATE INDEX IF NOT EXISTS idx_asst_folder_list");
        require(sql, problems, "(tenant_id, user_id, is_archived, is_pinned DESC, update_time DESC)");
        require(sql, problems, "CREATE INDEX IF NOT EXISTS idx_asst_conv_folder");
        require(sql, problems, "(tenant_id, user_id, folder_id, last_message_time DESC, id DESC)");

        int insertAt = sql.indexOf("INSERT INTO public.assistant_folder");
        int conflictAt = sql.indexOf("ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING", insertAt);
        if (insertAt < 0 || conflictAt < 0) {
            problems.add("缺旧文件夹任务回填 INSERT ... ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING");
        } else {
            String insert = sql.substring(insertAt, conflictAt);
            require(insert, problems, "SELECT c.id");
            require(insert, problems, "left(coalesce(nullif(trim(c.title), ''), '未命名项目'), 60)");
            require(insert, problems, "c.thread_id");
            require(insert, problems, "CASE WHEN c.is_pinned = '1' THEN '1' ELSE '0' END");
            require(insert, problems, "CASE WHEN c.status = 'ARCHIVED' THEN '1' ELSE '0' END");
            require(insert, problems, "FROM public.assistant_conversation c");
            require(insert, problems, "WHERE c.folder_task = '1'");
            require(insert, problems, "AND c.del_flag = '0'");
            require(insert, problems, "AND c.folder_id IS NULL");
        }
        // 只认行首的 UPDATE 语句：回滚说明里也有「--   UPDATE public.assistant_conversation」，
        // 从那条注释开始截取会把 INSERT 段的 del_flag 条件也算进 UPDATE 段，导致 UPDATE 缺条件时假绿
        int updateAt = sql.indexOf("\nUPDATE public.assistant_conversation");
        int commentAt = sql.indexOf("COMMENT ON TABLE public.assistant_folder", Math.max(updateAt, 0));
        if (updateAt < 0 || commentAt < 0) {
            problems.add("缺回填后的会话挂接 UPDATE 段");
        } else {
            String update = sql.substring(updateAt, commentAt);
            require(update, problems, "SET folder_id = f.id");
            require(update, problems, "FROM public.assistant_folder f");
            require(update, problems, "WHERE c.folder_task = '1'");
            require(update, problems, "AND c.del_flag = '0'");
            require(update, problems, "AND c.folder_id IS NULL");
            require(update, problems, "AND f.tenant_id = c.tenant_id");
            require(update, problems, "AND f.user_id = c.user_id");
            require(update, problems, "AND f.workspace_key = c.thread_id");
            require(update, problems, "AND f.del_flag = '0'");
        }
        require(sql, problems, "COMMENT ON TABLE public.assistant_folder");
        require(sql, problems, "COMMENT ON COLUMN public.assistant_conversation.folder_id");

        int rollbackAt = sql.indexOf("-- 回滚（D4");
        int execAt = sql.indexOf("\nBEGIN;\n");
        if (rollbackAt < 0 || execAt < 0 || rollbackAt > execAt) {
            problems.add("缺回滚说明段（须位于执行 BEGIN 之前的注释里）");
        } else {
            String rollback = sql.substring(rollbackAt, execAt);
            require(rollback, problems, "UPDATE public.assistant_conversation");
            require(rollback, problems, "SET folder_id = NULL");
            require(rollback, problems, "DELETE FROM public.assistant_folder");
            require(rollback, problems, "COMMIT;");
        }
        return problems;
    }

    private static void require(String haystack, List<String> problems, String needle) {
        if (!haystack.contains(needle)) {
            problems.add("缺：" + needle);
        }
    }
}
