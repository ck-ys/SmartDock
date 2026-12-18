package org.dromara.test.system;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 企业后台菜单结构门禁（Q9-1，2026-12-16）：三条规矩 R1–R3 + 五条门禁 G1–G5。
 *
 * <p>为什么要有这一条：菜单已经被改过四轮（12-10 撞号、12-11 三合一、12-12 重排、12-13 定稿），
 * 每次都是人工发现、人工修，修完下一批又乱——因为没有任何测试拦过 sys_menu 的层级、类型、order。
 * 本测试直接解释基线 SQL（{@code 02_reference.sql + 07_analytics.sql}）得到最终菜单表，
 * 再对最终表跑五条门禁；改坏任何一条都会红，带文件定位在报错信息里。</p>
 *
 * <p><b>G5 口径（如实写清，不假绿）：</b>隐藏页面 = {@code menu_type='C' AND visible='1'}（本库 visible='1' 是隐藏，
 * '0' 才是显示；按钮 F 与目录 M 不算页面，不纳入 G5 的 C 口径）。Q9-1 落地后共 9 个隐藏 C 页面：
 * 130 / 131 / 133 / 9068 / 9096 / 11900 / 11936 / 11997 八个在 remark 写了真实入口菜单（{@code 入口菜单=<menu_id>}，
 * 门禁校验该入口菜单存在、可见、启用且为可点页面/目录）；107 通知公告页当前没有界面入口（页面文件仍在，
 * 旧直链 /system/notice 可直达；导航栏铃铛跳的是「我的消息」9020，不是这一页），显式登记在
 * {@link #TRUE_HIDDEN_PAGES} 里并写明原因——新增隐藏页必须显式归类，漏写入口且不在真隐藏清单即红。
 * 未覆盖：Q9-3 要求的「5 个后门入口补注释 + 预览成员视角」不在本测试范围；107 的入口补链是 Q9-3 的遗留项。</p>
 *
 * <p><b>R2/G3 的 F 口径：</b>菜单类型 F 是权限按钮行（不生成路由、不进侧栏），G3 只对导航节点 M/C/L 判混排，
 * 不与 F 混算——例如「平台设置」12071 下既有 C 页面又有 F 按钮 12073 是既有合法形态。</p>
 *
 * <p><b>G4 深度口径：</b>可点层级 = 从页面向上数「可点的导航节点」：页面本身算 1 层；
 * M 目录且 {@code path != '#'} 算 1 层；文字分隔 L、以及历史 {@code path='#'} 的分组标题（前端渲染成纯标签、
 * 不参与点击）不计层。例：平台运营(6, path=tenant) → 平台设置(12071, path=#) → 租户管理(121) 计 2 层；
 * 本次压平前 风控中心(9080) → 风控配置(11910, M, path=config) → 规则配置(9082) 计 3 层，G4 会红；
 * 压平后 11910 转 L、三个页面挂 9080，计 2 层。已知历史遗留：12071/12072 仍是 M+path='#'（UI 批 1 的
 * 分组标题节点，前端兼容 path='#' 渲染；不在 Q9-1 要求的三处结构改动内），后续菜单收敛批再迁成 L。</p>
 *
 * <p><b>变异/自检：</b>测试底部 {@code 门禁自检_每一条都能在坏数据上变红} 给每条门禁喂了最小坏数据，
 * 确保五条断言不是永远成功的空断言；另对 G5 喂了「缺入口 / 入口菜单不存在 / 入口菜单隐藏」三类坏数据。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysMenuStructureTest {

    private static final long SYSTEM_MENU_ID = 1L;
    private static final long TASK_CENTER_MENU_ID = 9000L;
    private static final long SETTINGS_MENU_ID = 12075L;
    private static final long GROUP_ADMIN_ID = 12070L;
    private static final long GROUP_MONITOR_ID = 2L;
    private static final long GROUP_SUPPORT_ID = 9180L;
    private static final long RISK_DIR_ID = 9080L;
    private static final long RISK_CONFIG_ID = 11910L;
    private static final long LOG_DIR_ID = 108L;
    private static final long ENGINE_OPS_DIR_ID = 12018L;

    private static final String Q3_MIGRATION = "20261216_q3_system_settings_menu.sql";
    private static final String Q9_MIGRATION = "20261216_q9_menu_rules.sql";
    private static final String MARK_START = "-- ==== Q3_Q9_MENU_START";
    private static final String MARK_END = "-- ==== Q3_Q9_MENU_END ====";

    private static final List<Long> GROUP_ADMIN_PAGES =
        List.of(100L, 101L, 102L, 103L, 104L, 105L, 106L, 118L, 123L);
    private static final List<Long> GROUP_MONITOR_PAGES =
        List.of(500L, 501L, 109L, 12010L, 113L, 117L, 12001L, 120L);
    private static final List<Long> GROUP_SUPPORT_PAGES = List.of(9150L, 9160L, 9170L);
    private static final List<Long> RISK_CONFIG_PAGES = List.of(9082L, 9086L, 11911L);

    /**
     * 真隐藏页面：当前没有界面入口，保留旧直链可达；Q9-3 再决定补入口还是显性化。
     * 107 通知公告页：前端导航栏铃铛跳 /smartdock/notice（我的消息 9020），不是 /system/notice 这一页，
     * 仓里也没有任何按钮跳转到「通知公告」菜单（2026-12-16 静态检索 0 命中）。
     */
    private static final Set<Long> TRUE_HIDDEN_PAGES = Set.of(107L);

    private static final List<String> COMPARE_FIELDS = List.of(
        "menu_name", "parent_id", "order_num", "path", "component", "query_param",
        "is_frame", "is_cache", "menu_type", "visible", "status", "perms", "icon", "module_key", "remark");

    private static final Map<String, String> MENU_DEFAULTS = new HashMap<>();

    static {
        MENU_DEFAULTS.put("parent_id", "0");
        MENU_DEFAULTS.put("order_num", "0");
        MENU_DEFAULTS.put("path", "");
        MENU_DEFAULTS.put("component", null);
        MENU_DEFAULTS.put("query_param", null);
        MENU_DEFAULTS.put("is_frame", "1");
        MENU_DEFAULTS.put("is_cache", "0");
        MENU_DEFAULTS.put("menu_type", "");
        MENU_DEFAULTS.put("visible", "0");
        MENU_DEFAULTS.put("status", "0");
        MENU_DEFAULTS.put("perms", null);
        MENU_DEFAULTS.put("icon", "#");
        MENU_DEFAULTS.put("module_key", "core");
        MENU_DEFAULTS.put("remark", "");
    }

    private static final Pattern INSERT_MENU = Pattern.compile(
        "(?is)^INSERT\\s+INTO\\s+(?:public\\.)?sys_menu\\s*\\(([^)]*)\\)\\s*(VALUES|SELECT)\\b(.*)$");
    private static final Pattern UPDATE_MENU = Pattern.compile(
        "(?is)^UPDATE\\s+(?:public\\.)?sys_menu\\s+SET\\s+(.*?)\\s+WHERE\\s+(.*)$");
    private static final Pattern DELETE_MENU = Pattern.compile(
        "(?is)^DELETE\\s+FROM\\s+(?:public\\.)?sys_menu\\s+WHERE\\s+(.+)$");
    private static final Pattern ENTRY_REMARK = Pattern.compile("入口菜单=(\\d+)");

    // ==================== 五条门禁（纯函数，baseline 与自检 fixtures 共用） ====================

    /** G1：同一父节点 order 唯一。 */
    static List<String> g1Violations(Map<Long, MenuRow> menus) {
        List<String> violations = new ArrayList<>();
        Map<String, List<MenuRow>> grouped = new TreeMap<>();
        for (MenuRow row : menus.values()) {
            grouped.computeIfAbsent(row.get("parent_id") + "|" + row.get("order_num"), k -> new ArrayList<>()).add(row);
        }
        for (Map.Entry<String, List<MenuRow>> e : grouped.entrySet()) {
            if (e.getValue().size() > 1) {
                String[] key = e.getKey().split("\\|", 2);
                String ids = e.getValue().stream()
                    .sorted(Comparator.comparingLong(MenuRow::id))
                    .map(r -> r.id() + ":" + r.get("menu_name"))
                    .collect(Collectors.joining(", "));
                violations.add("同一父节点 " + key[0] + " 下 order=" + key[1] + " 撞号：" + ids);
            }
        }
        return violations;
    }

    /** G2：不许有空目录（menu_type=M 必须至少有一个子项；隐藏目录也查）。 */
    static List<String> g2Violations(Map<Long, MenuRow> menus) {
        Map<Long, List<MenuRow>> children = childrenByParent(menus);
        List<String> violations = new ArrayList<>();
        menus.values().stream()
            .filter(r -> "M".equals(r.get("menu_type")))
            .sorted(Comparator.comparingLong(MenuRow::id))
            .forEach(r -> {
                if (children.getOrDefault(r.id(), List.of()).isEmpty()) {
                    violations.add("空目录 " + r.id() + " " + r.get("menu_name")
                        + "（parent=" + r.get("parent_id") + ", visible=" + r.get("visible") + "）");
                }
            });
        return violations;
    }

    /**
     * G3 + R2：同一父节点不许混类型（M 不能和 C/L 同父；L 仅与 C 同父允许；F 按钮行不参与导航类型判定），
     * 且库里每个 L 节点必须真的是文字分隔（无子项、path='#'、component/query_param 为 NULL、perms 空、
     * visible/status 正常、module_key='core'、icon='#'）。
     */
    static List<String> g3Violations(Map<Long, MenuRow> menus) {
        Map<Long, List<MenuRow>> children = childrenByParent(menus);
        List<String> violations = new ArrayList<>();
        for (Map.Entry<Long, List<MenuRow>> e : new TreeMap<>(children).entrySet()) {
            List<MenuRow> navChildren = e.getValue().stream()
                .filter(r -> Set.of("M", "C", "L").contains(r.get("menu_type")))
                .toList();
            Set<String> types = navChildren.stream().map(r -> r.get("menu_type"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
            if (types.contains("M") && types.size() > 1) {
                violations.add("同父节点 " + e.getKey() + " 混用类型 " + types + "："
                    + navChildren.stream().map(r -> r.id() + ":" + r.get("menu_type")).collect(Collectors.joining(", ")));
            }
            if (types.contains("L") && !(types.contains("C") && types.size() == 2)) {
                violations.add("L 文字分隔不满足「仅与 C 同父」：parent=" + e.getKey() + " 类型=" + types);
            }
        }
        for (MenuRow row : menus.values()) {
            if (!"L".equals(row.get("menu_type"))) {
                continue;
            }
            long id = row.id();
            List<MenuRow> childrenOfLabel = children.get(id);
            if (childrenOfLabel != null && !childrenOfLabel.isEmpty()) {
                violations.add("L 节点 " + id + " 不能有子项：" + childrenOfLabel.stream()
                    .map(r -> Long.toString(r.id())).collect(Collectors.joining(",")));
            }
            checkField(violations, row, "path", "#");
            checkField(violations, row, "component", null);
            checkField(violations, row, "query_param", null);
            checkField(violations, row, "perms", "");
            checkField(violations, row, "visible", "0");
            checkField(violations, row, "status", "0");
            checkField(violations, row, "module_key", "core");
            checkField(violations, row, "icon", "#");
        }
        return violations;
    }

    /** G4：可见页面（visible='0'、status='0' 的 C）从根可点深度 ≤ 2。 */
    static List<String> g4Violations(Map<Long, MenuRow> menus) {
        List<String> violations = new ArrayList<>();
        for (MenuRow page : menus.values()) {
            if (!"C".equals(page.get("menu_type")) || !"0".equals(page.get("visible")) || !"0".equals(page.get("status"))) {
                continue;
            }
            int depth = 1; // 页面本身
            long parentId = num(page.get("parent_id"));
            Set<Long> seen = new HashSet<>();
            while (parentId != 0 && seen.add(parentId)) {
                MenuRow parent = menus.get(parentId);
                if (parent == null) {
                    violations.add("可见页面 " + page.id() + " " + page.get("menu_name")
                        + " 的祖先 " + parentId + " 不存在");
                    break;
                }
                // 只有真正可点的目录加层；L 与历史 path='#' 分组标签不参与点击
                if ("M".equals(parent.get("menu_type")) && !"#".equals(parent.get("path"))) {
                    depth++;
                }
                parentId = num(parent.get("parent_id"));
            }
            if (depth > 2) {
                violations.add("可见页面 " + page.id() + " " + page.get("menu_name") + " 可点深度=" + depth + "（上限 2）");
            }
        }
        return violations;
    }

    /**
     * G5：每个隐藏 C 页面必须写明「从哪里进」（remark 含 {@code 入口菜单=<menu_id>}），
     * 且入口菜单必须存在、启用、可见、是可点的页面/目录且不是它自己；不在真隐藏清单里又没写入口即失败。
     */
    static List<String> g5Violations(Map<Long, MenuRow> menus, Set<Long> trueHidden) {
        List<String> violations = new ArrayList<>();
        Set<Long> hiddenPageIds = new LinkedHashSet<>();
        for (MenuRow page : menus.values()) {
            if (!"C".equals(page.get("menu_type")) || !"1".equals(page.get("visible"))) {
                continue;
            }
            hiddenPageIds.add(page.id());
            if (trueHidden.contains(page.id())) {
                continue;
            }
            String remark = page.get("remark") == null ? "" : page.get("remark");
            Matcher matcher = ENTRY_REMARK.matcher(remark);
            if (!matcher.find()) {
                violations.add("隐藏页面 " + page.id() + " " + page.get("menu_name") + " 没写入口（remark 缺 入口菜单=<id>）");
                continue;
            }
            long entryId = Long.parseLong(matcher.group(1));
            if (entryId == page.id()) {
                violations.add("隐藏页面 " + page.id() + " 的入口不能是自己");
                continue;
            }
            MenuRow entry = menus.get(entryId);
            if (entry == null) {
                violations.add("隐藏页面 " + page.id() + " 的入口菜单 " + entryId + " 不存在");
            } else if (!Set.of("C", "M").contains(entry.get("menu_type"))) {
                violations.add("隐藏页面 " + page.id() + " 的入口菜单 " + entryId + " 不是页面/目录");
            } else if (!"0".equals(entry.get("visible"))) {
                violations.add("隐藏页面 " + page.id() + " 的入口菜单 " + entryId + " 自己也隐藏了");
            } else if (!"0".equals(entry.get("status"))) {
                violations.add("隐藏页面 " + page.id() + " 的入口菜单 " + entryId + " 已停用");
            }
        }
        for (Long id : trueHidden) {
            if (!hiddenPageIds.contains(id)) {
                violations.add("真隐藏清单里的 " + id + " 已不是隐藏 C 页面（清单过期，删掉这一项）");
            }
        }
        return violations;
    }

    static List<Long> hiddenPageIds(Map<Long, MenuRow> menus) {
        return menus.values().stream()
            .filter(r -> "C".equals(r.get("menu_type")) && "1".equals(r.get("visible")))
            .map(MenuRow::id)
            .sorted()
            .toList();
    }

    // ==================== 基线最终状态与迁移同步 ====================

    @Test
    void g1_同一父节点order唯一() throws IOException {
        assertNoViolations("G1 同父节点 order 撞号", g1Violations(baselineMenus()));
    }

    @Test
    void g2_没有空目录_隐藏目录也查() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        assertFalse(menus.containsKey(LOG_DIR_ID), "108 日志管理是空隐藏目录，Q9-1 应删除");
        assertFalse(menus.containsKey(ENGINE_OPS_DIR_ID), "12018 引擎与运维是空隐藏目录，Q9-1 应删除");
        assertNoViolations("G2 空目录", g2Violations(menus));
    }

    @Test
    void g3_同一父节点不混类型且L节点必须是真文字分隔() throws IOException {
        assertNoViolations("G3 同父混类型 / L 节点契约", g3Violations(baselineMenus()));
    }

    @Test
    void g4_可见页面可点深度不超过2() throws IOException {
        assertNoViolations("G4 可见页面可点深度", g4Violations(baselineMenus()));
    }

    @Test
    void g5_隐藏页面必须写明入口且入口菜单存在() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        // 已检查的隐藏 C 页面全集（9 个）；新增/减少都要求同步更新本断言，避免漏验
        assertEquals(List.of(107L, 130L, 131L, 133L, 9068L, 9096L, 11900L, 11936L, 11997L),
            hiddenPageIds(menus), "隐藏 C 页面清单变了：请核对入口注释与真隐藏分类");
        assertNoViolations("G5 隐藏页面入口", g5Violations(menus, TRUE_HIDDEN_PAGES));
    }

    @Test
    void q3_系统设置入口菜单字段与权限载体正确() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        MenuRow row = menus.get(SETTINGS_MENU_ID);
        assertNotNull(row, "缺 12075 系统设置菜单");
        assertEquals("系统设置", row.get("menu_name"));
        assertEquals("1", row.get("parent_id"));
        assertEquals("1", row.get("order_num"), "Q9 直接挂系统段第一项，在后台管理 L(10) 之前");
        assertEquals("settings", row.get("path"), "动态路由会挂到 /system/settings，不能写成 agent/settings（会撞静态 /agent 路由）");
        assertEquals("smartdock/agent/SettingsGateway", row.get("component"));
        assertEquals("{\"scope\":\"tenant\"}", row.get("query_param"));
        assertEquals("1", row.get("is_frame"));
        assertEquals("0", row.get("is_cache"));
        assertEquals("C", row.get("menu_type"));
        assertEquals("0", row.get("visible"));
        assertEquals("0", row.get("status"));
        assertEquals("agentws:workspace:use", row.get("perms"));
        assertEquals("tool", row.get("icon"));
        assertEquals("core", row.get("module_key"));
        assertTrue(row.get("remark").contains("/agent/settings?scope=tenant"), "remark 要写清后台入口跳设置壳租户作用域");
        assertTrue(Files.isRegularFile(repoRoot().resolve("frontend/src/assets/icons/svg/tool.svg")),
            "菜单图标名必须是真实存在的 svg 资产：tool.svg");
    }

    @Test
    void q9_三个分组标题改为L_子页挂系统_我的消息移任务中心_风控三层压平() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();

        for (long groupId : List.of(GROUP_ADMIN_ID, GROUP_MONITOR_ID, GROUP_SUPPORT_ID)) {
            MenuRow group = menus.get(groupId);
            assertNotNull(group, "分组标题 " + groupId + " 应保留为 L 节点");
            assertEquals("L", group.get("menu_type"), "分组标题 " + groupId + " 必须真正是 L");
            assertEquals("1", group.get("parent_id"));
            assertEquals("0", group.get("visible"));
            assertEquals("0", group.get("status"));
            assertEquals("core", group.get("module_key"));
        }
        assertEquals(10, num(menus.get(GROUP_ADMIN_ID).get("order_num")));
        assertEquals(20, num(menus.get(GROUP_MONITOR_ID).get("order_num")));
        assertEquals(30, num(menus.get(GROUP_SUPPORT_ID).get("order_num")));

        // 三个组的所有旧子页都直接挂系统(1)，按 order 排在各自分组标题之后
        assertParentAndOrder(menus, "1", GROUP_ADMIN_PAGES, 11);
        assertParentAndOrder(menus, "1", GROUP_MONITOR_PAGES, 21);
        assertParentAndOrder(menus, "1", GROUP_SUPPORT_PAGES, 31);
        for (long pageId : concat(GROUP_ADMIN_PAGES, GROUP_MONITOR_PAGES, GROUP_SUPPORT_PAGES)) {
            assertEquals("1", menus.get(pageId).get("parent_id"), "页面 " + pageId + " 应直接挂系统(1)");
        }

        // 9020 我的消息移入任务中心 9000；子按钮 9115/11961 留在 9020 下
        MenuRow myNotice = menus.get(9020L);
        assertEquals("9000", myNotice.get("parent_id"));
        assertEquals("30", myNotice.get("order_num"));
        assertEquals("9020", menus.get(9115L).get("parent_id"));
        assertEquals("9020", menus.get(11961L).get("parent_id"));
        assertEquals(10, num(menus.get(9001L).get("order_num")));
        assertEquals(20, num(menus.get(9005L).get("order_num")));
        assertEquals(30, num(menus.get(9020L).get("order_num")));
        assertEquals(40, num(menus.get(11970L).get("order_num")));
        assertEquals(50, num(menus.get(9040L).get("order_num")));

        // 风控三层压平：11910 改 L 文字分隔，规则配置/白名单/内容机检直接挂 9080
        MenuRow riskLabel = menus.get(RISK_CONFIG_ID);
        assertEquals("L", riskLabel.get("menu_type"), "11910 风控配置转 L 以消除可见三层");
        assertEquals("9080", riskLabel.get("parent_id"));
        assertEquals(60, num(riskLabel.get("order_num")));
        assertParentAndOrder(menus, "9080", RISK_CONFIG_PAGES, 61);
        for (long pageId : RISK_CONFIG_PAGES) {
            assertEquals("9080", menus.get(pageId).get("parent_id"));
        }

        // 直接挂系统的隐藏页与新入口都在 1..9 段，和 10/20/30 分组不撞号
        assertEquals(1, num(menus.get(SETTINGS_MENU_ID).get("order_num")));
        assertEquals("1", menus.get(12075L).get("parent_id"));
    }

    @Test
    void q3_q9_基线最终状态与迁移脚本严格同步() throws IOException {
        String baselineRef = read("backend/script/sql/baseline/02_reference.sql");
        String baselineAnalytics = read("backend/script/sql/baseline/07_analytics.sql");
        assertTrue(baselineRef.contains(MARK_START), "基线 02 缺 Q3/Q9 标记开始");
        assertTrue(baselineRef.contains(MARK_END), "基线 02 缺 Q3/Q9 标记结束");

        Map<Long, MenuRow> baseline = loadMenus(baselineRef, baselineAnalytics);
        Map<Long, MenuRow> migrated = loadMenus(stripMarkedBlock(baselineRef), baselineAnalytics);
        assertFalse(migrated.containsKey(SETTINGS_MENU_ID), "去掉 Q3/Q9 块后的基线不应已有 12075");
        assertTrue(migrated.containsKey(LOG_DIR_ID) && migrated.containsKey(ENGINE_OPS_DIR_ID),
            "迁移前状态应仍含 108/12018");

        applySql(read("backend/script/sql/migration/" + Q3_MIGRATION), migrated);
        applySql(read("backend/script/sql/migration/" + Q9_MIGRATION), migrated);

        assertEquals(new LinkedHashSet<>(baseline.keySet()), new LinkedHashSet<>(migrated.keySet()),
            "基线与迁移后的菜单 ID 集合不一致");
        for (Map.Entry<Long, MenuRow> e : baseline.entrySet()) {
            long id = e.getKey();
            MenuRow act = migrated.get(id);
            for (String field : COMPARE_FIELDS) {
                assertEquals(e.getValue().get(field), act.get(field),
                    "菜单 " + id + "（" + e.getValue().get("menu_name") + "）字段 " + field + " 基线与迁移不一致");
            }
        }
    }

    @Test
    void q3_q9_基线与迁移的角色授权同步() throws IOException {
        String baselineGrants = read("backend/script/sql/baseline/04_role_menu.sql");
        String baselineRef = read("backend/script/sql/baseline/02_reference.sql");
        String q3 = read("backend/script/sql/migration/" + Q3_MIGRATION);
        String q9 = read("backend/script/sql/migration/" + Q9_MIGRATION);

        for (String sql : List.of(baselineGrants, q3)) {
            assertTrue(normalized(sql).contains("SELECT 1, 12060"), "超管角色(1)要有 12060 行（缺则 12075 授不到角色 1）");
            assertHasGrantFromMenu(sql, SETTINGS_MENU_ID, "12060");
            assertTrue(normalized(sql).contains("SELECT DISTINCT rm.role_id, 1 FROM public.sys_role_menu rm WHERE rm.menu_id = 12075"),
                "授了 12075 的角色必须补父节点 1");
            assertTrue(sql.contains("'platform_admin'"), "Q3 授权要同步到平台管理员角色(8)");
        }
        assertTrue(baselineRef.contains("DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018)"),
            "基线 02 末尾要清掉 108/12018 的角色绑定（04 末尾还会再清一次）");

        for (String sql : List.of(baselineGrants, q9)) {
            assertTrue(normalized(sql).contains("DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018)"),
                "要删除 108/12018 的 sys_role_menu 行");
            assertHasGrantFromMenu(sql, 9000L, "9020");
            assertHasGrantFromMenu(sql, GROUP_ADMIN_ID, GROUP_ADMIN_PAGES);
            assertHasGrantFromMenu(sql, GROUP_MONITOR_ID, GROUP_MONITOR_PAGES);
            assertHasGrantFromMenu(sql, GROUP_SUPPORT_ID, GROUP_SUPPORT_PAGES);
            assertHasGrantFromMenu(sql, RISK_CONFIG_ID, RISK_CONFIG_PAGES);
            assertHasGrantFromMenu(sql, RISK_DIR_ID, RISK_CONFIG_PAGES);
            assertTrue(sql.contains("'platform_admin'"), "Q9 授权也要同步到平台管理员角色(8)");
            assertTrue(normalized(sql).contains("SELECT DISTINCT rm.role_id, 1 FROM public.sys_role_menu rm WHERE rm.menu_id IN ("),
                "持有系统下分组/页面/新入口的角色必须补父节点 1");
        }
    }

    @Test
    void q9_超管菜单查询也必须包含文字分隔L() throws IOException {
        String mapper = read("backend/ruoyi-modules/ruoyi-system/src/main/java/org/dromara/system/mapper/SysMenuMapper.java");
        String selectAll = mapper.substring(mapper.indexOf("selectMenuTreeAll()"), mapper.indexOf("selectMenuListByRoleId"));
        assertTrue(selectAll.contains("SystemConstants.TYPE_LABEL"),
            "超管走 selectMenuTreeAll：漏掉 L 会让后台管理/运行监控/支持与反馈三个分组标题在侧栏消失");
    }

    @Test
    void 门禁自检_每一条都能在坏数据上变红() {
        // G1：同父两个页面同 order
        Map<Long, MenuRow> g1Bad = new LinkedHashMap<>();
        g1Bad.put(1L, menuRow(1, 0, 1, "M", "0", "system", "", null, "#", "system"));
        g1Bad.put(100L, menuRow(100, 1, 1, "C", "0", "user", "system/user/index", "system:user:list", "user", "用户管理"));
        g1Bad.put(101L, menuRow(101, 1, 1, "C", "0", "role", "system/role/index", "system:role:list", "peoples", "角色管理"));
        assertFalse(g1Violations(g1Bad).isEmpty(), "G1 撞号必须能红");

        // G2：M 目录无子项（隐藏目录也查）
        Map<Long, MenuRow> g2Bad = new LinkedHashMap<>();
        g2Bad.put(108L, menuRow(108, 1, 9, "M", "1", "log", null, "", "log", "日志管理"));
        assertFalse(g2Violations(g2Bad).isEmpty(), "G2 空目录必须能红");

        // G3：同父混 M 与 C；以及 L 节点字段不是真文字分隔
        Map<Long, MenuRow> g3Bad = new LinkedHashMap<>();
        g3Bad.put(1L, menuRow(1, 0, 1, "M", "0", "system", null, "", "#", "系统"));
        g3Bad.put(2L, menuRow(2, 1, 10, "M", "0", "monitor", null, "", "#", "运行监控"));
        g3Bad.put(100L, menuRow(100, 1, 11, "C", "0", "user", "system/user/index", "system:user:list", "user", "用户管理"));
        assertFalse(g3Violations(g3Bad).isEmpty(), "G3 同父混类型必须能红");
        Map<Long, MenuRow> g3BadLabel = new LinkedHashMap<>();
        g3BadLabel.put(1L, menuRow(1, 0, 1, "M", "0", "system", null, "", "#", "系统"));
        g3BadLabel.put(200L, menuRow(200, 1, 10, "L", "0", "not-hash", null, "", "#", "假分隔"));
        g3BadLabel.put(100L, menuRow(100, 1, 11, "C", "0", "user", "system/user/index", "system:user:list", "user", "用户管理"));
        assertFalse(g3Violations(g3BadLabel).isEmpty(), "G3 假 L（path 不是 #）必须能红");

        // G4：三层可点（M dir -> M dir -> 可见页面）
        Map<Long, MenuRow> g4Bad = new LinkedHashMap<>();
        g4Bad.put(9080L, menuRow(9080, 0, 50, "M", "0", "risk", null, "", "#", "风控中心"));
        g4Bad.put(11910L, menuRow(11910, 9080, 4, "M", "0", "config", null, "", "gear", "风控配置"));
        g4Bad.put(9082L, menuRow(9082, 11910, 1, "C", "0", "rules", "smartdock/risk/rules", "smartdock:risk:config", "tool", "规则配置"));
        assertFalse(g4Violations(g4Bad).isEmpty(), "G4 三层可点页面必须能红");

        // G5：隐藏页缺入口 / 入口菜单不存在 / 入口自身隐藏；写了真实入口才通过
        Map<Long, MenuRow> g5Bad = new LinkedHashMap<>();
        g5Bad.put(500L, menuRow(500, 1, 21, "C", "0", "operlog", "system/operlog/index", "monitor:operlog:list", "list", "操作日志"));
        g5Bad.put(100L, menuRow(100, 1, 2, "C", "1", "notice", "system/notice/index", "system:notice:list", "message", "通知公告菜单"));
        assertFalse(g5Violations(g5Bad, Set.of()).isEmpty(), "G5 隐藏页缺入口必须能红");
        g5Bad.get(100L).put("remark", "通知公告菜单；入口菜单=999");
        assertFalse(g5Violations(g5Bad, Set.of()).isEmpty(), "G5 入口菜单不存在必须能红");
        g5Bad.get(100L).put("remark", "通知公告菜单；入口菜单=500");
        g5Bad.get(500L).put("visible", "1");
        assertFalse(g5Violations(g5Bad, Set.of()).isEmpty(), "G5 入口菜单自身隐藏必须能红");
        g5Bad.get(500L).put("visible", "0");
        assertTrue(g5Violations(g5Bad, Set.of()).isEmpty(), "写了真实入口后 G5 应通过");
        assertTrue(g5Violations(g5Bad, Set.of(999L)).size() > 0, "真隐藏清单过期也必须能红");
    }

    // ==================== 小型 SQL 解释器（只处理 sys_menu 的 INSERT/UPDATE/DELETE） ====================

    private static Map<Long, MenuRow> baselineMenus() throws IOException {
        return loadMenus(
            read("backend/script/sql/baseline/02_reference.sql"),
            read("backend/script/sql/baseline/07_analytics.sql"));
    }

    private static Map<Long, MenuRow> loadMenus(String... sqlTexts) {
        Map<Long, MenuRow> menus = new LinkedHashMap<>();
        for (String sql : sqlTexts) {
            applySql(sql, menus);
        }
        return menus;
    }

    private static String stripMarkedBlock(String sql) {
        int start = sql.indexOf(MARK_START);
        int end = sql.indexOf(MARK_END, start);
        assertTrue(start >= 0 && end >= 0, "找不到 Q3/Q9 菜单块标记");
        int lineEnd = sql.indexOf('\n', end);
        return sql.substring(0, start) + sql.substring(lineEnd < 0 ? sql.length() : lineEnd + 1);
    }

    private static void applySql(String sql, Map<Long, MenuRow> menus) {
        for (String raw : splitStatements(sql)) {
            String stmt = raw.trim();
            if (stmt.isEmpty()) {
                continue;
            }
            if (stmt.matches("(?is)^INSERT\\s+INTO\\s+(?:public\\.)?sys_menu\\b.*")) {
                applyInsert(stmt, menus);
            } else if (stmt.matches("(?is)^UPDATE\\s+(?:public\\.)?sys_menu\\b.*")) {
                applyUpdate(stmt, menus);
            } else if (stmt.matches("(?is)^DELETE\\s+FROM\\s+(?:public\\.)?sys_menu\\b.*")) {
                applyDelete(stmt, menus);
            }
            // 其余表（sys_role_menu / sys_tenant_package 等）不在本解释器的菜单状态范围内
        }
    }

    private static void applyInsert(String stmt, Map<Long, MenuRow> menus) {
        Matcher m = INSERT_MENU.matcher(stmt);
        assertTrue(m.matches(), "无法解析 sys_menu INSERT：" + abbreviate(stmt));
        List<String> cols = splitTopLevel(m.group(1), ',').stream().map(String::trim).toList();
        List<List<String>> tuples;
        boolean hasConflict = false;
        if ("VALUES".equalsIgnoreCase(m.group(2))) {
            String rest = m.group(3);
            int conflictAt = findKeywordOutsideQuotes(rest, "ON CONFLICT");
            hasConflict = conflictAt >= 0;
            if (hasConflict) {
                rest = rest.substring(0, conflictAt);
            }
            tuples = parseTuples(rest);
        } else {
            String rest = m.group(3);
            int whereAt = findKeywordOutsideQuotes(rest, "WHERE");
            if (whereAt >= 0) {
                rest = rest.substring(0, whereAt);
            }
            List<String> fields = splitTopLevel(rest.trim(), ',');
            tuples = List.of(fields);
        }
        for (List<String> tuple : tuples) {
            assertEquals(cols.size(), tuple.size(), "sys_menu INSERT 列数与值数不一致：" + abbreviate(stmt));
            Map<String, String> values = new LinkedHashMap<>();
            for (int i = 0; i < cols.size(); i++) {
                values.put(cols.get(i), literal(tuple.get(i)));
            }
            long id = Long.parseLong(values.get("menu_id"));
            MenuRow existing = menus.get(id);
            if (existing != null) {
                // ON CONFLICT DO UPDATE：按插入列覆盖（INSERT 里没写的列保留旧值）
                if (hasConflict) {
                    values.forEach(existing::put);
                } else {
                    // 基线里普通 INSERT 出现重复 ID 说明数据写错了：直接覆盖便于定位，但记录 ID 仍能暴露
                    MenuRow row = new MenuRow();
                    row.values.putAll(MENU_DEFAULTS);
                    values.forEach(row::put);
                    menus.put(id, row);
                }
            } else {
                MenuRow row = new MenuRow();
                row.values.putAll(MENU_DEFAULTS);
                values.forEach(row::put);
                menus.put(id, row);
            }
        }
    }

    private static void applyUpdate(String stmt, Map<Long, MenuRow> menus) {
        Matcher m = UPDATE_MENU.matcher(stmt);
        assertTrue(m.matches(), "无法解析 sys_menu UPDATE：" + abbreviate(stmt));
        Map<String, String> set = new LinkedHashMap<>();
        for (String assignment : splitTopLevel(m.group(1), ',')) {
            int eq = assignment.indexOf('=');
            assertTrue(eq > 0, "无法解析 UPDATE 赋值：" + assignment);
            String col = assignment.substring(0, eq).trim();
            set.put(col, literal(assignment.substring(eq + 1)));
        }
        List<Long> targets = matchingIds(m.group(2), menus);
        for (Long id : targets) {
            menus.get(id).values.putAll(set);
        }
    }

    private static void applyDelete(String stmt, Map<Long, MenuRow> menus) {
        Matcher m = DELETE_MENU.matcher(stmt);
        assertTrue(m.matches(), "无法解析 sys_menu DELETE：" + abbreviate(stmt));
        matchingIds(m.group(1), menus).forEach(menus::remove);
    }

    private static List<Long> matchingIds(String whereRaw, Map<Long, MenuRow> menus) {
        String where = whereRaw.trim();
        Matcher m = Pattern.compile("(?is)^menu_id\\s*=\\s*(\\d+)$").matcher(where);
        if (m.matches()) {
            long id = Long.parseLong(m.group(1));
            return menus.containsKey(id) ? List.of(id) : List.of();
        }
        m = Pattern.compile("(?is)^menu_id\\s+IN\\s*\\(([^)]*)\\)$").matcher(where);
        if (m.matches()) {
            return parseIdList(m.group(1)).stream().filter(menus::containsKey).toList();
        }
        m = Pattern.compile("(?is)^parent_id\\s*=\\s*(\\d+)$").matcher(where);
        if (m.matches()) {
            String parent = String.valueOf(Long.parseLong(m.group(1)));
            return menus.values().stream()
                .filter(r -> parent.equals(r.get("parent_id")))
                .map(MenuRow::id)
                .toList();
        }
        m = Pattern.compile("(?is)^parent_id\\s+IN\\s*\\(([^)]*)\\)$").matcher(where);
        if (m.matches()) {
            Set<String> parents = parseIdList(m.group(1)).stream().map(String::valueOf).collect(Collectors.toSet());
            return menus.values().stream()
                .filter(r -> parents.contains(r.get("parent_id")))
                .map(MenuRow::id)
                .toList();
        }
        throw new IllegalStateException("不支持的 sys_menu WHERE：" + where);
    }

    private static List<Long> parseIdList(String s) {
        List<Long> ids = new ArrayList<>();
        for (String part : s.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) {
                ids.add(Long.parseLong(t));
            }
        }
        return ids;
    }

    private static List<String> splitStatements(String sql) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inStr = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (!inStr && c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                while (i < sql.length() && sql.charAt(i) != '\n') {
                    i++;
                }
                cur.append(' ');
                continue;
            }
            if (!inStr && c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? sql.length() : end + 1;
                cur.append(' ');
                continue;
            }
            if (c == '\'') {
                if (inStr && i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    cur.append("''");
                    i++;
                    continue;
                }
                inStr = !inStr;
                cur.append(c);
                continue;
            }
            if (!inStr && c == ';') {
                if (!cur.toString().trim().isEmpty()) {
                    out.add(cur.toString());
                }
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        if (!cur.toString().trim().isEmpty()) {
            out.add(cur.toString());
        }
        return out;
    }

    private static List<List<String>> parseTuples(String s) {
        List<List<String>> tuples = new ArrayList<>();
        List<String> cur = null;
        StringBuilder field = new StringBuilder();
        int depth = 0;
        boolean inStr = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        field.append("''");
                        i++;
                    } else {
                        inStr = false;
                        field.append(c);
                    }
                } else {
                    field.append(c);
                }
                continue;
            }
            if (c == '\'') {
                inStr = true;
                field.append(c);
                continue;
            }
            if (c == '(') {
                depth++;
                if (depth == 1) {
                    cur = new ArrayList<>();
                    field.setLength(0);
                } else {
                    field.append(c);
                }
                continue;
            }
            if (c == ')') {
                depth--;
                if (depth == 0) {
                    if (cur != null) {
                        cur.add(field.toString());
                        tuples.add(cur);
                        cur = null;
                        field.setLength(0);
                    }
                } else {
                    field.append(c);
                }
                continue;
            }
            if (c == ',' && depth == 1) {
                if (cur != null) {
                    cur.add(field.toString());
                    field.setLength(0);
                }
                continue;
            }
            if (depth >= 1) {
                field.append(c);
            }
        }
        return tuples;
    }

    private static List<String> splitTopLevel(String s, char separator) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inStr = false;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        cur.append("''");
                        i++;
                    } else {
                        inStr = false;
                        cur.append(c);
                    }
                } else {
                    cur.append(c);
                }
                continue;
            }
            if (c == '\'') {
                inStr = true;
                cur.append(c);
                continue;
            }
            if (c == '(') {
                depth++;
                cur.append(c);
                continue;
            }
            if (c == ')') {
                depth--;
                cur.append(c);
                continue;
            }
            if (c == separator && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    private static int findKeywordOutsideQuotes(String s, String keyword) {
        boolean inStr = false;
        for (int i = 0; i <= s.length() - keyword.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                if (inStr && i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    inStr = !inStr;
                }
                continue;
            }
            if (!inStr && s.regionMatches(true, i, keyword, 0, keyword.length())) {
                boolean leftOk = i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1));
                int after = i + keyword.length();
                boolean rightOk = after >= s.length() || !Character.isLetterOrDigit(s.charAt(after));
                if (leftOk && rightOk) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String literal(String raw) {
        String v = raw.trim();
        if (v.equalsIgnoreCase("NULL")) {
            return null;
        }
        if (v.equalsIgnoreCase("CURRENT_TIMESTAMP") || v.equalsIgnoreCase("now()")) {
            return "NOW";
        }
        if (v.length() >= 2 && v.startsWith("'") && v.endsWith("'")) {
            return v.substring(1, v.length() - 1).replace("''", "'");
        }
        if (v.matches("-?\\d+")) {
            return Long.toString(Long.parseLong(v));
        }
        return v;
    }

    // ==================== 断言辅助 ====================

    private static void assertParentAndOrder(Map<Long, MenuRow> menus, String parentId, List<Long> ids, int startOrder) {
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            MenuRow row = menus.get(id);
            assertNotNull(row, "菜单 " + id + " 不存在");
            assertEquals(parentId, row.get("parent_id"), "菜单 " + id + " 父级应为 " + parentId);
            assertEquals(String.valueOf(startOrder + i), row.get("order_num"),
                "菜单 " + id + " " + row.get("menu_name") + " 的 order 应为 " + (startOrder + i));
        }
    }

    private static void assertHasGrantFromMenu(String sql, long grantedMenuId, String sourceMenuId) {
        Pattern p = Pattern.compile(
            "(?is)INSERT\\s+INTO\\s+(?:public\\.)?sys_role_menu\\s*\\(role_id\\s*,\\s*menu_id\\)\\s*"
                + "SELECT\\s+(?:DISTINCT\\s+)?rm\\.role_id\\s*,\\s*" + grantedMenuId
                + "\\s+FROM\\s+(?:public\\.)?sys_role_menu\\s+rm\\s+WHERE\\s+rm\\.menu_id\\s*=\\s*" + sourceMenuId + "\\b");
        assertTrue(p.matcher(sql).find(), "缺授权派生：持有菜单 " + sourceMenuId + " 的角色应补授 " + grantedMenuId);
    }

    private static void assertHasGrantFromMenu(String sql, long grantedMenuId, List<Long> sourceMenuIds) {
        Pattern p = Pattern.compile(
            "(?is)INSERT\\s+INTO\\s+(?:public\\.)?sys_role_menu\\s*\\(role_id\\s*,\\s*menu_id\\)\\s*"
                + "SELECT\\s+(?:DISTINCT\\s+)?rm\\.role_id\\s*,\\s*" + grantedMenuId
                + "\\s+FROM\\s+(?:public\\.)?sys_role_menu\\s+rm\\s+WHERE\\s+rm\\.menu_id\\s+IN\\s*\\(([^)]*)\\)");
        Matcher m = p.matcher(sql);
        while (m.find()) {
            Set<String> ids = Pattern.compile("\\d+").matcher(m.group(1)).results()
                .map(r -> r.group()).collect(Collectors.toSet());
            if (sourceMenuIds.stream().allMatch(id -> ids.contains(String.valueOf(id)))) {
                return;
            }
        }
        throw new AssertionError("缺授权派生：持有菜单 " + sourceMenuIds + " 中任一页面的角色应补授 " + grantedMenuId);
    }

    private static void checkField(List<String> violations, MenuRow row, String field, String expected) {
        String actual = row.get(field);
        if (expected == null ? actual != null : !expected.equals(actual)) {
            violations.add("L 节点 " + row.id() + " 的 " + field + "=" + actual + "（应为 " + expected + "）");
        }
    }

    private static Map<Long, List<MenuRow>> childrenByParent(Map<Long, MenuRow> menus) {
        Map<Long, List<MenuRow>> children = new HashMap<>();
        for (MenuRow row : menus.values()) {
            children.computeIfAbsent(num(row.get("parent_id")), k -> new ArrayList<>()).add(row);
        }
        return children;
    }

    private static void assertNoViolations(String title, List<String> violations) {
        assertEquals(List.of(), violations, title + " 命中 " + violations.size() + " 条：\n" + String.join("\n", violations));
    }

    private static long num(String v) {
        return Long.parseLong(v == null || v.isBlank() ? "0" : v);
    }

    private static List<Long> concat(List<Long> a, List<Long> b, List<Long> c) {
        List<Long> out = new ArrayList<>(a);
        out.addAll(b);
        out.addAll(c);
        return out;
    }

    private static String normalized(String sql) {
        return sql.replaceAll("\\s+", " ");
    }

    private static String abbreviate(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() <= 180 ? t : t.substring(0, 180) + "…";
    }

    private static MenuRow menuRow(long id, long parentId, int order, String type, String visible,
                                   String path, String component, String perms, String icon, String name) {
        MenuRow row = new MenuRow();
        row.values.putAll(MENU_DEFAULTS);
        row.put("menu_id", Long.toString(id));
        row.put("menu_name", name);
        row.put("parent_id", Long.toString(parentId));
        row.put("order_num", Integer.toString(order));
        row.put("path", path);
        row.put("component", component);
        row.put("query_param", null);
        row.put("menu_type", type);
        row.put("visible", visible);
        row.put("status", "0");
        row.put("perms", perms);
        row.put("icon", icon);
        row.put("module_key", "core");
        row.put("remark", name + "菜单");
        return row;
    }

    private static String read(String relative) throws IOException {
        Path file = repoRoot().resolve(relative);
        assertTrue(Files.isRegularFile(file), "找不到 " + file);
        return Files.readString(file, StandardCharsets.UTF_8);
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

    /** 一行 sys_menu 数据（测试内轻量模型；值统一为规范化字符串，NULL 用 null）。 */
    static final class MenuRow {
        final Map<String, String> values = new HashMap<>();

        long id() {
            return Long.parseLong(values.get("menu_id"));
        }

        String get(String key) {
            return values.get(key);
        }

        void put(String key, String value) {
            values.put(key, value);
        }
    }
}
