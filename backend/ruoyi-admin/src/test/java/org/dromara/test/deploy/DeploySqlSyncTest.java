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
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 一键部署的首启建库脚本（{@code deploy/sql/initdb}）必须和权威 SQL 一致（第三轮多审 B5，2026-12-06）。
 *
 * <p>病根：建库脚本是「抄」出来的——01..07 抄基线、08 是全部迁移文件合并起来的，抄完没人管对不对。
 * 2026-12-06 在 12 机器上拿官方镜像首次建库实测：新库比基线少 1 张表（{@code ai_search_service}）；
 * 当时部署包里的 08 只有 66 段、迁移目录有 71 份——少 5 份迁移，末尾还接着一段手写的内容（动手时先数出 3 份，
 * 重新生成后逐段对账才是 5 份，以 66 对 71 为准）。照着 README 部署的人，起来就是一个缺表缺菜单的库，后端访问那张表才报错。
 * 核对脚本原来只在 {@code .workshop/} 里（不进 git），开源用户和自己都跑不到；所以把口径立成测试，
 * 跟着 {@code local} 组每次都跑。</p>
 *
 * <p>口径（和 {@code deploy/sql/initdb/README.md} 的承诺一致，行尾差异不算）：</p>
 * <ul>
 *   <li>01..07 = {@code backend/script/sql/baseline/} 同名文件原文；</li>
 *   <li>08 = 文件头 ＋ {@code backend/script/sql/migration/*.sql} 按文件名序，每份前面一行分隔线、内容原文；</li>
 *   <li>{@code deploy/sql/verify-schema.sql} 的期望清单 = 基线 01 ＋ 07 里建的全部表。</li>
 * </ul>
 *
 * <p>改了基线或迁移以后（第四轮多审 glm54 V-7：以前这里让人去跑一个只在 {@code .workshop/} 里、不进 git 的脚本，
 * 克隆仓的人照着做走不通——现在把做法直接写在这）：01..07 换成基线同名文件的原文；08 保留第一条分隔线之前的文件头，
 * 后面按文件名序把每份迁移「一行分隔线 ＋ 原文」重新拼一遍；自检清单按基线 01 ＋ 07 重新列。
 * 别手改部署包里别的东西——多一段手写的内容这里也会红。</p>
 */
@Tag("local")
class DeploySqlSyncTest {

    private static final List<String> COPIES = List.of(
        "01_schema.sql", "02_reference.sql", "03_identity.sql", "04_role_menu.sql",
        "05_demo_data.optional.sql", "06_profile_protocol.sql", "07_analytics.sql");
    /** 建表语句的表名（schema.name；没写 schema 的算 public） */
    private static final Pattern CREATE_TABLE =
        Pattern.compile("CREATE TABLE(?:\\s+IF NOT EXISTS)?\\s+([A-Za-z_][\\w.]*)", Pattern.CASE_INSENSITIVE);
    /** verify-schema.sql 里期望清单的一行：{@code   ('public.sys_user'),} */
    private static final Pattern EXPECTED_ROW = Pattern.compile("^\\s*\\('([^']+)'\\),?\\s*$", Pattern.MULTILINE);

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline")) && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 backend/script/sql/baseline 和 deploy/sql/initdb）");
    }

    /** 行尾差异不算（基线是 LF、部署包沿用它自己原来的行尾） */
    private static String norm(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String separator(String file) {
        return "-- ===================== " + file + " =====================\n";
    }

    @Test
    void theSevenBaselineCopiesAreVerbatim() throws IOException {
        Path repo = repoRoot();
        List<String> different = new ArrayList<>();
        for (String name : COPIES) {
            if (!norm(repo.resolve("backend/script/sql/baseline").resolve(name))
                .equals(norm(repo.resolve("deploy/sql/initdb").resolve(name)))) {
                different.add(name);
            }
        }
        assertTrue(different.isEmpty(),
            "部署包里这几份和基线对不上（换成 backend/script/sql/baseline/ 里同名文件的原文，别手改别的）：" + different);
    }

    @Test
    void theMergedMigrationsFileHoldsEveryMigrationFileVerbatimInNameOrder() throws IOException {
        Path repo = repoRoot();
        Path migrations = repo.resolve("backend/script/sql/migration");
        List<String> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(migrations)) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).sorted().forEach(files::add);
        }
        assertTrue(files.size() >= 60, "迁移目录只看到 " + files.size() + " 份，目录定位错了：" + migrations);

        String merged = norm(repo.resolve("deploy/sql/initdb/08_migrations.sql"));
        List<String> problems = new ArrayList<>();
        int at = -1;
        for (String f : files) {
            String marker = separator(f);
            int i = merged.indexOf(marker);
            if (i < 0) {
                problems.add("迁移目录里有、08 里没有：" + f);
                continue;
            }
            if (i < at) {
                problems.add("顺序和文件名序对不上：" + f);
            }
            at = i;
            if (!merged.substring(i + marker.length()).startsWith(norm(migrations.resolve(f)))) {
                problems.add("08 里这一段和迁移文件原文不一样：" + f);
            }
        }
        Matcher extra = Pattern.compile("^-- ===================== (.+?) =====================$", Pattern.MULTILINE).matcher(merged);
        while (extra.find()) {
            if (!files.contains(extra.group(1))) {
                problems.add("08 里有、迁移目录里没有：" + extra.group(1));
            }
        }
        // 整份相等（第四轮多审 glm54 V-3）：上面逐段核对原文，抓得到「少迁移 / 内容被改」，
        // 抓不到「多出来的内容」——段与段之间夹一段手写的、末尾再接一段，每一段照样以迁移原文开头。
        // 这个目录本来就是手抄出来的，2026-12-06 在真机上见到的病灶里就有一段 95 行的手写内容。
        // 所以再比一次：第一条分隔线之前的文件头 ＋ 每份（分隔线 ＋ 原文），一个字都不多
        int headEnd = merged.indexOf(separator(files.get(0)));
        if (headEnd >= 0) {
            StringBuilder wanted = new StringBuilder(merged.substring(0, headEnd));
            for (String f : files) {
                wanted.append(separator(f)).append(norm(migrations.resolve(f)));
            }
            if (!merged.equals(wanted.toString())) {
                problems.add("08 里有不是「迁移文件原文」的内容（手写的段，或者夹在两份迁移之间的）："
                    + firstStray(merged, wanted.toString()));
            }
        }
        assertTrue(problems.isEmpty(), "08_migrations.sql 和迁移目录对不上（文件头之后只许是：每份迁移一行分隔线 ＋ 原文，按文件名序）：\n"
            + String.join("\n", problems));
    }

    /** 08 和它应有的样子从哪里开始不一样：报行号和那里的一小段，好直接翻过去看 */
    private static String firstStray(String have, String wanted) {
        int k = 0;
        int limit = Math.min(have.length(), wanted.length());
        while (k < limit && have.charAt(k) == wanted.charAt(k)) {
            k++;
        }
        String snippet = have.substring(k, Math.min(have.length(), k + 80)).replace("\n", " ⏎ ");
        return "第 " + ((int) have.substring(0, k).lines().count() + 1) + " 行起：" + snippet;
    }

    /**
     * 2026-12-13：agentscope_store.item_key 必须和框架 PostgresDialect 的建表字面量一致（2048）。
     * 框架只校验列名、从不 ALTER 已有表；基线退回 255 时，启用 JDBC 工作区/会话日志后
     * 超过 255 字符的 key 会在运行期报 value too long for type character varying(255)。
     */
    @Test
    void agentscopeStoreItemKeyMustMatchFrameworkWidth() throws IOException {
        Path repo = repoRoot();
        String schema = norm(repo.resolve("backend/script/sql/baseline/01_schema.sql"));
        Matcher t = Pattern.compile(
                "CREATE TABLE agentscope\\.agentscope_store \\(.*?\\);", Pattern.CASE_INSENSITIVE | Pattern.DOTALL)
            .matcher(schema);
        assertTrue(t.find(), "基线里没找到 agentscope.agentscope_store 建表语句");
        assertTrue(Pattern.compile("item_key character varying\\(2048\\)", Pattern.CASE_INSENSITIVE)
            .matcher(t.group()).find(), "baseline 01 的 item_key 必须加宽到 varchar(2048)（框架口径）");

        Path migration = repo.resolve("backend/script/sql/migration/2026-12-13_agentscope_item_key_2048.sql");
        assertTrue(Files.exists(migration), "缺 item_key 加宽迁移，存量库升不上来");
        assertTrue(norm(migration).replaceAll("\\s+", " ")
            .contains("ALTER COLUMN item_key TYPE varchar(2048)"), "迁移里必须真的把 item_key 改成 varchar(2048)");
    }

    @Test
    void newAssistantTablesThreadIdMatchesExistingWidth() throws IOException {
        Path repo = repoRoot();
        String baseline = norm(repo.resolve("backend/script/sql/baseline/01_schema.sql"));
        Matcher existing = Pattern.compile("CREATE TABLE public\\.assistant_conversation \\(.*?\\);",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(baseline);
        assertTrue(existing.find(), "baseline 里没找到既有 assistant_conversation 建表语句");
        assertTrue(Pattern.compile("thread_id character varying\\(128\\)", Pattern.CASE_INSENSITIVE)
            .matcher(existing.group()).find(), "既有助手表 thread_id 口径应为 varchar(128)");
        for (String table : List.of("assistant_blocked_capability", "assistant_workspace_trash")) {
            Matcher t = Pattern.compile("CREATE TABLE public\\." + table + " \\(.*?\\);",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(baseline);
            assertTrue(t.find(), "baseline 里没找到 " + table + " 建表语句");
            assertTrue(Pattern.compile("thread_id character varying\\(128\\)", Pattern.CASE_INSENSITIVE)
                .matcher(t.group()).find(), table + " 的 thread_id 必须与既有助手表一致为 varchar(128)");
        }
        String batch1 = norm(repo.resolve("backend/script/sql/migration/2026-12-17_three_boards_batch1.sql"));
        for (String table : List.of("assistant_blocked_capability", "assistant_workspace_trash")) {
            Matcher t = Pattern.compile("CREATE TABLE IF NOT EXISTS public\\." + table + " \\(.*?\\);",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(batch1);
            assertTrue(t.find(), "2026-12-17 迁移里没找到 " + table + " 建表语句");
            assertTrue(Pattern.compile("thread_id character varying\\(128\\)", Pattern.CASE_INSENSITIVE)
                .matcher(t.group()).find(), "2026-12-17 迁移里 " + table + " 的 thread_id 也应为 varchar(128)");
        }
        Path migration = repo.resolve("backend/script/sql/migration/2026-12-18_three_boards_thread_id_128.sql");
        assertTrue(Files.exists(migration), "缺两张新表 thread_id 加宽到 128 的增量迁移");
        String sql = norm(migration).replaceAll("\\s+", " ");
        assertTrue(sql.contains("ALTER TABLE public.assistant_blocked_capability ALTER COLUMN thread_id TYPE character varying(128)"),
            "迁移里要把 assistant_blocked_capability.thread_id 放宽到 128");
        assertTrue(sql.contains("ALTER TABLE public.assistant_workspace_trash ALTER COLUMN thread_id TYPE character varying(128)"),
            "迁移里要把 assistant_workspace_trash.thread_id 放宽到 128");
    }

    @Test
    void theSchemaSelfCheckListsEveryTableTheBaselineCreates() throws IOException {
        Path repo = repoRoot();
        Set<String> expected = new TreeSet<>();
        for (String name : List.of("01_schema.sql", "07_analytics.sql")) {
            expected.addAll(tablesCreated(norm(repo.resolve("backend/script/sql/baseline").resolve(name))));
        }
        assertTrue(expected.size() >= 100, "基线里只数出 " + expected.size() + " 张表，口径不对");

        Set<String> listed = new TreeSet<>();
        Matcher m = EXPECTED_ROW.matcher(norm(repo.resolve("deploy/sql/verify-schema.sql")));
        while (m.find()) {
            listed.add(m.group(1));
        }

        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(listed);
        Set<String> extra = new TreeSet<>(listed);
        extra.removeAll(expected);
        assertEquals(List.of(), new ArrayList<>(missing), "基线建了、自检清单里没列的表（新库缺了它自检也不会报）：" + missing);
        assertEquals(List.of(), new ArrayList<>(extra), "自检清单里列了、基线并不建的表（新库上自检永远报缺）：" + extra);
    }

    private static Set<String> tablesCreated(String sql) {
        Set<String> out = new TreeSet<>();
        Matcher m = CREATE_TABLE.matcher(sql);
        while (m.find()) {
            String n = m.group(1).toLowerCase();
            out.add(n.contains(".") ? n : "public." + n);
        }
        return out;
    }
}
