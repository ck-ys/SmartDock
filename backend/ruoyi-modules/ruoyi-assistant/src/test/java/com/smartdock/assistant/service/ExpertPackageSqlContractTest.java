package com.smartdock.assistant.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家包导入（二期之三 WP1，2026-12-23）SQL / DDL 契约守卫。
 *
 * <p>纯静态读文件，不连库：钉住三张新表字段/唯一键/租户列、两张既有表的可空增列、
 * 迁移脚本可重复执行且不改存量数据、不触碰 mcp_server / 菜单权限，以及基线、部署包与
 * verify-schema 三处同步。检测逻辑带变异探针（改坏任一关键约束必须报出来）。</p>
 */
@Tag("local")
class ExpertPackageSqlContractTest {

    private static final String MIGRATION = "backend/script/sql/migration/20261223_expert_package.sql";
    private static final String BASELINE = "backend/script/sql/baseline/01_schema.sql";
    private static final String DEPLOY_01 = "deploy/sql/initdb/01_schema.sql";
    private static final String DEPLOY_08 = "deploy/sql/initdb/08_migrations.sql";
    private static final String VERIFY_SCHEMA = "deploy/sql/verify-schema.sql";

    private static final List<String> NEW_TABLES = List.of(
        "assistant_expert_package",
        "assistant_expert_package_version",
        "assistant_expert_package_import");

    private static final String[][] NEW_COLUMNS = {
        {"assistant_subagent_def", "package_id", "character varying(64)"},
        {"assistant_subagent_def", "package_version", "character varying(32)"},
        {"assistant_skill", "package_id", "character varying(64)"},
        {"assistant_skill", "package_version", "character varying(32)"},
        {"assistant_skill", "origin_sha256", "character varying(64)"}
    };

    private static final Pattern LINE_COMMENT = Pattern.compile("(?m)^\\s*--.*$");
    private static final Pattern BLOCK_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 backend/script/sql/baseline 和 deploy/sql/initdb）");
    }

    private static String read(String relative) throws IOException {
        return norm(Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8));
    }

    private static String norm(String sql) {
        return sql.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String flat(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static String stripDdlComments(String sql) {
        String noBlock = BLOCK_COMMENT.matcher(sql).replaceAll(" ");
        return LINE_COMMENT.matcher(noBlock).replaceAll(" ");
    }

    private static String tableBlock(String ddl, String table) {
        Matcher m = Pattern.compile(
            "(?is)CREATE TABLE (?:IF NOT EXISTS )?public\\." + Pattern.quote(table) + "\\s*\\((.*?)\\);")
            .matcher(ddl);
        assertThat(m.find()).as("DDL 中缺少表 " + table).isTrue();
        return m.group(1);
    }

    /**
     * 迁移脚本检测逻辑：返回问题清单（空 = 通过）。探针测试会逐条改坏后调用本方法，
     * 确保这里的断言不是空转。
     */
    private static List<String> migrationProblems(String rawSql) {
        String sql = norm(rawSql);
        String code = stripDdlComments(sql);
        String flatCode = flat(code);
        List<String> problems = new ArrayList<>();

        for (String table : NEW_TABLES) {
            if (!flatCode.contains("CREATE TABLE IF NOT EXISTS public." + table + " (")) {
                problems.add("缺少 CREATE TABLE IF NOT EXISTS public." + table);
            }
        }
        if (Pattern.compile("(?is)CREATE\\s+TABLE\\s+(?!IF\\s+NOT\\s+EXISTS)").matcher(code).find()) {
            problems.add("存在没带 IF NOT EXISTS 的 CREATE TABLE（重复执行会报错）");
        }
        if (Pattern.compile("(?is)CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+(?!IF\\s+NOT\\s+EXISTS)")
            .matcher(code).find()) {
            problems.add("存在没带 IF NOT EXISTS 的 CREATE INDEX（重复执行会报错）");
        }
        if (Pattern.compile("(?is)ADD\\s+COLUMN\\s+(?!IF\\s+NOT\\s+EXISTS)").matcher(code).find()) {
            problems.add("存在没带 IF NOT EXISTS 的 ADD COLUMN（重复执行会报错）");
        }

        for (String[] col : NEW_COLUMNS) {
            String expected = "ALTER TABLE public." + col[0] + " ADD COLUMN IF NOT EXISTS "
                + col[1] + " " + col[2] + ";";
            if (!flatCode.contains(expected)) {
                problems.add("缺少可空增列：" + expected);
            }
            Matcher stmt = Pattern.compile("(?is)ALTER TABLE public\\." + Pattern.quote(col[0])
                    + "\\s+ADD COLUMN IF NOT EXISTS " + Pattern.quote(col[1]) + " [^;]*;")
                .matcher(code);
            if (stmt.find()) {
                String text = flat(stmt.group());
                if (text.contains("NOT NULL") || text.contains("DEFAULT")) {
                    problems.add("增列不得加 NOT NULL / DEFAULT（存量行必须保持 NULL）：" + col[0] + "." + col[1]);
                }
            }
        }

        if (!flatCode.contains("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_package_tenant"
            + " ON public.assistant_expert_package USING btree (tenant_id, package_id);")) {
            problems.add("缺少唯一索引 uk_asst_expert_package_tenant (tenant_id, package_id)");
        }
        if (!flatCode.contains("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_package_version_hash"
            + " ON public.assistant_expert_package_version USING btree (tenant_id, package_id, content_hash);")) {
            problems.add("缺少唯一索引 uk_asst_expert_package_version_hash (tenant_id, package_id, content_hash)");
        }
        if (!flatCode.contains("CREATE INDEX IF NOT EXISTS idx_asst_expert_package_import_tenant_time"
            + " ON public.assistant_expert_package_import USING btree (tenant_id, created_at);")) {
            problems.add("缺少流水索引 idx_asst_expert_package_import_tenant_time (tenant_id, created_at)");
        }

        String importBlock = tableBlock(code, "assistant_expert_package_import");
        if (Pattern.compile("(?i)package_id\\s+character\\s+varying\\(64\\)\\s+NOT\\s+NULL")
            .matcher(importBlock).find()) {
            problems.add("导流水的 package_id 必须可空（被拒收时没有包 id）");
        }

        if (!flatCode.contains("BEGIN;") || !flatCode.contains("COMMIT;")
            || !flatCode.contains("SET LOCAL lock_timeout = '3s';")) {
            problems.add("迁移需 BEGIN; / COMMIT; 与 SET LOCAL lock_timeout = '3s'; 包裹");
        }

        List<String> banned = List.of(
            "\\bDROP\\b", "\\bTRUNCATE\\b", "\\bDELETE\\b", "\\bUPDATE\\b", "\\bINSERT\\b",
            "\\bREFERENCES\\s+[a-z_][\\w.]*\\s*\\(", "\\bFOREIGN\\s+KEY\\b", "\\bSERIAL\\b", "\\bGENERATED\\b",
            "\\bIDENTITY\\b", "\\bNEXTVAL\\b", "\\bMCP_SERVER\\b", "\\bSYS_MENU\\b",
            "\\bSYS_ROLE_MENU\\b", "\\bSYS_TENANT_PACKAGE\\b");
        for (String regex : banned) {
            if (Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(code).find()) {
                problems.add("迁移中不得出现破坏性/越界语句或对象：" + regex);
            }
        }
        return problems;
    }

    @Test
    void 迁移脚本可重复执行且不改存量数据不越界() throws IOException {
        String sql = read(MIGRATION);
        List<String> problems = migrationProblems(sql);
        assertThat(problems).as("20261223_expert_package.sql 检查未通过").isEmpty();

        String code = stripDdlComments(sql);
        assertThat(Pattern.compile("(?is)CREATE TABLE IF NOT EXISTS public\\.").matcher(code)
            .results().count()).as("阳性计数：三张新表").isEqualTo(3);
        assertThat(Pattern.compile("(?is)ADD COLUMN IF NOT EXISTS ").matcher(code)
            .results().count()).as("阳性计数：五处可空增列").isEqualTo(5);
        assertThat(Pattern.compile("(?is)COMMENT ON TABLE public\\.assistant_expert_package")
            .matcher(code).results().count()).as("阳性计数：三张表注释").isEqualTo(3);
    }

    @Test
    void 迁移守卫探针_放宽任一关键约束都能报出来() throws IOException {
        String sql = read(MIGRATION);
        List<String> mutations = List.of(
            sql.replaceFirst("CREATE TABLE IF NOT EXISTS public\\.assistant_expert_package",
                "CREATE TABLE public.assistant_expert_package"),
            sql.replaceFirst("CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_package_tenant",
                "CREATE UNIQUE INDEX uk_asst_expert_package_tenant"),
            sql.replaceFirst("CREATE INDEX IF NOT EXISTS idx_asst_expert_package_import_tenant_time",
                "CREATE INDEX idx_asst_expert_package_import_tenant_time"),
            sql.replaceFirst("ADD COLUMN IF NOT EXISTS package_version character varying\\(32\\);",
                "ADD COLUMN package_version character varying(32);"),
            sql.replace("ADD COLUMN IF NOT EXISTS origin_sha256 character varying(64);",
                "ADD COLUMN IF NOT EXISTS origin_sha256 character varying(64) NOT NULL;"),
            sql.replace("    package_id character varying(64),\n    original_filename",
                "    package_id character varying(64) NOT NULL,\n    original_filename"),
            sql.replace("USING btree (tenant_id, package_id, content_hash)",
                "USING btree (tenant_id, content_hash)"),
            sql.replace("USING btree (tenant_id, created_at)",
                "USING btree (created_at, tenant_id)"),
            sql.replace("SET LOCAL lock_timeout = '3s';", "-- 没有锁超时"),
            sql.replace("COMMIT;", "COMMIT;\nUPDATE public.assistant_subagent_def SET package_id = 'x';"),
            sql.replace("COMMIT;", "COMMIT;\nDROP TABLE public.assistant_skill;"),
            sql + "\nCOMMENT ON TABLE public.mcp_server IS 'x';\n");
        for (int i = 0; i < mutations.size(); i++) {
            assertThat(mutations.get(i)).as("探针第 " + i + " 条变异没改到原文（守卫探针失效）")
                .isNotEqualTo(sql);
            assertThat(migrationProblems(mutations.get(i)))
                .as("迁移守卫漏掉了第 " + i + " 条变异（检测逻辑是空的）").isNotEmpty();
        }
    }

    @Test
    void 三张新表字段约束索引与注释符合计划() throws IOException {
        String baseline = read(BASELINE);
        String migration = read(MIGRATION);

        String pkg = tableBlock(baseline, "assistant_expert_package");
        assertThat(pkg).contains(
            "id bigint NOT NULL",
            "tenant_id character varying(20) NOT NULL",
            "package_id character varying(64) NOT NULL",
            "display_name character varying(128)",
            "description character varying(1024)",
            "source_kind character varying(16) NOT NULL",
            "source_url character varying(500)",
            "source_ref character varying(500)",
            "current_version character varying(32) NOT NULL",
            "content_hash character varying(64) NOT NULL",
            "manifest_json jsonb DEFAULT '{}'::jsonb NOT NULL",
            "installed_by bigint",
            "installed_at timestamp without time zone",
            "update_by bigint",
            "update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP",
            "CONSTRAINT assistant_expert_package_pk PRIMARY KEY (id)",
            "CHECK (source_kind IN ('builtin', 'zip'))")
            .doesNotContain("enabled")
            .doesNotContain("ck_asst_expert_package_enabled");
        // 包级启停列必须已从 SQL 撤除（迁移 / 基线 / 部署块同一口径）
        assertThat(stripDdlComments(migration)).doesNotContain("ck_asst_expert_package_enabled")
            .doesNotContain("assistant_expert_package.enabled");

        String ver = tableBlock(baseline, "assistant_expert_package_version");
        assertThat(ver).contains(
            "id bigint NOT NULL",
            "tenant_id character varying(20) NOT NULL",
            "package_id character varying(64) NOT NULL",
            "version character varying(32) NOT NULL",
            "content_hash character varying(64) NOT NULL",
            "manifest_json jsonb",
            "files_json jsonb",
            "scan_json jsonb",
            "created_by bigint",
            "created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP",
            "CONSTRAINT assistant_expert_package_version_pk PRIMARY KEY (id)");

        String imp = tableBlock(baseline, "assistant_expert_package_import");
        assertThat(imp).contains(
            "id bigint NOT NULL",
            "tenant_id character varying(20) NOT NULL",
            "package_id character varying(64),",
            "original_filename character varying(255)",
            "zip_sha256 character varying(64)",
            "status character varying(16) NOT NULL",
            "findings_json jsonb",
            "license character varying(128)",
            "created_by bigint",
            "created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP",
            "CONSTRAINT assistant_expert_package_import_pk PRIMARY KEY (id)",
            "CHECK (status IN ('SCANNED', 'REJECTED', 'IMPORTED'))")
            .doesNotContain("package_id character varying(64) NOT NULL");

        // 唯一键 / 查询索引（baseline 无 IF NOT EXISTS；migration 由 migrationProblems 校验 IF NOT EXISTS）
        assertThat(baseline).contains(
            "CREATE UNIQUE INDEX uk_asst_expert_package_tenant\n"
                + "    ON public.assistant_expert_package USING btree (tenant_id, package_id);",
            "CREATE UNIQUE INDEX uk_asst_expert_package_version_hash\n"
                + "    ON public.assistant_expert_package_version USING btree (tenant_id, package_id, content_hash);",
            "CREATE INDEX idx_asst_expert_package_import_tenant_time\n"
                + "    ON public.assistant_expert_package_import USING btree (tenant_id, created_at);");

        // 表与列注释
        for (String ddl : List.of(baseline, migration)) {
            assertThat(ddl).contains(
                "COMMENT ON TABLE public.assistant_expert_package IS '",
                "COMMENT ON TABLE public.assistant_expert_package_version IS '",
                "COMMENT ON TABLE public.assistant_expert_package_import IS '",
                "COMMENT ON COLUMN public.assistant_subagent_def.package_id IS '",
                "COMMENT ON COLUMN public.assistant_subagent_def.package_version IS '",
                "COMMENT ON COLUMN public.assistant_skill.package_id IS '",
                "COMMENT ON COLUMN public.assistant_skill.package_version IS '",
                "COMMENT ON COLUMN public.assistant_skill.origin_sha256 IS '");
        }

        // 新表都带 tenant_id 且无外键
        for (String table : NEW_TABLES) {
            assertThat(tableBlock(baseline, table)).as(table + " 缺少 tenant_id")
                .contains("tenant_id character varying(20) NOT NULL");
        }
        String newSection = baseline.substring(baseline.indexOf("-- 专家包导入（2026-12-23"));
        assertThat(newSection).doesNotContain("REFERENCES", "FOREIGN KEY", "mcp_server", "sys_menu");
    }

    @Test
    void 既有两表新增可空列且基线迁移一致() throws IOException {
        String baseline = read(BASELINE);
        String migration = read(MIGRATION);

        String def = tableBlock(baseline, "assistant_subagent_def");
        assertThat(def).contains(
            "package_id character varying(64),",
            "package_version character varying(32)")
            .doesNotContain("package_id character varying(64) NOT NULL")
            .doesNotContain("package_version character varying(32) NOT NULL");

        String skill = tableBlock(baseline, "assistant_skill");
        assertThat(skill).contains(
            "package_id character varying(64),",
            "package_version character varying(32),",
            "origin_sha256 character varying(64)")
            .doesNotContain("package_id character varying(64) NOT NULL")
            .doesNotContain("package_version character varying(32) NOT NULL")
            .doesNotContain("origin_sha256 character varying(64) NOT NULL");

        // 迁移只增列、不加默认值/非空、不回填旧行
        String code = stripDdlComments(migration);
        assertThat(code).doesNotContain("UPDATE public.assistant_subagent_def")
            .doesNotContain("UPDATE public.assistant_skill");
        for (String[] col : NEW_COLUMNS) {
            Matcher m = Pattern.compile("(?is)ALTER TABLE public\\." + Pattern.quote(col[0])
                + " ADD COLUMN IF NOT EXISTS " + Pattern.quote(col[1]) + " "
                + Pattern.quote(col[2]) + "([^;]*);").matcher(code);
            int count = 0;
            while (m.find()) {
                count++;
                assertThat(m.group(1).toUpperCase()).as(col[0] + "." + col[1] + " 不得带 NOT NULL/DEFAULT")
                    .doesNotContain("NOT NULL").doesNotContain("DEFAULT");
            }
            assertThat(count).as("阳性计数：" + col[0] + "." + col[1] + " 的 ADD COLUMN 出现次数").isEqualTo(1);
        }
    }

    @Test
    void 基线部署包与校验清单三处同步() throws IOException {
        String baseline = read(BASELINE);
        String deploy01 = read(DEPLOY_01);
        String deploy08 = read(DEPLOY_08);
        String migration = read(MIGRATION);
        String verify = read(VERIFY_SCHEMA);

        assertThat(deploy01).as("deploy 01_schema.sql 必须与权威基线内容一致（行尾差异已归一）")
            .isEqualTo(baseline);
        for (String table : NEW_TABLES) {
            assertThat(baseline).contains("CREATE TABLE public." + table + " (");
            assertThat(deploy01).contains("CREATE TABLE public." + table + " (");
        }
        assertThat(baseline).contains("package_id character varying(64)", "origin_sha256 character varying(64)");
        assertThat(deploy01).contains("package_id character varying(64)", "origin_sha256 character varying(64)");

        String marker = "-- ===================== 20261223_expert_package.sql =====================\n";
        int at = deploy08.indexOf(marker);
        assertThat(at).as("08_migrations.sql 缺 20261223_expert_package.sql 分隔线").isGreaterThanOrEqualTo(0);
        assertThat(deploy08.substring(at + marker.length())).as("08 中该段必须与迁移文件原文一致")
            .startsWith(migration);

        for (String table : NEW_TABLES) {
            assertThat(verify).as("verify-schema 期望表清单缺 " + table)
                .contains("('public." + table + "')");
        }
        for (String col : new String[] {
            "public.assistant_expert_package.package_id",
            "public.assistant_expert_package.content_hash",
            "public.assistant_expert_package.manifest_json",
            "public.assistant_expert_package_version.content_hash",
            "public.assistant_expert_package_version.files_json",
            "public.assistant_expert_package_version.scan_json",
            "public.assistant_expert_package_import.status",
            "public.assistant_expert_package_import.findings_json",
            "public.assistant_subagent_def.package_id",
            "public.assistant_subagent_def.package_version",
            "public.assistant_skill.package_id",
            "public.assistant_skill.package_version",
            "public.assistant_skill.origin_sha256"}) {
            assertThat(verify).as("verify-schema 关键列自检缺 " + col).contains("'" + col + "'");
        }
        assertThat(verify).as("verify-schema 不应再校验已撤除的包级 enabled 列")
            .doesNotContain("'public.assistant_expert_package.enabled'");
    }

    @Test
    void 基线三张新表建表语句与迁移块一致() throws IOException {
        String baseline = read(BASELINE);
        String migration = read(MIGRATION);
        for (String table : NEW_TABLES) {
            String baselineBlock = flat(tableBlock(baseline, table));
            if ("assistant_expert_package".equals(table)) {
                // 20261228_expert_kb_formal.sql 给该表增列与 CHECK；基线含新列，旧迁移块保持历史原样
                String certColumn = "certification character varying(16) DEFAULT 'self'::character varying NOT NULL";
                String certCheck = "CONSTRAINT ck_asst_expert_package_certification CHECK (certification IN ('official', 'verified', 'self'))";
                assertThat(baselineBlock).as("基线缺 20261228 增列 certification").contains(certColumn);
                assertThat(baselineBlock).as("基线缺 20261228 约束 ck_asst_expert_package_certification").contains(certCheck);
                baselineBlock = baselineBlock.replace(", " + certColumn, "").replace(", " + certCheck, "");
            }
            assertThat(flat(tableBlock(migration, table)))
                .as(table + " 的迁移建表块与基线不一致")
                .isEqualTo(baselineBlock);
        }
        try (Stream<Path> stream = Files.list(repoRoot().resolve("backend/script/sql/migration"))) {
            long migrations = stream.filter(p -> p.getFileName().toString().endsWith(".sql")).count();
            assertThat(migrations).as("迁移目录必须有多份文件（防路径定位错）").isGreaterThanOrEqualTo(60);
        }
    }
}
