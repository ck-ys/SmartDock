package com.smartdock.shared.module.support;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQL 与代码必须是同一份口径：
 * <ul>
 *   <li>菜单归属、模块开关、部署形态三个值域约束（基线 + 迁移两处）里的值 = Java 里登记的值；</li>
 *   <li>每个业务模块包含哪些菜单，基线与迁移是同一份 ID 清单——新装的库和升级上来的库长得一样。</li>
 * </ul>
 *
 * <p>为什么要有这一条：真实库上的迁移演练只能比「每个模块几条」，两边各错一个 ID 数目照样对得上。</p>
 *
 * <p>变异验证（2026-12-14）：把 07 基线里「分析中心三行」的回填清单少写一个 ID → 上面「同一份清单」没红
 * （02 的清单里本来就有这三个 ID，并集照样对得上），新增的两条才红：新装库里晚插入的业务菜单必须在本文件再贴一次标签、
 * 清单里的 ID 必须都是基线真插过的行。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleSqlContractTest {

    private static final Pattern MENU_KEY_CHECK = Pattern.compile(
        "ck_sys_menu_module_key\\s+CHECK\\s*\\(\\s*module_key\\s+IN\\s*\\(([^)]*)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MODULE_KEY_CHECK = Pattern.compile(
        "ck_sys_module_key\\s+CHECK\\s*\\(\\s*module_key\\s+IN\\s*\\(([^)]*)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MODE_CHECK = Pattern.compile(
        "ck_sys_deployment_mode\\s+CHECK\\s*\\(\\s*mode\\s+IN\\s*\\(([^)]*)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MENU_BACKFILL = Pattern.compile(
        "module_key\\s*=\\s*'(\\w+)'\\s+WHERE\\s+(?:sys_menu\\.)?menu_id\\s+IN\\s*\\(([^)]*)\\)");
    private static final Pattern MENU_INSERT_HEAD = Pattern.compile(
        "INSERT\\s+INTO\\s+(?:public\\.)?sys_menu\\s*\\([^)]*\\)\\s*(?:VALUES|SELECT)\\b", Pattern.CASE_INSENSITIVE);
    /** 菜单元组的开头：(menu_id, '名称', parent_id, order_num, —— 按 sys_menu 的列顺序认，别的表对不上；括号可有可无 */
    private static final Pattern MENU_TUPLE = Pattern.compile(
        "\\(?\\s*(\\d{4,})\\s*,\\s*'[^']*'\\s*,\\s*\\d+\\s*,\\s*-?\\d+\\s*,");

    private static final String MIGRATION = "2026-12-14_platform_pivot_module_gate.sql";

    /** 把某个菜单挪到某个父目录的 UPDATE（SET 与 WHERE 之间可以夹 order_num / update_time） */
    private static final Pattern MENU_MOVE = Pattern.compile(
        "UPDATE\\s+(?:public\\.)?sys_menu\\s+SET\\s+parent_id\\s*=\\s*(\\d+),[^;]*?WHERE\\s+menu_id\\s*=\\s*(\\d+)\\b",
        Pattern.CASE_INSENSITIVE);
    /** 「拿过这些子菜单的角色，补授某个父目录」的派生语句 */
    private static final Pattern PARENT_GRANT = Pattern.compile(
        "SELECT\\s+DISTINCT\\s+rm\\.role_id\\s*,\\s*(\\d+)\\s+FROM\\s+(?:public\\.)?sys_role_menu\\s+rm\\s+WHERE\\s+rm\\.menu_id\\s+IN\\s*\\(([^)]*)\\)",
        Pattern.CASE_INSENSITIVE);
    /** 行首的 -- 注释（文件头的回滚示例也写成 UPDATE，不能当成真的语句去匹配） */
    private static final Pattern LINE_COMMENT = Pattern.compile("(?m)^[ \\t]*--[^\\n]*");

    @Test
    void 菜单归属值域_基线与迁移都是核心加五个模块() throws IOException {
        Set<String> expected = new TreeSet<>(ModuleRegistry.moduleKeys());
        expected.add(ModuleKeys.CORE);
        assertEquals(expected, quotedValues(matchOne(MENU_KEY_CHECK, read("baseline/01_schema.sql"))), "基线 01");
        assertEquals(expected, quotedValues(matchOne(MENU_KEY_CHECK, read("migration/" + MIGRATION))), "迁移");
    }

    @Test
    void 模块开关表值域_只有五个业务模块_基线与迁移一致() throws IOException {
        Set<String> expected = new TreeSet<>(ModuleRegistry.moduleKeys());
        assertEquals(expected, quotedValues(matchOne(MODULE_KEY_CHECK, read("baseline/01_schema.sql"))), "基线 01");
        assertEquals(expected, quotedValues(matchOne(MODULE_KEY_CHECK, read("migration/" + MIGRATION))), "迁移");
    }

    @Test
    void 部署形态值域_三种_基线与迁移一致() throws IOException {
        Set<String> expected = Set.of(DeploymentModes.SOLO, DeploymentModes.SHARED, DeploymentModes.ORG);
        assertEquals(expected, quotedValues(matchOne(MODE_CHECK, read("baseline/01_schema.sql"))), "基线 01");
        assertEquals(expected, quotedValues(matchOne(MODE_CHECK, read("migration/" + MIGRATION))), "迁移");
    }

    @Test
    void 每个业务模块包含哪些菜单_基线与迁移是同一份清单() throws IOException {
        String migration = read("migration/" + MIGRATION);
        for (String key : ModuleRegistry.moduleKeys()) {
            Set<Long> inMigration = menuIds(migration, key);
            Set<Long> inBaseline = new TreeSet<>(menuIds(read("baseline/02_reference.sql"), key));
            inBaseline.addAll(menuIds(read("baseline/07_analytics.sql"), key));
            assertTrue(inBaseline.size() >= 5, "基线里「" + key + "」的菜单清单读出来是空的，正则或文件定位错了");
            assertEquals(inBaseline, inMigration,
                "「" + key + "」的菜单清单两边不一样（新装的库和升级上来的库会长得不同）");
        }
        assertEquals(45 + 15 + 21 + 12 + 5, totalMenuIds(migration), "迁移里五个模块的菜单 ID 不能重复出现");
    }

    @Test
    void 新装库_晚于回填块插入的业务菜单_同一个文件里必须再贴一次模块标签() throws IOException {
        // 新装按 01 → 07 顺序跑。02 的回填块跑在后面几个文件之前，之后才插入的业务菜单拿到的是列默认值 core——
        // 本文件里没人再贴一次标签，模块关着时它就会照常出现在侧边栏（而且角色授权树里看着一切正常）
        Map<Long, String> keyOfMenu = moduleKeyByMenuId(read("migration/" + MIGRATION));
        for (String file : baselineFilesAfterSchema()) {
            String text = read("baseline/" + file);
            for (Long id : insertedMenuIds(text)) {
                String key = keyOfMenu.get(id);
                if (key == null) {
                    continue; // 核心菜单：默认值就是对的
                }
                assertTrue(menuIds(text, key).contains(id),
                    "基线 " + file + " 插入了菜单 " + id + "（属于「" + key + "」），但本文件没有把它贴上模块标签——"
                        + "新装库里它会按默认的 core 处理，模块关着也照常出现在侧边栏");
            }
        }
    }

    @Test
    void 回填清单里的菜单ID_都必须是基线真插过的行() throws IOException {
        // 两处清单要是抄了同一个不存在的 ID（手滑一位数），上面「同一份清单」是比不出来的
        Set<Long> inserted = new TreeSet<>();
        for (String file : baselineFilesAfterSchema()) {
            inserted.addAll(insertedMenuIds(read("baseline/" + file)));
        }
        assertTrue(inserted.size() > 100, "基线里读出来的菜单行太少（" + inserted.size() + "），元组正则或文件定位错了");
        for (String key : ModuleRegistry.moduleKeys()) {
            Set<Long> listed = menuIds(read("migration/" + MIGRATION), key);
            for (Long id : listed) {
                if (INSERTED_BY_ANOTHER_BRANCH.contains(id)) {
                    continue;
                }
                assertTrue(inserted.contains(id), "「" + key + "」的回填清单里有菜单 " + id + "，但基线从没插入过这一行");
            }
        }
    }

    /**
     * 清单里有、本分支的基线还没插入的菜单，只有一处且是有意的：9105「余额兜底开关」在 feat/billing-two-layer 分支
     * （提交 9f42dcf1，未合并），正式库已经按那条分支的迁移插进去了。本清单先带上它——两条分支合并后，
     * 那边的迁移与基线（文件名都排在 12-14 之前）先插入，本清单再贴标签，顺序是对的。
     * 那条分支合并进来以后这个 ID 会被基线插入，这一行就可以删了（留着也不会放过别的漏网 ID）。
     */
    private static final Set<Long> INSERTED_BY_ANOTHER_BRANCH = Set.of(9105L);

    @Test
    void 模块开关权限点与平台管理员角色_基线与迁移都登记了() throws IOException {
        for (String text : List.of(read("baseline/02_reference.sql"), read("baseline/04_role_menu.sql"),
            read("migration/" + MIGRATION))) {
            assertTrue(text.contains("smartdock:module:edit"), "缺模块开关权限点");
        }
        assertTrue(read("baseline/04_role_menu.sql").contains("'platform_admin'"), "基线要种平台管理员角色");
        assertTrue(read("migration/" + MIGRATION).contains("'platform_admin'"), "老库升级也要补平台管理员角色");
        // 新装库不会跑迁移：基线必须先给 role1 补 12073，platform_admin 照抄时才拿得到 smartdock:module:edit
        String baselineGrants = withoutComments(read("baseline/04_role_menu.sql"));
        String migrationSql = withoutComments(read("migration/" + MIGRATION));
        int baselineRole1 = baselineGrants.indexOf("SELECT 1, 12073");
        int baselineCopy = baselineGrants.indexOf("'platform_admin'");
        assertTrue(baselineRole1 >= 0 && baselineCopy > baselineRole1,
            "基线 04：要在 platform_admin 照抄角色 1 授权之前，先给角色 1 补 12073");
        assertTrue(migrationSql.contains("r.role_id, 12073"), "迁移：显式给超管角色补 12073");
        assertTrue(read("migration/" + MIGRATION).contains("path = 'my-notice'"), "迁移要把「我的消息」挪出任务中心");
        assertTrue(read("baseline/02_reference.sql").contains("'my-notice'"), "基线里「我的消息」直接落在系统目录下");
    }

    @Test
    void 核心页AI用量明细_不挂在计费目录下() throws IOException {
        // 历史迁移契约（2026-12-14）：当时「AI用量明细」(9066) 挂在计费目录「租户账单与用量」(12072) 下，
        // 计费一关就跟着目录从菜单里消失；处理是挪到核心目录「平台设置」(12071)。
        // 2026-12-26 菜单重排已删除 12071/12072，9066 平铺直挂「平台运营」(6)；最终态由 SysMenuStructureTest 钉住，
        // 这里保留历史迁移文本的回归契约，避免清理旧段时误伤。
        long usage = 9066L;
        long billingDir = 12072L;
        long settingsDir = 12071L;
        String migration = read("migration/" + MIGRATION);
        String baseline = read("baseline/02_reference.sql");
        String grants = read("baseline/04_role_menu.sql");
        for (Map.Entry<String, String> sql : Map.of("迁移", migration, "基线 02", baseline).entrySet()) {
            assertTrue(movedTo(sql.getValue(), usage, settingsDir), sql.getKey() + "：要把「AI用量明细」挪到「平台设置」下");
            assertTrue(!movedTo(sql.getValue(), usage, billingDir), sql.getKey() + "：「AI用量明细」不能再被挪进「租户账单与用量」");
        }
        assertTrue(!moduleKeyByMenuId(withoutComments(migration)).containsKey(usage), "「AI用量明细」是核心页，不该出现在任何模块的回填清单里");
        // 拿过这一页的角色要跟着拿到新父目录：菜单树只下发「父亲也在授权里」的节点
        assertTrue(parentGrantCovers(grants, settingsDir, usage), "基线 04：授过「AI用量明细」的角色要补授「平台设置」");
        assertTrue(parentGrantCovers(migration, settingsDir, usage), "迁移：授过「AI用量明细」的角色要补授「平台设置」");

        String current = read("migration/20261226_admin_menu_refactor.sql");
        assertTrue(current.contains("parent_id = 6") && current.contains("9066"),
            "2026-12-26 终态：9066 平铺直挂平台运营(6)");
        assertTrue(current.contains("DELETE FROM public.sys_menu WHERE menu_id IN (12071, 12072)"),
            "2026-12-26 终态：旧目录 12071/12072 已删除");
    }

    private static String withoutComments(String sql) {
        return LINE_COMMENT.matcher(sql).replaceAll("");
    }

    private static boolean movedTo(String sql, long menuId, long parentId) {
        Matcher m = MENU_MOVE.matcher(withoutComments(sql));
        while (m.find()) {
            if (Long.parseLong(m.group(1)) == parentId && Long.parseLong(m.group(2)) == menuId) {
                return true;
            }
        }
        return false;
    }

    private static boolean parentGrantCovers(String sql, long parentMenuId, long childMenuId) {
        Matcher m = PARENT_GRANT.matcher(withoutComments(sql));
        while (m.find()) {
            if (Long.parseLong(m.group(1)) != parentMenuId) {
                continue;
            }
            for (String id : m.group(2).split(",")) {
                if (Long.parseLong(id.trim()) == childMenuId) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String read(String relative) throws IOException {
        Path file = repoRoot().resolve("backend/script/sql").resolve(relative);
        assertTrue(Files.isRegularFile(file), "找不到 " + file);
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String matchOne(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        assertTrue(m.find(), "没找到约束定义：" + pattern.pattern());
        String value = m.group(1);
        assertTrue(!m.find(), "约束定义出现了两次：" + pattern.pattern());
        return value;
    }

    private static Set<String> quotedValues(String values) {
        return Pattern.compile("'([^']*)'").matcher(values).results().map(r -> r.group(1)).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<Long> menuIds(String text, String moduleKey) {
        Set<Long> ids = new TreeSet<>();
        Matcher m = MENU_BACKFILL.matcher(text);
        while (m.find()) {
            if (m.group(1).equals(moduleKey)) {
                for (String id : m.group(2).split(",")) {
                    ids.add(Long.parseLong(id.trim()));
                }
            }
        }
        return ids;
    }

    private static int totalMenuIds(String text) {
        List<Long> all = new ArrayList<>();
        Matcher m = MENU_BACKFILL.matcher(text);
        while (m.find()) {
            for (String id : m.group(2).split(",")) {
                all.add(Long.parseLong(id.trim()));
            }
        }
        return all.size();
    }

    /** 菜单 ID → 所属模块，以迁移的回填清单为准（迁移是老库与新装共同的对账基准） */
    private static Map<Long, String> moduleKeyByMenuId(String text) {
        Map<Long, String> out = new HashMap<>();
        Matcher m = MENU_BACKFILL.matcher(text);
        while (m.find()) {
            for (String id : m.group(2).split(",")) {
                out.put(Long.parseLong(id.trim()), m.group(1));
            }
        }
        return out;
    }

    /**
     * 一份 SQL 里所有 INSERT INTO sys_menu 真正插入的菜单 ID。基线里有两种写法都认：
     * 单行 / 多行 VALUES (id, …)，以及 INSERT … SELECT id, '名称', … WHERE NOT EXISTS（一次一行）。
     */
    private static List<Long> insertedMenuIds(String text) {
        List<Long> ids = new ArrayList<>();
        Matcher head = MENU_INSERT_HEAD.matcher(text);
        while (head.find()) {
            int p = head.end();
            while (true) {
                while (p < text.length() && (Character.isWhitespace(text.charAt(p)) || text.charAt(p) == ',')) {
                    p++;
                }
                Matcher tuple = MENU_TUPLE.matcher(text).region(p, text.length());
                if (!tuple.lookingAt()) {
                    break;
                }
                ids.add(Long.parseLong(tuple.group(1)));
                if (text.charAt(tuple.start()) != '(') {
                    break; // SELECT 写法一条语句只插一行
                }
                p = afterTuple(text, tuple.start());
            }
        }
        return ids;
    }

    /**
     * 从一个元组的左括号走到它自己的右括号之后（括号配对、字符串里的括号和 '' 转义都不算），
     * 这样多行 VALUES 里下一行的 (id, … 才接得上。
     */
    private static int afterTuple(String text, int openParen) {
        int depth = 0;
        boolean inString = false;
        for (int i = openParen; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\'') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inString = false;
                    }
                }
            } else if (c == '\'') {
                inString = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            } else if (c == ';') {
                // 语句都结束了还没等到右括号：说明这不是一个完整元组，别再往后吞
                return i;
            }
        }
        return text.length();
    }

    /** 基线里 01 之后的全部脚本，按文件名（= 执行顺序）排好 */
    private static List<String> baselineFilesAfterSchema() throws IOException {
        try (var stream = Files.list(repoRoot().resolve("backend/script/sql/baseline"))) {
            return stream.map(p -> p.getFileName().toString())
                .filter(name -> name.endsWith(".sql") && !name.startsWith("01"))
                .sorted()
                .toList();
        }
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 backend/script/sql/baseline）");
    }
}
