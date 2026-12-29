package com.smartdock.assistant.support;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 外接知识库（二期之二 WP5）SQL / DDL 契约守卫。
 *
 * <p>纯静态反射 + 读文件，不连库：钉住 3 个 kb mapper 的租户谓词、DDL 三处同步与可重复执行、
 * 外接知识库链路不写 mcp_server 表、DDL 不含外键与自增序列。</p>
 */
@Tag("local")
class KbSqlContractTest {

    private static final Pattern LINE_COMMENT = Pattern.compile("(?m)^\\s*--.*$");
    private static final Pattern BLOCK_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");

    private record SqlEntry(Class<?> mapper, String method, String kind, String sql) {
    }

    private static String norm(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static String lower(String sql) {
        return norm(sql).toLowerCase(Locale.ROOT);
    }

    private static String stripDdlComments(String sql) {
        String noBlock = BLOCK_COMMENT.matcher(sql).replaceAll(" ");
        return LINE_COMMENT.matcher(noBlock).replaceAll(" ");
    }

    private static List<SqlEntry> allSql() {
        List<SqlEntry> out = new ArrayList<>();
        for (Class<?> mapper : new Class<?>[] {KbConnectionMapper.class, KbDocumentMapper.class,
            KbCallLogMapper.class}) {
            for (Method m : mapper.getDeclaredMethods()) {
                for (Annotation a : m.getAnnotations()) {
                    String[] value = null;
                    String kind = null;
                    if (a instanceof Select s) {
                        value = s.value();
                        kind = "SELECT";
                    } else if (a instanceof Update u) {
                        value = u.value();
                        kind = "UPDATE";
                    } else if (a instanceof Delete d) {
                        value = d.value();
                        kind = "DELETE";
                    } else if (a instanceof Insert i) {
                        value = i.value();
                        kind = "INSERT";
                    }
                    if (value != null) {
                        out.add(new SqlEntry(mapper, m.getName(), kind, String.join(" ", value)));
                    }
                }
            }
        }
        return out;
    }

    private static String sqlOf(List<SqlEntry> entries, Class<?> mapper, String method) {
        return entries.stream()
            .filter(e -> e.mapper() == mapper && e.method().equals(method))
            .map(SqlEntry::sql)
            .findFirst()
            .orElseThrow(() -> new AssertionError("未找到 SQL: " + mapper.getSimpleName() + "#" + method));
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    private static Path repoRoot() {
        return backendRoot().getParent();
    }

    private static String read(Path path) throws Exception {
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String tableBlock(String ddl, String table) {
        java.util.regex.Matcher m = Pattern.compile(
            "(?is)CREATE TABLE (?:IF NOT EXISTS )?public\\." + table + "\\s*\\((.*?)\\);")
            .matcher(ddl);
        assertThat(m.find()).as("DDL 中缺少表 " + table).isTrue();
        return m.group(1);
    }

    @Test
    void kbMapperSQL全部关闭租户插件注入并自带显式租户谓词() {
        for (Class<?> mapper : new Class<?>[] {KbConnectionMapper.class, KbDocumentMapper.class,
            KbCallLogMapper.class}) {
            InterceptorIgnore ignore = mapper.getAnnotation(InterceptorIgnore.class);
            assertThat(ignore).as("%s 需类级 @InterceptorIgnore", mapper.getSimpleName()).isNotNull();
            assertThat(ignore.tenantLine()).as("%s 关闭 MyBatis-Plus 租户插件注入", mapper.getSimpleName())
                .isEqualTo("true");
        }

        List<SqlEntry> entries = allSql();
        assertThat(entries).as("阳性计数：3 个 kb mapper 的注解 SQL 必须全部被扫到（防扫空）")
            .hasSize(26);
        for (SqlEntry e : entries) {
            String label = e.mapper().getSimpleName() + "#" + e.method();
            String sql = lower(e.sql());
            assertThat(e.sql()).as("%s 禁止 ${} 注入面", label).doesNotContain("${");
            boolean retentionSweep = e.mapper() == KbCallLogMapper.class && "deleteBefore".equals(e.method());
            if (retentionSweep) {
                // 保留期清理按 create_time 跨租户删过期行（对齐 McpCallLogMapper.deleteBatchBefore），
                // 不按租户过滤是业务本意：到期日志对所有租户一视同仁清除，且不接受任何入参 tenantId。
                assertThat(e.kind()).isEqualTo("DELETE");
                assertThat(sql).as("%s 清理必须按 create_time < cutoff 且分批 LIMIT", label)
                    .contains("create_time < #{cutoff}").contains("limit #{limit}")
            .doesNotContain("order by id");
                continue;
            }
            assertThat(sql).as("%s 必须显式带 tenant_id", label).contains("tenant_id");
            switch (e.kind()) {
                case "SELECT" -> assertThat(sql).as("%s 查询必须带 tenant_id = 谓词", label)
                    .contains("tenant_id =");
                case "UPDATE" -> assertThat(sql).as("%s 更新必须带 WHERE tenant_id = 且限定 id", label)
                    .contains("where ").contains("tenant_id =").contains("id =");
                case "DELETE" -> {
                    if ("deleteByTenant".equals(e.method())) {
                        // 租户注销清理：按租户整表删除，业务上就是租户全量（无需 id）
                        assertThat(sql).as("%s 按租户删除必须带 WHERE tenant_id =", label)
                            .contains("where ").contains("tenant_id =");
                    } else {
                        assertThat(sql).as("%s 删除必须带 WHERE tenant_id = 且限定 id", label)
                            .contains("where ").contains("tenant_id =").contains("id =");
                    }
                }
                case "INSERT" -> assertThat(sql).as("%s 插入必须写入 tenant_id", label)
                    .contains("tenant_id");
                default -> throw new AssertionError("未知 SQL 类型: " + e.kind());
            }
        }

        String connInsert = lower(sqlOf(entries, KbConnectionMapper.class, "insertConnection"));
        assertThat(connInsert).contains("tenant_id").contains("#{c.tenantid}")
            .as("config_json 是 jsonb 列，写入必须 ::jsonb 强转").contains("#{c.configjson}::jsonb");
        String connUpdate = lower(sqlOf(entries, KbConnectionMapper.class, "updateConnection"));
        assertThat(connUpdate).contains("where tenant_id = #{c.tenantid} and id = #{c.id}");
        String connTest = lower(sqlOf(entries, KbConnectionMapper.class, "updateTestStatus"));
        assertThat(connTest).contains("where tenant_id = #{tenantid} and id = #{id}");
        String docHash = lower(sqlOf(entries, KbDocumentMapper.class, "selectByHash"));
        assertThat(docHash).contains("tenant_id = #{tenantid}").contains("connection_id = #{connectionid}")
            .contains("kb_id = #{kbid}").contains("content_hash = #{contenthash}");
        String docDelete = lower(sqlOf(entries, KbDocumentMapper.class, "deleteByIdTenant"));
        assertThat(docDelete).contains("where tenant_id = #{tenantid} and id = #{id}");
        String callLog = lower(sqlOf(entries, KbCallLogMapper.class, "selectRecentByTenant"));
        assertThat(callLog).contains("where tenant_id = #{tenantid}").contains("limit 100");
        String callLogPage = lower(sqlOf(entries, KbCallLogMapper.class, "selectPage"));
        assertThat(callLogPage).contains("where tenant_id = #{tenantid}")
            .contains("order by create_time desc, id desc").contains("limit #{limit} offset #{offset}")
            .contains("status = #{status}").contains("connection_id = #{connectionid}")
            .contains("strpos(lower(query_text), lower(#{keyword})) &gt; 0").contains("create_time &gt;= #{from}")
            .contains("create_time &lt;= #{to}");
        String callLogCount = lower(sqlOf(entries, KbCallLogMapper.class, "countByQuery"));
        assertThat(callLogCount).contains("where tenant_id = #{tenantid}")
            .contains("strpos(lower(query_text), lower(#{keyword})) &gt; 0").contains("create_time &gt;= #{from}");
        String callLogSummary = lower(sqlOf(entries, KbCallLogMapper.class, "selectSummary"));
        assertThat(callLogSummary).contains("where tenant_id = #{tenantid}")
            .contains("create_time >= #{since}").contains("hit_count > 0");
        String callLogDeleteBefore = lower(sqlOf(entries, KbCallLogMapper.class, "deleteBefore"));
        assertThat(callLogDeleteBefore).contains("delete from kb_call_log")
            .contains("create_time < #{cutoff}").contains("limit #{limit}")
            .doesNotContain("order by id");
    }

    @Test
    void 外接知识库生产链路不引用也不写mcp_server() throws Exception {
        Path base = backendRoot().resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant");
        List<Path> kbFiles = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base)) {
            stream.filter(Files::isRegularFile).filter(p -> {
                String name = p.getFileName().toString();
                String rel = base.relativize(p).toString().replace('\\', '/');
                return rel.contains("/kb/") || name.startsWith("Kb") || name.startsWith("AssistantKb")
                    || name.startsWith("KnowledgeSearch") || name.startsWith("AssistantKnowledge")
                    || name.startsWith("WeKnora");
            }).forEach(kbFiles::add);
        }
        assertThat(kbFiles).as("阳性计数：必须扫到全部 KB 生产文件").hasSizeGreaterThanOrEqualTo(25);
        List<String> names = kbFiles.stream().map(p -> p.getFileName().toString()).toList();
        assertThat(names).contains("AssistantKbSearchService.java", "AssistantKbConnectionService.java",
            "AssistantKbDocumentService.java", "WeKnoraHttpProvider.java", "KbConnectionMapper.java",
            "KbDocumentMapper.java", "KbCallLogMapper.java");

        for (Path file : kbFiles) {
            String code = stripJavaComments(read(file));
            String label = base.relativize(file).toString().replace('\\', '/');
            assertThat(code.toLowerCase(Locale.ROOT))
                .as("%s 不得触碰平台 mcp_server 表（知识库连接独立存储）", label)
                .doesNotContain("mcp_server")
                .doesNotContain("mcpserver");
        }

        String migration = stripDdlComments(read(repoRoot()
            .resolve("backend/script/sql/migration/20261223_weknora_kb.sql")));
        assertThat(migration.toLowerCase(Locale.ROOT))
            .as("迁移脚本只做 kb_* 表与 kb_binding 列，不读写 mcp_server")
            .doesNotContain("mcp_server");
    }

    @Test
    void DDL迁移可重复执行且与基线部署校验三处同步() throws Exception {
        Path repo = repoRoot();
        String migration = stripDdlComments(read(repo
            .resolve("backend/script/sql/migration/20261223_weknora_kb.sql")));
        String baseline = read(repo.resolve("backend/script/sql/baseline/01_schema.sql"));
        String deploySchema = read(repo.resolve("deploy/sql/initdb/01_schema.sql"));
        String deployMigrations = read(repo.resolve("deploy/sql/initdb/08_migrations.sql"));
        String verify = read(repo.resolve("deploy/sql/verify-schema.sql"));

        // 三张新表 + 专家绑定列，全部 IF NOT EXISTS / 可重复执行
        assertThat(migration).containsPattern("(?is)CREATE TABLE IF NOT EXISTS public\\.kb_connection\\s*\\(");
        assertThat(migration).containsPattern("(?is)CREATE TABLE IF NOT EXISTS public\\.kb_document\\s*\\(");
        assertThat(migration).containsPattern("(?is)CREATE TABLE IF NOT EXISTS public\\.kb_call_log\\s*\\(");
        assertThat(migration).containsPattern(
            "(?is)ALTER TABLE public\\.assistant_subagent_def\\s+ADD COLUMN IF NOT EXISTS kb_binding jsonb");
        assertThat(migration).containsPattern(
            "(?is)CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_connection_tenant_provider");

        assertThat(Pattern.compile("(?is)CREATE (?:UNIQUE )?TABLE\\s+(?!IF NOT EXISTS)")
            .matcher(migration).find()).as("迁移里所有 CREATE TABLE 必须带 IF NOT EXISTS").isFalse();
        assertThat(Pattern.compile("(?is)CREATE (?:UNIQUE )?INDEX\\s+(?!IF NOT EXISTS)")
            .matcher(migration).find()).as("迁移里所有 CREATE INDEX 必须带 IF NOT EXISTS").isFalse();
        java.util.regex.Matcher addCol = Pattern.compile("(?is)ADD COLUMN\\s+(?!IF NOT EXISTS)")
            .matcher(migration);
        int badAdd = 0;
        while (addCol.find()) {
            badAdd++;
        }
        assertThat(badAdd).as("迁移里所有 ADD COLUMN 必须带 IF NOT EXISTS").isZero();

        // 租户列与安全 / 状态约束
        String connBlock = tableBlock(migration, "kb_connection");
        String docBlock = tableBlock(migration, "kb_document");
        String logBlock = tableBlock(migration, "kb_call_log");
        assertThat(lower(connBlock)).contains("tenant_id character varying(20) not null")
            .contains("credential_ciphertext text not null")
            .contains("ck_kb_connection_provider check (provider in ('weknora', 'ragflow', 'maxkb', 'langchain_chatchat', 'qanything'))")
            .contains("ck_kb_connection_enabled")
            .contains("ck_kb_connection_private_network");
        assertThat(lower(docBlock)).contains("tenant_id character varying(20) not null")
            .contains("ck_kb_document_upload_status check (upload_status in ('uploading', 'parsing', 'ready', 'failed'))");
        assertThat(lower(logBlock)).contains("tenant_id character varying(20) not null")
            .contains("query_hash character varying(64) not null")
            .contains("ck_kb_call_log_status check (status in ('ok', 'empty', 'degraded', 'blocked', 'error'))");
        assertThat(Pattern.compile("(?i)\\bquery\\b(?!_)").matcher(logBlock).find())
            .as("kb_call_log 只存 query_hash，不得出现明文 query 列").isFalse();

        // 不加外键、不用序列 / 自增 / identity
        String lowerMigration = lower(migration);
        assertThat(lowerMigration).doesNotContain("references ").doesNotContain("foreign key")
            .doesNotContain("serial").doesNotContain("generated always")
            .doesNotContain("generated by default").doesNotContain("identity");

        // baseline 与 deploy initdb 同步
        for (String schema : new String[] {baseline, deploySchema}) {
            assertThat(schema).contains("CREATE TABLE public.kb_connection (")
                .contains("CREATE TABLE public.kb_document (")
                .contains("CREATE TABLE public.kb_call_log (")
                .contains("credential_ciphertext text NOT NULL")
                .contains("query_hash character varying(64) NOT NULL")
                .contains("kb_binding jsonb")
                .contains("uk_kb_connection_tenant_provider")
                .contains("idx_kb_document_content_hash")
                .contains("idx_kb_call_log_tenant_time");
        }
        assertThat(deployMigrations).containsPattern(
                "(?is)CREATE TABLE IF NOT EXISTS public\\.kb_connection\\s*\\(")
            .containsPattern("(?is)CREATE TABLE IF NOT EXISTS public\\.kb_document\\s*\\(")
            .containsPattern("(?is)CREATE TABLE IF NOT EXISTS public\\.kb_call_log\\s*\\(")
            .containsPattern("(?is)ADD COLUMN IF NOT EXISTS kb_binding jsonb");
        for (String col : new String[] {
            "public.assistant_subagent_def.kb_binding",
            "public.kb_connection.credential_ciphertext",
            "public.kb_connection.config_json",
            "public.kb_connection.allow_private_network",
            "public.kb_document.upload_status",
            "public.kb_document.content_hash",
            "public.kb_call_log.query_hash",
            "public.kb_call_log.status",
            "public.assistant_expert_package.certification",
            "public.assistant_subagent_def.kb_enforced",
            "public.kb_call_log.query_text"}) {
            assertThat(verify).as("verify-schema 关键列自检缺少 " + col).contains("'" + col + "'");
        }
        assertThat(verify).as("verify-schema 检索日志保留索引自检缺失")
            .contains("idx_kb_call_log_time");
    }

    @Test
    void 专家知识库正式化迁移可重复执行且基线部署校验同步() throws Exception {
        Path repo = repoRoot();
        String migration = stripDdlComments(read(repo
            .resolve("backend/script/sql/migration/20261228_expert_kb_formal.sql")));
        String baseline = read(repo.resolve("backend/script/sql/baseline/01_schema.sql"));
        String deploySchema = read(repo.resolve("deploy/sql/initdb/01_schema.sql"));
        String deployMigrations = read(repo.resolve("deploy/sql/initdb/08_migrations.sql"));
        String verify = read(repo.resolve("deploy/sql/verify-schema.sql"));

        assertThat(migration).containsPattern(
                "(?is)ALTER TABLE public\\.assistant_expert_package\\s+ADD COLUMN IF NOT EXISTS certification")
            .containsPattern("(?is)ALTER TABLE public\\.assistant_subagent_def\\s+ADD COLUMN IF NOT EXISTS kb_enforced")
            .containsPattern("(?is)ALTER TABLE public\\.kb_call_log\\s+ADD COLUMN IF NOT EXISTS query_text")
            .containsPattern("(?is)CREATE INDEX IF NOT EXISTS idx_kb_call_log_time")
            .containsPattern("(?is)UPDATE public\\.assistant_expert_package[^;]*certification = 'official'[^;]*certification = 'self'");
        assertThat(Pattern.compile("(?is)CREATE (?:UNIQUE )?TABLE\\s+(?!IF NOT EXISTS)")
            .matcher(migration).find()).as("20261228 迁移不得新建表").isFalse();
        assertThat(Pattern.compile("(?is)CREATE (?:UNIQUE )?INDEX\\s+(?!IF NOT EXISTS)")
            .matcher(migration).find()).as("迁移里所有 CREATE INDEX 必须带 IF NOT EXISTS").isFalse();
        Matcher addCol = Pattern.compile("(?is)ADD COLUMN\\s+(?!IF NOT EXISTS)").matcher(migration);
        int badAdd = 0;
        while (addCol.find()) {
            badAdd++;
        }
        assertThat(badAdd).as("迁移里所有 ADD COLUMN 必须带 IF NOT EXISTS").isZero();

        for (String schema : new String[] {baseline, deploySchema}) {
            assertThat(schema).as("基线/部署 schema 必须与 20261228 迁移终态一致")
                .contains("certification character varying(16) DEFAULT 'self'::character varying NOT NULL")
                .contains("CONSTRAINT ck_asst_expert_package_certification CHECK (certification IN ('official', 'verified', 'self'))")
                .contains("kb_enforced character(1) DEFAULT '0'::bpchar NOT NULL")
                .contains("CONSTRAINT ck_asst_subagent_def_kb_enforced CHECK (kb_enforced IN ('0', '1'))")
                .contains("query_text character varying(200)")
                .contains("CREATE INDEX idx_kb_call_log_time");
        }
        assertThat(deployMigrations).contains("20261228_expert_kb_formal.sql")
            .contains("20261228_expert_kb_changelog.sql");
        for (String col : new String[] {
            "public.assistant_expert_package.certification",
            "public.assistant_subagent_def.kb_enforced",
            "public.kb_call_log.query_text"}) {
            assertThat(verify).as("verify-schema 关键列自检缺少 " + col).contains("'" + col + "'");
        }
    }

    /** 去掉 Java 行注释与块注释（保留字符串字面量，避免误伤 URL 等）。 */
    private static String stripJavaComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        boolean inString = false;
        boolean inChar = false;
        while (i < n) {
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    inString = false;
                }
                i++;
            } else if (inChar) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    inChar = false;
                }
                i++;
            } else if (c == '"') {
                inString = true;
                out.append(c);
                i++;
            } else if (c == '\'') {
                inChar = true;
                out.append(c);
                i++;
            } else if (c == '/' && next == '/') {
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    i++;
                }
                i = Math.min(n, i + 2);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
