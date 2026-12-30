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
import java.util.Locale;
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
 * '0' 才是显示；按钮 F 与目录 M 不算页面，不纳入 G5 的 C 口径）。2026-12-26 菜单重排后共 11 个隐藏 C 页面：
 * 107 / 12075 / 11920 / 12081 / 9068 / 9096 / 130 / 131 / 133 / 11936 / 11997，全部在 remark 写了真实入口菜单
 * （{@code 入口菜单=<menu_id>}，门禁校验该入口菜单存在、可见、启用且为可点页面/目录）；不再有真隐藏页，
 * {@link #TRUE_HIDDEN_PAGES} 为空——新增隐藏页必须显式归类，漏写入口即红。</p>
 *
 * <p><b>R2/G3 的 F 口径：</b>菜单类型 F 是权限按钮行（不生成路由、不进侧栏），G3 只对导航节点 M/C/L 判混排，
 * 不与 F 混算。2026-12-26 起系统(1) 下三个分组、2026-12-30 起平台运营(6) 下「高级设置」12084 均为
 * M/path='#'/component='ParentView'/visible='0' 可折叠容器；G3 允许这类容器 M 与 C 页面同父，
 * 但非容器 M（path 不是 #）与 C/L 混排、以及容器 M 与 L 混排仍拦截。</p>
 *
 * <p><b>G4 深度口径：</b>可点层级 = 从页面向上数「可点的导航节点」：页面本身算 1 层；
 * M 目录且 {@code path != '#'} 算 1 层；文字分隔 L、以及 {@code path='#'} 的折叠容器（前端渲染成可展开分组、
 * 不参与路径拼接）不计层。例：平台运营(6, path=tenant) → 租户管理(121) 计 2 层；
 * 风控中心(9080, path=risk) → 规则配置(9082) 计 2 层。</p>
 *
 * <p><b>变异/自检：</b>测试底部 {@code 门禁自检_每一条都能在坏数据上变红} 给每条门禁喂了最小坏数据，
 * 确保五条断言不是永远成功的空断言；另对 G5 喂了「缺入口 / 入口菜单不存在 / 入口菜单隐藏」三类坏数据。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SysMenuStructureTest {

    private static final long SYSTEM_MENU_ID = 1L;
    private static final long PLATFORM_OPS_ID = 6L;
    private static final long AI_ASSISTANT_ID = 11930L;
    private static final long TASK_CENTER_MENU_ID = 9000L;
    private static final long SETTINGS_MENU_ID = 12075L;
    private static final long GROUP_ADMIN_ID = 12070L;
    private static final long GROUP_MONITOR_ID = 2L;
    private static final long GROUP_SUPPORT_ID = 9180L;
    private static final long RISK_DIR_ID = 9080L;
    private static final long RISK_CONFIG_ID = 11910L;
    private static final long LOG_DIR_ID = 108L;
    private static final long ENGINE_OPS_DIR_ID = 12018L;
    private static final long MEMORY_MENU_ID = 11928L;
    private static final long ADVANCED_SETTINGS_MENU_ID = 12084L;
    private static final long PRICING_CENTER_MENU_ID = 12085L;
    private static final long PRICING_MANAGE_MENU_ID = 12086L;

    private static final String Q3_MIGRATION = "20261216_q3_system_settings_menu.sql";
    private static final String Q9_MIGRATION = "20261216_q9_menu_rules.sql";
    private static final String NEW_MIGRATION = "20261226_admin_menu_refactor.sql";
    private static final String NAMES_ICONS_MIGRATION = "20261227_menu_names_icons.sql";
    private static final String MARK_START = "-- ==== Q3_Q9_MENU_START";
    private static final String MARK_END = "-- ==== Q3_Q9_MENU_END ====";
    private static final String NEW_MARK_START = "-- ==== 20261226_ADMIN_MENU_START";
    private static final String NEW_MARK_END = "-- ==== 20261226_ADMIN_MENU_END ====";
    private static final String NAMES_ICONS_MARK_START = "-- ==== 20261227_MENU_NAMES_ICONS_START";
    private static final String NAMES_ICONS_MARK_END = "-- ==== 20261227_MENU_NAMES_ICONS_END ====";
    private static final String MEMORY_MIGRATION = "20261228_memory_menu_split.sql";
    private static final String MEMORY_MARK_START = "-- ==== 20261228_MEMORY_MENU_START";
    private static final String MEMORY_MARK_END = "-- ==== 20261228_MEMORY_MENU_END ====";
    private static final String MEMORY_ROLE_MARK_START = "-- ==== 20261228_MEMORY_ROLE_MENU_START";
    private static final String MEMORY_ROLE_MARK_END = "-- ==== 20261228_MEMORY_ROLE_MENU_END ====";
    private static final String PRICING_CENTER_MIGRATION = "20261230_pricing_center.sql";
    private static final String PRICING_MENU_MARK_START = "-- ==== 20261230_PRICING_CENTER_MENU_START";
    private static final String PRICING_MENU_MARK_END = "-- ==== 20261230_PRICING_CENTER_MENU_END ====";
    private static final String PRICING_ROLE_MARK_START = "-- ==== 20261230_PRICING_CENTER_ROLE_MENU_START";
    private static final String PRICING_ROLE_MARK_END = "-- ==== 20261230_PRICING_CENTER_ROLE_MENU_END ====";

    /** 平台运营(6) 直属的 7 个可见页（10..70）；9060/9069 收进 12084 高级设置分组，9068/9096 隐藏 */
    private static final List<Long> PLATFORM_OPS_PAGES =
        List.of(121L, 122L, 12074L, 12085L, 11940L, 9066L, 9067L);
    private static final List<Long> PLATFORM_OPS_SETTINGS_PAGES = List.of(9060L, 9069L);
    /** 平台运营(6) 可见后代页共 9 个：直属 7 页 + 高级设置分组下 2 页 */
    private static final List<Long> PLATFORM_OPS_VISIBLE_PAGES =
        List.of(121L, 122L, 12074L, 12085L, 11940L, 9066L, 9067L, 9060L, 9069L);
    private static final List<Long> GROUP_ADMIN_PAGES =
        List.of(100L, 101L, 102L, 103L, 104L, 105L, 106L, 118L, 123L);
    private static final List<Long> GROUP_MONITOR_PAGES =
        List.of(500L, 501L, 109L, 12010L, 113L, 117L, 12001L, 120L);
    private static final List<Long> GROUP_SUPPORT_PAGES = List.of(9150L, 9160L, 9170L);
    private static final List<Long> RISK_CONFIG_PAGES = List.of(9082L, 9086L, 11911L);
    private static final List<Long> RISK_VISIBLE_PAGES =
        List.of(9081L, 9085L, 9007L, 9091L, 11900L, 9082L, 9086L, 11911L);
    private static final List<Long> AI_VISIBLE_PAGES = List.of(11928L, 12063L, 11927L);
    private static final List<Long> AI_HIDDEN_PAGES = List.of(11920L, 11997L, 11936L, 12081L);
    /** 成员侧栏（前端 memberNav 过滤后）仍只显示这 6 页；旧路由授权保留供旧地址直达 */
    private static final List<Long> MEMBER_SIDEBAR_PAGES =
        List.of(9005L, 9020L, 9040L, 9150L, 9160L, 9066L);

    /**
     * 真隐藏页面：当前没有界面入口且保留旧直链可达。2026-12-26 菜单重排后 107 已补入口菜单=9150
     * （公告页），所有隐藏 C 页面都写明了真实入口，因此本清单为空。
     */
    private static final Set<Long> TRUE_HIDDEN_PAGES = Set.of();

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
     * G3 + R2：同一父节点不许混导航类型；例外是可折叠容器 M 与 C 页面同父——
     * 可折叠容器 = menu_type='M' 且 path='#'、component='ParentView'、visible='0'
     * （2026-12-26 系统(1) 三组、2026-12-30 平台运营(6)「高级设置」12084）。
     * 非容器 M（path 非 '#'）与 C/L 混排仍红；容器 M 与 L 混排仍红（L 只能与 C 同父）。
     * L 仅与 C 同父允许，且库里每个 L 节点必须真的是文字分隔（无子项、path='#'、component/query_param 为 NULL、
     * perms 空、visible/status 正常、module_key='core'、icon='#'）。F 按钮行不参与导航类型判定。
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
                boolean containerMWithC = navChildren.stream()
                    .filter(r -> "M".equals(r.get("menu_type")))
                    .allMatch(SysMenuStructureTest::isCollapsibleContainer)
                    && navChildren.stream()
                    .filter(r -> !"M".equals(r.get("menu_type")))
                    .allMatch(r -> "C".equals(r.get("menu_type")));
                if (!containerMWithC) {
                    violations.add("同父节点 " + e.getKey() + " 混用类型 " + types + "："
                        + navChildren.stream().map(r -> r.id() + ":" + r.get("menu_type") + ":" + r.get("visible"))
                        .collect(Collectors.joining(", ")));
                }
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
        // 已检查的隐藏 C 页面全集（11 个）；新增/减少都要求同步更新本断言，避免漏验
        assertEquals(List.of(107L, 130L, 131L, 133L, 9068L, 9096L, 11920L, 11936L, 11997L, 12075L, 12081L),
            hiddenPageIds(menus), "隐藏 C 页面清单变了：请核对入口注释与真隐藏分类");
        Map<Long, Long> expectedEntry = Map.ofEntries(
            Map.entry(107L, 9150L), Map.entry(130L, 101L), Map.entry(131L, 100L), Map.entry(133L, 118L),
            Map.entry(9068L, 9067L), Map.entry(9096L, 9067L), Map.entry(11920L, 11930L),
            Map.entry(11936L, 12063L), Map.entry(11997L, 11927L), Map.entry(12075L, 1L),
            Map.entry(12081L, 11930L));
        expectedEntry.forEach((hiddenId, entryId) -> {
            Matcher m = ENTRY_REMARK.matcher(menus.get(hiddenId).get("remark"));
            assertTrue(m.find(), "隐藏页面 " + hiddenId + " 的 remark 应写明入口菜单");
            assertEquals(entryId, Long.valueOf(m.group(1)), "隐藏页面 " + hiddenId + " 的入口菜单 id");
        });
        assertNoViolations("G5 隐藏页面入口", g5Violations(menus, TRUE_HIDDEN_PAGES));
    }

    @Test
    void q3_部署形态入口菜单字段与权限载体正确() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        MenuRow row = menus.get(SETTINGS_MENU_ID);
        assertNotNull(row, "缺 12075 部署形态菜单");
        assertEquals("部署形态", row.get("menu_name"));
        assertEquals("1", row.get("parent_id"));
        assertEquals("1", row.get("order_num"), "隐藏直达页直接挂系统(1)，排在后台管理 M(10) 之前");
        assertEquals("settings", row.get("path"), "动态路由会挂到 /system/settings，不能写成 agent/settings（会撞静态 /agent 路由）");
        assertEquals("smartdock/agent/SettingsGateway", row.get("component"));
        assertEquals("{\"scope\":\"tenant\"}", row.get("query_param"));
        assertEquals("1", row.get("is_frame"));
        assertEquals("0", row.get("is_cache"));
        assertEquals("C", row.get("menu_type"));
        assertEquals("1", row.get("visible"), "2026-12-26 起转隐藏（入口在头像菜单）");
        assertEquals("0", row.get("status"));
        assertEquals("agentws:workspace:use", row.get("perms"));
        assertEquals("tool", row.get("icon"));
        assertEquals("core", row.get("module_key"));
        assertTrue(row.get("remark").contains("入口菜单=1"), "remark 要写明入口菜单=1");
        assertTrue(row.get("remark").contains("头像菜单→部署形态"), "remark 要写清头像菜单入口");
        assertTrue(row.get("remark").contains("原系统设置入口仍保留"), "remark 要说明旧入口仍保留");
        assertTrue(Files.isRegularFile(repoRoot().resolve("frontend/src/assets/icons/svg/tool.svg")),
            "菜单图标名必须是真实存在的 svg 资产：tool.svg");
    }

    @Test
    void adminMenu20261226_菜单图标都有对应svg资产() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        Path svgDir = repoRoot().resolve("frontend/src/assets/icons/svg");
        assertTrue(Files.isDirectory(svgDir), "缺 svg 图标目录 " + svgDir);
        List<String> missing = new ArrayList<>();
        for (MenuRow row : menus.values()) {
            String icon = row.get("icon");
            if (icon == null || icon.isBlank() || "#".equals(icon)) {
                continue;
            }
            if (!Files.isRegularFile(svgDir.resolve(icon + ".svg"))) {
                missing.add(row.get("menu_id") + ":" + icon);
            }
        }
        assertTrue(missing.isEmpty(),
            "菜单 icon 指向不存在的 svg 文件（侧栏/命令面板会显示空白图标并让文字错位）: " + missing);
    }

    @Test
    void q9_任务中心我的消息与风控压平终态() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();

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

        // 风控三层压平：11910 删除；8 个页面直接挂 9080，11900 自动处置转可见
        assertFalse(menus.containsKey(RISK_CONFIG_ID), "11910 风控配置文字分隔已删除");
        assertParentAndOrder(menus, "9080", RISK_VISIBLE_PAGES, 10, 10);
        assertEquals("0", menus.get(11900L).get("visible"), "11900 自动处置转可见");
        assertEquals("0", menus.get(11900L).get("status"));
        assertEquals("L3/L4 可逆安全处置", menus.get(11900L).get("remark"),
            "11900 转可见后 remark 不能再保留隐藏期的 入口菜单=9081");
        assertFalse(menus.get(11900L).get("remark").contains("入口菜单"), "可见页 remark 不带隐藏页入口标记");
        for (long pageId : List.of(9082L, 9086L, 11911L)) {
            assertEquals("9080", menus.get(pageId).get("parent_id"));
        }
    }

    @Test
    void adminMenu20261226_平台运营平铺与旧容器删除() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        assertFalse(menus.containsKey(12071L), "12071 平台设置中间目录已删除");
        assertFalse(menus.containsKey(12072L), "12072 账户与账单中间目录已删除");

        assertParentAndOrder(menus, "6", PLATFORM_OPS_PAGES, 10, 10);
        assertEquals("80", menus.get(9068L).get("order_num"));
        assertEquals("1", menus.get(9068L).get("visible"));
        assertEquals("6", menus.get(9068L).get("parent_id"));
        assertEquals("90", menus.get(9096L).get("order_num"));
        assertEquals("1", menus.get(9096L).get("visible"));
        assertEquals("6", menus.get(9096L).get("parent_id"));

        // 12084 高级设置可折叠容器（M/path=#/ParentView/visible=0），收纳 9060/9069
        MenuRow advanced = menus.get(ADVANCED_SETTINGS_MENU_ID);
        assertNotNull(advanced, "缺 12084 高级设置菜单");
        assertEquals("高级设置", advanced.get("menu_name"));
        assertEquals("6", advanced.get("parent_id"));
        assertEquals("100", advanced.get("order_num"));
        assertEquals("M", advanced.get("menu_type"));
        assertEquals("#", advanced.get("path"));
        assertEquals("ParentView", advanced.get("component"));
        assertNull(advanced.get("query_param"));
        assertEquals("1", advanced.get("is_frame"));
        assertEquals("0", advanced.get("is_cache"));
        assertEquals("0", advanced.get("visible"));
        assertEquals("0", advanced.get("status"));
        assertEquals("", advanced.get("perms"));
        assertEquals("#", advanced.get("icon"));
        assertEquals("core", advanced.get("module_key"));
        assertTrue(advanced.get("remark").contains("收纳旧页"), "12084 remark 要写明收纳旧页");
        assertParentAndOrder(menus, "12084", PLATFORM_OPS_SETTINGS_PAGES, 10, 10);

        // 12085 定价中心 C + 12086 定价管理 F
        MenuRow pricing = menus.get(PRICING_CENTER_MENU_ID);
        assertNotNull(pricing, "缺 12085 定价中心菜单");
        assertEquals("定价中心", pricing.get("menu_name"));
        assertEquals("6", pricing.get("parent_id"));
        assertEquals("40", pricing.get("order_num"));
        assertEquals("pricing-center", pricing.get("path"));
        assertEquals("pricing/center", pricing.get("component"));
        assertEquals("C", pricing.get("menu_type"));
        assertEquals("0", pricing.get("visible"));
        assertEquals("0", pricing.get("status"));
        assertEquals("smartdock:pricing:view", pricing.get("perms"));
        assertEquals("price-tag", pricing.get("icon"));
        assertEquals("billing", pricing.get("module_key"));
        MenuRow pricingManage = menus.get(PRICING_MANAGE_MENU_ID);
        assertNotNull(pricingManage, "缺 12086 定价管理按钮");
        assertEquals("定价管理", pricingManage.get("menu_name"));
        assertEquals("12085", pricingManage.get("parent_id"));
        assertEquals("1", pricingManage.get("order_num"));
        assertEquals("F", pricingManage.get("menu_type"));
        assertEquals("smartdock:pricing:manage", pricingManage.get("perms"));
        assertEquals("billing", pricingManage.get("module_key"));

        // 11940 改名「套餐与加油包」
        MenuRow plans = menus.get(11940L);
        assertEquals("套餐与加油包", plans.get("menu_name"));
        assertEquals("6", plans.get("parent_id"));
        assertEquals("50", plans.get("order_num"));
        assertEquals("ai-credit", plans.get("path"));
        assertEquals("smartdock/ai-credit/index", plans.get("component"));
        assertEquals("smartdock:aicredit:list", plans.get("perms"));
        assertEquals("coin", plans.get("icon"));
        assertEquals("billing", plans.get("module_key"));

        // 12073 按钮改挂 12074（业务模块），module_key 保持 core
        MenuRow moduleSwitch = menus.get(12073L);
        assertEquals("12074", moduleSwitch.get("parent_id"));
        assertEquals("99", moduleSwitch.get("order_num"));
        assertEquals("core", moduleSwitch.get("module_key"));
        assertEquals("F", moduleSwitch.get("menu_type"));
        assertEquals("smartdock:module:edit", moduleSwitch.get("perms"));

        // 平铺页与旧页的权限串/模块/组件保持原样
        assertPageFields(menus, 121L, "system:tenant:list", "core");
        assertPageFields(menus, 122L, "system:tenantPackage:list", "core");
        assertPageFields(menus, 12074L, "smartdock:module:edit", "core");
        assertPageFields(menus, 9060L, "smartdock:ai:list", "core");
        assertEquals("smartdock/ai-config/index", menus.get(9060L).get("component"));
        assertEquals("12084", menus.get(9060L).get("parent_id"), "9060 应挂到 12084 高级设置分组");
        assertPageFields(menus, 9066L, "smartdock:usage:view", "core");
        assertPageFields(menus, 9069L, "smartdock:service-charge-rule:list", "billing");
        assertEquals("smartdock/service-charge-rule/index", menus.get(9069L).get("component"));
        assertEquals("12084", menus.get(9069L).get("parent_id"));
        assertPageFields(menus, 11940L, "smartdock:aicredit:list", "billing");
        assertPageFields(menus, 9067L, "smartdock:wallet:list", "billing");
        assertPageFields(menus, 9068L, "smartdock:wallet-ledger:list", "billing");
        assertPageFields(menus, 9096L, "smartdock:payment-order:list", "billing");

        assertEquals(PLATFORM_OPS_PAGES.size() + 2 + 1, menus.values().stream()
            .filter(r -> "6".equals(r.get("parent_id"))).count(),
            "平台运营(6) 下 7 可见页 + 2 隐藏页 + 12084 高级设置分组");
        assertEquals(PLATFORM_OPS_VISIBLE_PAGES.size(), visibleDescendantPages(menus, PLATFORM_OPS_ID).size(),
            "平台运营(6) 可见后代页共 9 页");
        assertEquals(new HashSet<>(PLATFORM_OPS_VISIBLE_PAGES),
            new HashSet<>(visibleDescendantPages(menus, PLATFORM_OPS_ID)));
    }

    @Test
    void adminMenu20261226_系统三组为可折叠M容器且隐藏入口齐全() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        List<Long> groupOrder = List.of(10L, 20L, 30L);
        List<Long> groupIds = List.of(GROUP_ADMIN_ID, GROUP_MONITOR_ID, GROUP_SUPPORT_ID);
        List<String> groupNames = List.of("后台管理", "运行监控", "支持与反馈");
        List<String> groupPages = List.of("11", "21", "31");
        Map<Long, List<Long>> expectedChildren = Map.of(
            GROUP_ADMIN_ID, GROUP_ADMIN_PAGES, GROUP_MONITOR_ID, GROUP_MONITOR_PAGES,
            GROUP_SUPPORT_ID, GROUP_SUPPORT_PAGES);
        for (int i = 0; i < groupIds.size(); i++) {
            long groupId = groupIds.get(i);
            MenuRow group = menus.get(groupId);
            assertNotNull(group, "分组容器 " + groupId + " 不存在");
            assertEquals(groupNames.get(i), group.get("menu_name"));
            assertEquals("M", group.get("menu_type"), "三组必须是可点击折叠的 M 容器");
            assertEquals("#", group.get("path"));
            assertEquals("ParentView", group.get("component"));
            assertEquals("1", group.get("parent_id"));
            assertEquals("0", group.get("visible"));
            assertEquals("0", group.get("status"));
            assertEquals("core", group.get("module_key"));
            assertEquals("#", group.get("icon"));
            assertEquals(groupOrder.get(i).intValue(), num(group.get("order_num")));
            assertEquals("", group.get("perms"));
            assertEquals(null, group.get("query_param"));
            assertParentAndOrder(menus, Long.toString(groupId), expectedChildren.get(groupId),
                Integer.parseInt(groupPages.get(i)));
        }

        // 系统直接隐藏页：12075(1) / 107(2) / 133(3) / 131(4) / 130(5)
        assertParentAndOrder(menus, "1",
            List.of(SETTINGS_MENU_ID, 107L, 133L, 131L, 130L), 1);
        for (long hiddenId : List.of(SETTINGS_MENU_ID, 107L, 133L, 131L, 130L)) {
            assertEquals("1", menus.get(hiddenId).get("visible"), "直接挂系统的 " + hiddenId + " 应为隐藏直达页");
        }
        assertTrue(menus.get(107L).get("remark").contains("入口菜单=9150"), "107 remark 写公告入口");
        assertTrue(menus.get(133L).get("remark").contains("入口菜单=118"));
        assertTrue(menus.get(131L).get("remark").contains("入口菜单=100"));
        assertTrue(menus.get(130L).get("remark").contains("入口菜单=101"));

        // 系统顶层仍为 20 个可见页（后台管理 9 + 运行监控 8 + 支持与反馈 3）
        List<Long> systemVisible = visibleDescendantPages(menus, SYSTEM_MENU_ID);
        assertEquals(20, systemVisible.size(), "系统顶层可见页应保持 20 个");
        Set<Long> expected = new HashSet<>(concat(GROUP_ADMIN_PAGES, GROUP_MONITOR_PAGES, GROUP_SUPPORT_PAGES));
        assertEquals(expected, new HashSet<>(systemVisible));
    }

    @Test
    void adminMenu20261226_AI助手可见与隐藏页排序() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        assertParentAndOrder(menus, Long.toString(AI_ASSISTANT_ID), AI_VISIBLE_PAGES, 10, 10);
        for (long id : AI_HIDDEN_PAGES) {
            assertEquals("1", menus.get(id).get("visible"), "AI 页面 " + id + " 应隐藏");
            assertEquals(Long.toString(AI_ASSISTANT_ID), menus.get(id).get("parent_id"));
        }
        assertEquals("40", menus.get(11920L).get("order_num"));
        assertEquals("50", menus.get(11997L).get("order_num"));
        assertEquals("60", menus.get(11936L).get("order_num"));
        assertEquals("70", menus.get(12081L).get("order_num"));

        assertTrue(menus.get(11920L).get("remark").contains("入口菜单=11930"));
        assertTrue(menus.get(11920L).get("remark").contains("旧会话地址仍可直达"));
        assertTrue(menus.get(12081L).get("remark").contains("入口菜单=11930"));
        assertTrue(menus.get(12081L).get("remark").contains("账号菜单与工作台帮助另有入口"));
        assertTrue(menus.get(11997L).get("remark").contains("转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）"));
        assertTrue(menus.get(11997L).get("remark").contains("入口菜单=11927"));
        assertTrue(menus.get(11936L).get("remark").contains("助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)"));
        assertTrue(menus.get(11936L).get("remark").contains("入口菜单=12063"));

        // 11920 下的 F 按钮保留原父级与权限串
        Map<Long, String> buttons = Map.of(11921L, "smartdock:assistant:use", 11922L, "smartdock:assistant:memory:manage",
            11923L, "smartdock:ai-config:query", 11924L, "smartdock:assistant:feedback:query",
            11925L, "smartdock:assistant:config", 11926L, "smartdock:assistant:session:manage",
            11996L, "smartdock:assistant:runtime");
        buttons.forEach((buttonId, perms) -> {
            MenuRow button = menus.get(buttonId);
            assertNotNull(button, "11920 下 F 按钮 " + buttonId + " 不应丢失");
            assertEquals("F", button.get("menu_type"));
            assertEquals("11920", button.get("parent_id"));
            assertEquals(perms, button.get("perms"));
        });
        assertEquals(7, menus.values().stream()
            .filter(r -> "11920".equals(r.get("parent_id")) && "F".equals(r.get("menu_type"))).count());
    }

    @Test
    void adminMenu20261226_顶层顺序与各模块可见页数量() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        List<Long> topIds = List.of(PLATFORM_OPS_ID, RISK_DIR_ID, 12000L, AI_ASSISTANT_ID, TASK_CENTER_MENU_ID, SYSTEM_MENU_ID);
        List<Integer> topOrders = List.of(10, 20, 30, 40, 50, 60);
        List<String> topPaths = List.of("tenant", "risk", "insight", "ai", "smartdock", "system");
        List<MenuRow> tops = menus.values().stream().filter(r -> "0".equals(r.get("parent_id")))
            .sorted(Comparator.comparingLong(MenuRow::id)).toList();
        assertEquals(6, tops.size(), "顶层模块应只有 6 个");
        for (int i = 0; i < topIds.size(); i++) {
            MenuRow top = menus.get(topIds.get(i));
            assertNotNull(top);
            assertEquals(String.valueOf(topOrders.get(i)), top.get("order_num"));
            assertEquals(topPaths.get(i), top.get("path"));
        }
        assertEquals(new HashSet<>(PLATFORM_OPS_VISIBLE_PAGES),
            new HashSet<>(visibleDescendantPages(menus, PLATFORM_OPS_ID)));
        assertEquals(new HashSet<>(RISK_VISIBLE_PAGES), new HashSet<>(visibleDescendantPages(menus, RISK_DIR_ID)));
        assertEquals(new HashSet<>(AI_VISIBLE_PAGES), new HashSet<>(visibleDescendantPages(menus, AI_ASSISTANT_ID)));
        assertEquals(Set.of(9001L, 9005L, 9020L, 11970L, 9040L),
            new HashSet<>(visibleDescendantPages(menus, TASK_CENTER_MENU_ID)));
        assertEquals(20, visibleDescendantPages(menus, SYSTEM_MENU_ID).size());
        assertEquals(new HashSet<>(concat(GROUP_ADMIN_PAGES, GROUP_MONITOR_PAGES, GROUP_SUPPORT_PAGES)),
            new HashSet<>(visibleDescendantPages(menus, SYSTEM_MENU_ID)));
    }

    @Test
    void q3_q9_基线最终状态与迁移脚本严格同步() throws IOException {
        String baselineRef = read("backend/script/sql/baseline/02_reference.sql");
        String baselineAnalytics = read("backend/script/sql/baseline/07_analytics.sql");
        assertTrue(baselineRef.contains(MARK_START), "基线 02 缺 Q3/Q9 标记开始");
        assertTrue(baselineRef.contains(MARK_END), "基线 02 缺 Q3/Q9 标记结束");
        assertTrue(baselineRef.contains(NEW_MARK_START), "基线 02 缺 20261226 菜单块标记开始");
        assertTrue(baselineRef.contains(NEW_MARK_END), "基线 02 缺 20261226 菜单块标记结束");
        assertTrue(baselineRef.contains(NAMES_ICONS_MARK_START), "基线 02 缺 20261227 菜单改名/图标块标记开始");
        assertTrue(baselineRef.contains(NAMES_ICONS_MARK_END), "基线 02 缺 20261227 菜单改名/图标块标记结束");
        assertTrue(baselineRef.contains(MEMORY_MARK_START), "基线 02 缺 20261228 记忆菜单块标记开始");
        assertTrue(baselineRef.contains(MEMORY_MARK_END), "基线 02 缺 20261228 记忆菜单块标记结束");
        assertTrue(baselineRef.contains(PRICING_MENU_MARK_START), "基线 02 缺 20261230 定价中心菜单块标记开始");
        assertTrue(baselineRef.contains(PRICING_MENU_MARK_END), "基线 02 缺 20261230 定价中心菜单块标记结束");

        Map<Long, MenuRow> baseline = loadMenus(baselineRef, baselineAnalytics);
        String beforeMigration = stripMarkedBlock(baselineRef, MEMORY_MARK_START, MEMORY_MARK_END);
        beforeMigration = stripMarkedBlock(beforeMigration, PRICING_MENU_MARK_START, PRICING_MENU_MARK_END);
        beforeMigration = stripMarkedBlock(beforeMigration, NAMES_ICONS_MARK_START, NAMES_ICONS_MARK_END);
        beforeMigration = stripMarkedBlock(beforeMigration, NEW_MARK_START, NEW_MARK_END);
        beforeMigration = stripMarkedBlock(beforeMigration, MARK_START, MARK_END);
        Map<Long, MenuRow> migrated = loadMenus(beforeMigration, baselineAnalytics);
        assertFalse(migrated.containsKey(SETTINGS_MENU_ID), "去掉 Q3/Q9、20261226、20261227、20261228 与 20261230 块后的基线不应已有 12075");
        assertFalse(migrated.containsKey(ADVANCED_SETTINGS_MENU_ID), "迁移前不应已有 12084 高级设置");
        assertFalse(migrated.containsKey(PRICING_CENTER_MENU_ID), "迁移前不应已有 12085 定价中心");
        assertFalse(migrated.containsKey(PRICING_MANAGE_MENU_ID), "迁移前不应已有 12086 定价管理");
        assertTrue(migrated.containsKey(LOG_DIR_ID) && migrated.containsKey(ENGINE_OPS_DIR_ID),
            "迁移前状态应仍含 108/12018");
        assertTrue(migrated.containsKey(12071L) && migrated.containsKey(12072L) && migrated.containsKey(RISK_CONFIG_ID),
            "迁移前状态应仍含 12071/12072/11910");
        assertEquals("管理", migrated.get(11927L).get("menu_name"), "迁移前 11927 仍是旧名「管理」");
        assertEquals("内容安全词库", migrated.get(9091L).get("menu_name"), "迁移前 9091 仍是旧名「内容安全词库」");
        assertEquals("内容机检", migrated.get(11911L).get("menu_name"), "迁移前 11911 仍是旧名「内容机检」");
        assertEquals("smartdock/assistant/memory/index", migrated.get(MEMORY_MENU_ID).get("component"),
            "迁移前 11928 仍是个人记忆页组件");
        assertEquals("smartdock:assistant:use", migrated.get(MEMORY_MENU_ID).get("perms"),
            "迁移前 11928 仍是 smartdock:assistant:use");
        assertEquals("本人记忆(试点期空态)", migrated.get(MEMORY_MENU_ID).get("remark"),
            "迁移前 11928 仍是旧 remark");

        applySql(read("backend/script/sql/migration/" + Q3_MIGRATION), migrated);
        applySql(read("backend/script/sql/migration/" + Q9_MIGRATION), migrated);
        String newMigration = read("backend/script/sql/migration/" + NEW_MIGRATION);
        applySql(newMigration, migrated);
        // 可重复执行：再重放一次新迁移，终态不变
        applySql(newMigration, migrated);
        String namesIconsMigration = read("backend/script/sql/migration/" + NAMES_ICONS_MIGRATION);
        applySql(namesIconsMigration, migrated);
        // 可重复执行：改名/图标迁移再重放一次，终态不变
        applySql(namesIconsMigration, migrated);
        String memoryMigration = read("backend/script/sql/migration/" + MEMORY_MIGRATION);
        applySql(memoryMigration, migrated);
        // 可重复执行：记忆菜单迁移再重放一次，终态不变
        applySql(memoryMigration, migrated);
        String pricingMigration = read("backend/script/sql/migration/" + PRICING_CENTER_MIGRATION);
        applySql(pricingMigration, migrated);
        // 可重复执行：定价中心迁移再重放一次，终态不变
        applySql(pricingMigration, migrated);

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
    void menu20261227_改名与图标终态且可见页图标无重复() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        assertEquals("AI 助手管理", menus.get(11927L).get("menu_name"));
        assertEquals("敏感词库", menus.get(9091L).get("menu_name"));
        assertEquals("机检开关", menus.get(11911L).get("menu_name"));

        // 只改名与图标：perms / path 保持原样
        assertEquals("smartdock:assistant:config", menus.get(11927L).get("perms"));
        assertEquals("assistant-admin", menus.get(11927L).get("path"));
        assertEquals("smartdock:sensitive-word:list", menus.get(9091L).get("perms"));
        assertEquals("sensitive-word", menus.get(9091L).get("path"));
        assertEquals("smartdock:risk:config", menus.get(11911L).get("perms"));
        assertEquals("content-config", menus.get(11911L).get("path"));

        List<MenuRow> visiblePages = menus.values().stream()
            .filter(r -> "C".equals(r.get("menu_type")) && "0".equals(r.get("visible")) && "0".equals(r.get("status")))
            .sorted(Comparator.comparingLong(MenuRow::id))
            .toList();
        assertEquals(50, visiblePages.size(), "可见菜单页应为 50 个");
        Map<String, List<Long>> idsByIcon = new TreeMap<>();
        for (MenuRow page : visiblePages) {
            idsByIcon.computeIfAbsent(page.get("icon"), k -> new ArrayList<>()).add(page.id());
        }
        List<String> duplicated = idsByIcon.entrySet().stream()
            .filter(e -> e.getValue().size() > 1)
            .map(e -> e.getKey() + "=" + e.getValue())
            .toList();
        assertEquals(List.of(), duplicated, "可见菜单页仍存在共用图标");
        assertEquals(50, idsByIcon.size(), "50 个可见菜单页应各用不同图标");
        assertEquals("price-tag", menus.get(PRICING_CENTER_MENU_ID).get("icon"),
            "12085 定价中心使用 price-tag（svg 资产已存在）");
        assertEquals("people", menus.get(9070L).get("icon"));
        assertEquals("user-group", menus.get(11981L).get("icon"));
        assertEquals("magic", menus.get(11979L).get("icon"));
        assertEquals("shield", menus.get(9007L).get("icon"));
        assertEquals("shopping", menus.get(122L).get("icon"));
        assertEquals("chat", menus.get(9170L).get("icon"));
        assertEquals("data-line", menus.get(9040L).get("icon"));
        assertEquals("rate", menus.get(11980L).get("icon"));
        assertEquals("coin", menus.get(11940L).get("icon"));
        assertEquals("ai-brain", menus.get(11927L).get("icon"));
        assertEquals("documentation", menus.get(9160L).get("icon"));
        assertEquals("checkbox", menus.get(9086L).get("icon"));
    }

    @Test
    void menu20261227_迁移带逆操作且只改名字和图标() throws IOException {
        String migration = read("backend/script/sql/migration/" + NAMES_ICONS_MIGRATION);
        String norm = normalized(migration);
        assertTrue(migration.contains("逆操作"), "迁移文件要带改回旧名/旧图标的逆操作");
        assertTrue(norm.contains("menu_name = '内容安全词库'"), "逆操作要能把 9091 改回旧名「内容安全词库」");
        assertTrue(norm.contains("menu_name = '内容机检'"), "逆操作要能把 11911 改回旧名「内容机检」");
        assertTrue(norm.contains("menu_name = '管理'"), "逆操作要能把 11927 改回旧名「管理」");
        assertTrue(norm.contains("icon = 'user'") && norm.contains("icon = 'peoples'")
            && norm.contains("icon = 'edit'") && norm.contains("icon = 'upload'")
            && norm.contains("icon = 'form'") && norm.contains("icon = 'email'")
            && norm.contains("icon = 'chart'") && norm.contains("icon = 'money'")
            && norm.contains("icon = 'tool'") && norm.contains("icon = 'log'")
            && norm.contains("icon = 'lock'"), "逆操作要能把共用图标改回旧值");
        assertFalse(norm.contains("UPDATE public.sys_menu SET perms"), "迁移不改权限串");
        assertFalse(norm.contains("INSERT INTO public.sys_menu"), "迁移不插行");
        assertFalse(norm.contains("DELETE FROM public.sys_menu"), "迁移不删行");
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
    void adminMenu20261226_角色授权同步与成员旧路由保留校验() throws IOException {
        String baselineGrants = read("backend/script/sql/baseline/04_role_menu.sql");
        String migration = read("backend/script/sql/migration/" + NEW_MIGRATION);
        Map<Long, MenuRow> menus = baselineMenus();

        List<Long> platformSources = new ArrayList<>(List.of(12071L, 12072L,
            121L, 122L, 12074L, 9060L, 9066L, 9069L, 11940L, 9067L, 12073L));
        List<Long> systemSources = new ArrayList<>(List.of(12075L, 107L, 133L, 131L, 130L,
            GROUP_ADMIN_ID, GROUP_MONITOR_ID, GROUP_SUPPORT_ID));
        systemSources.addAll(concat(GROUP_ADMIN_PAGES, GROUP_MONITOR_PAGES, GROUP_SUPPORT_PAGES));
        for (String sql : List.of(baselineGrants, migration)) {
            assertHasGrantFromMenu(sql, PLATFORM_OPS_ID, platformSources);
            assertHasGrantFromMenu(sql, GROUP_ADMIN_ID, GROUP_ADMIN_PAGES);
            assertHasGrantFromMenu(sql, GROUP_MONITOR_ID, GROUP_MONITOR_PAGES);
            assertHasGrantFromMenu(sql, GROUP_SUPPORT_ID, GROUP_SUPPORT_PAGES);
            assertHasGrantFromMenu(sql, SYSTEM_MENU_ID, systemSources);
            assertHasGrantFromMenu(sql, RISK_DIR_ID, List.of(RISK_CONFIG_ID, 9082L, 9086L, 11911L));
            assertHasGrantFromMenu(sql, AI_ASSISTANT_ID, List.of(11920L, 12081L));
            assertFalse(normalized(sql).contains("DELETE FROM public.sys_role_menu WHERE role_id = 5"),
                "成员角色(5) 除 11928 外的旧路由授权保持不动（Q7-1：11920/12063 等旧地址仍可直达；Q5-1 收回后台记忆 11928）");
            assertFalse(normalized(sql).contains("(5, 107)"), "不把 107 通知公告管理页新增给成员");
            assertFalse(normalized(sql).contains("(5, 12081)"), "不把 12081 管理页显式新增给成员");
            assertTrue(normalized(sql).contains(
                "DELETE FROM public.sys_role_menu WHERE menu_id IN (12071, 12072, 11910)"),
                "要清掉被删菜单 12071/12072/11910 的遗留绑定");
            assertTrue(normalized(sql).contains(
                "CROSS JOIN (VALUES (107), (9150)) AS m(menu_id) WHERE r.role_key IN ('admin', 'tenant_admin', 'platform_admin')"),
                "公告权限 107+9150 要授给 admin/租户管理员与平台管理员");
            assertTrue(normalized(sql).contains(
                "FROM (VALUES (107), (9150)) AS m(menu_id) WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)"),
                "公告权限 107+9150 要确保超管拥有");
            assertTrue(normalized(sql).contains("WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'"),
                "平台管理员要照抄超管全部授权");
            assertTrue(normalized(sql).contains("UPDATE public.sys_tenant_package p"),
                "租户套餐 menu_ids 要同步剔除被删菜单并补齐新父节点");
            assertTrue(normalized(sql).contains("x NOT IN ('12071', '12072', '11910')"),
                "套餐 menu_ids 剔除 12071/12072/11910");
        }

        // 真实模拟 baseline04 对角色 5 的授予/收回：保留旧路由授权（除 Q5-1 收回的 11928），不删成员已有 AI 助手页面
        Set<Long> grants = simulateRoleGrants(baselineGrants, 5L);
        for (long retained : List.of(11920L, 12063L, AI_ASSISTANT_ID)) {
            assertTrue(grants.contains(retained), "成员角色必须保留旧路由/父级授权 " + retained + "（Q7-1）");
        }
        assertFalse(grants.contains(MEMORY_MENU_ID),
            "成员角色(5) 不再持有 11928 后台记忆菜单（Q5-1：后台记忆只给管理员；个人记忆走工作台设置）");
        for (long sidebarPage : MEMBER_SIDEBAR_PAGES) {
            assertTrue(grants.contains(sidebarPage), "成员侧栏 6 页仍应持有授权：" + sidebarPage);
        }
        assertFalse(grants.contains(107L), "成员角色不授 107 通知公告管理页");
        assertFalse(grants.contains(12075L), "成员角色按既有口径不授 12075 部署形态");
        List<Long> backendVisible = grants.stream()
            .filter(menus::containsKey)
            .map(menus::get)
            .filter(r -> "C".equals(r.get("menu_type")) && "0".equals(r.get("visible")) && "0".equals(r.get("status")))
            .map(MenuRow::id).sorted().toList();
        assertEquals(List.of(9005L, 9020L, 9040L, 9066L, 9150L, 9160L, 12063L), backendVisible,
            "后端保留成员旧路由授权（含 12063 能力中心；11928 记忆已按 Q5-1 收回）；侧栏只显示 6 页由前端 memberNav 过滤，"
                + "不是后端删 sys_role_menu");
        for (long pageId : concat(MEMBER_SIDEBAR_PAGES, List.of(12063L), List.of(11920L))) {
            long parentId = num(menus.get(pageId).get("parent_id"));
            assertTrue(grants.contains(pageId), "成员角色应持有旧路由页面 " + pageId);
            while (parentId != 0) {
                MenuRow parent = menus.get(parentId);
                assertNotNull(parent, "页面 " + pageId + " 的祖先 " + parentId + " 不存在");
                assertTrue(grants.contains(parentId), "成员角色页面 " + pageId + " 缺祖先菜单授权 " + parentId);
                parentId = num(parent.get("parent_id"));
            }
        }
    }

    @Test
    void memoryMenu20261228_后台记忆拆分与角色套餐同步() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        MenuRow memory = menus.get(MEMORY_MENU_ID);
        assertNotNull(memory, "缺 11928 记忆菜单");
        assertEquals("记忆", memory.get("menu_name"));
        assertEquals("11930", memory.get("parent_id"));
        assertEquals("10", memory.get("order_num"));
        assertEquals("memory", memory.get("path"), "path 保持 memory（URL /ai/memory）");
        assertEquals("smartdock/assistant/memory/TenantMemoryAdmin", memory.get("component"));
        assertEquals("C", memory.get("menu_type"));
        assertEquals("0", memory.get("visible"), "11928 仍是可见 C 页面");
        assertEquals("0", memory.get("status"));
        assertEquals("smartdock:assistant:config", memory.get("perms"));
        assertEquals("租户长期记忆设置（长期记忆总开关/自动记/自动整理）", memory.get("remark"));
        assertTrue(AI_VISIBLE_PAGES.contains(MEMORY_MENU_ID), "AI_VISIBLE_PAGES 仍含 11928");
        assertEquals(new HashSet<>(AI_VISIBLE_PAGES), new HashSet<>(visibleDescendantPages(menus, AI_ASSISTANT_ID)));

        String baselineRef = read("backend/script/sql/baseline/02_reference.sql");
        String baselineGrants = read("backend/script/sql/baseline/04_role_menu.sql");
        String migration = read("backend/script/sql/migration/" + MEMORY_MIGRATION);
        assertTrue(baselineRef.contains(MEMORY_MARK_START) && baselineRef.contains(MEMORY_MARK_END),
            "基线 02 缺 20261228 记忆菜单标记块");
        assertTrue(baselineGrants.contains(MEMORY_ROLE_MARK_START) && baselineGrants.contains(MEMORY_ROLE_MARK_END),
            "基线 04 缺 20261228 记忆角色/套餐标记块");

        // 基线保留迁移前旧态（旧插入行 / 旧角色 5 绑定），终态由末尾标记块与迁移脚本给出
        String memoryInsert = baselineRef.lines().filter(l -> l.contains("VALUES (11928,")).findFirst().orElse("");
        assertTrue(memoryInsert.contains("'smartdock/assistant/memory/index'"), "基线 02 保留 11928 旧 component 插入行");
        assertTrue(memoryInsert.contains("'smartdock:assistant:use'"), "基线 02 保留 11928 旧 perms 插入行");
        assertTrue(normalized(baselineGrants).contains("(5, 11928)"), "基线 04 保留角色 5 对 11928 的旧绑定行");
        assertTrue(normalized(baselineGrants).contains("(6, 11928)"), "基线 04 保留租户管理员角色 6 对 11928 的绑定");

        // 角色 5：迁移前有 11928，终态没有；migration 重放后与 baseline 终态一致
        String beforeMemoryBlock = stripMarkedBlock(baselineGrants, MEMORY_ROLE_MARK_START, MEMORY_ROLE_MARK_END);
        Set<Long> before = simulateRoleGrants(beforeMemoryBlock, 5L);
        assertTrue(before.contains(MEMORY_MENU_ID), "迁移前角色 5 应持有 11928");
        Set<Long> after = simulateRoleGrants(baselineGrants, 5L);
        assertFalse(after.contains(MEMORY_MENU_ID), "基线终态角色 5 不应再持有 11928");
        Set<Long> viaMigration = simulateRoleGrants(beforeMemoryBlock + "\n" + migration, 5L);
        assertFalse(viaMigration.contains(MEMORY_MENU_ID), "迁移脚本必须收回角色 5 的 11928 绑定");
        assertEquals(after, viaMigration, "baseline 终态与 migration 对角色 5 的授权结果应一致");

        for (String sql : List.of(baselineGrants, migration)) {
            String norm = normalized(sql);
            assertTrue(norm.contains("SELECT DISTINCT rm.role_id, 11928 FROM public.sys_role_menu rm WHERE rm.menu_id = 11927"),
                "持 11927（AI 助手管理）的角色应幂等补授 11928");
            assertTrue(norm.contains("SELECT 6, 11928"), "角色 6（租户管理员）应显式保留 11928");
            assertTrue(norm.contains("rm.menu_id = 11928") && norm.contains("rm.role_id <> 6")
                    && norm.contains("NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927)"),
                "不持 11927 且非角色 6 的普通成员角色应收回 11928");
            assertTrue(norm.contains("UPDATE public.sys_tenant_package p"), "租户套餐 menu_ids 要同步 11928");
            assertTrue(norm.contains("UNION ALL SELECT '11928' WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\\s+', '', 'g') || ',') LIKE '%,11927,%'"),
                "含 11927 的套餐应保留/补齐 11928（先去空白再匹配，兼容前导/尾随空白）");
            assertTrue(norm.contains("(x <> '11928' OR (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\\s+', '', 'g') || ',') LIKE '%,11927,%')"),
                "不含 11927 的套餐应移除 11928（先去空白再匹配）");
        }

        // 迁移文件末尾的逆操作（默认注释不执行）
        String normMigration = normalized(migration);
        assertTrue(migration.contains("逆操作"), "迁移文件要带逆操作/回滚 SQL");
        assertTrue(normMigration.contains("-- UPDATE public.sys_menu SET component = 'smartdock/assistant/memory/index', perms = 'smartdock:assistant:use', remark = '本人记忆(试点期空态)', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;"),
            "逆操作要恢复 11928 旧 component/perms/remark");
        assertTrue(normMigration.contains("-- SELECT 5, 11928"), "逆操作要恢复角色 5 对 11928 的绑定");
        assertTrue(normMigration.contains("-- UPDATE public.sys_tenant_package p"), "逆操作要给出套餐 menu_ids 的回滚语句");
        assertTrue(normMigration.contains("component = 'smartdock/assistant/memory/TenantMemoryAdmin'"), "迁移正文要设置新 component");
        assertTrue(normMigration.contains("perms = 'smartdock:assistant:config'"), "迁移正文要设置新 perms");
        assertTrue(normMigration.contains("remark = '租户长期记忆设置（长期记忆总开关/自动记/自动整理）'"), "迁移正文要更新 remark");
    }

    @Test
    void pricingCenter20261230_菜单角色套餐与迁移同步() throws IOException {
        Map<Long, MenuRow> menus = baselineMenus();
        MenuRow pricing = menus.get(PRICING_CENTER_MENU_ID);
        assertNotNull(pricing, "缺 12085 定价中心菜单");
        assertEquals("定价中心", pricing.get("menu_name"));
        assertEquals("6", pricing.get("parent_id"));
        assertEquals("40", pricing.get("order_num"));
        assertEquals("pricing-center", pricing.get("path"));
        assertEquals("pricing/center", pricing.get("component"));
        assertNull(pricing.get("query_param"));
        assertEquals("C", pricing.get("menu_type"));
        assertEquals("0", pricing.get("visible"));
        assertEquals("0", pricing.get("status"));
        assertEquals("smartdock:pricing:view", pricing.get("perms"));
        assertEquals("price-tag", pricing.get("icon"));
        assertEquals("billing", pricing.get("module_key"));
        MenuRow manage = menus.get(PRICING_MANAGE_MENU_ID);
        assertNotNull(manage, "缺 12086 定价管理权限点");
        assertEquals("定价管理", manage.get("menu_name"));
        assertEquals("12085", manage.get("parent_id"));
        assertEquals("1", manage.get("order_num"));
        assertEquals("F", manage.get("menu_type"));
        assertEquals("smartdock:pricing:manage", manage.get("perms"));
        assertEquals("billing", manage.get("module_key"));

        MenuRow plans = menus.get(11940L);
        assertEquals("套餐与加油包", plans.get("menu_name"));
        assertEquals("6", plans.get("parent_id"));
        assertEquals("50", plans.get("order_num"));
        assertEquals("ai-credit", plans.get("path"));
        assertEquals("smartdock/ai-credit/index", plans.get("component"));
        assertEquals("smartdock:aicredit:list", plans.get("perms"));
        assertEquals("coin", plans.get("icon"));
        assertEquals("billing", plans.get("module_key"));
        for (long oldPage : List.of(9060L, 9069L)) {
            assertEquals("12084", menus.get(oldPage).get("parent_id"), "旧页 " + oldPage + " 应收进 12084 高级设置分组");
            assertEquals("0", menus.get(oldPage).get("visible"));
        }
        assertEquals("smartdock:ai:list", menus.get(9060L).get("perms"));
        assertEquals("core", menus.get(9060L).get("module_key"));
        assertEquals("smartdock/ai-config/index", menus.get(9060L).get("component"));
        assertEquals("smartdock:service-charge-rule:list", menus.get(9069L).get("perms"));
        assertEquals("billing", menus.get(9069L).get("module_key"));
        assertEquals("smartdock/service-charge-rule/index", menus.get(9069L).get("component"));

        String baselineRef = read("backend/script/sql/baseline/02_reference.sql");
        String baselineGrants = read("backend/script/sql/baseline/04_role_menu.sql");
        String migration = read("backend/script/sql/migration/" + PRICING_CENTER_MIGRATION);
        assertTrue(baselineRef.contains(PRICING_MENU_MARK_START) && baselineRef.contains(PRICING_MENU_MARK_END),
            "基线 02 缺 20261230 定价中心菜单标记块");
        assertTrue(baselineGrants.contains(PRICING_ROLE_MARK_START) && baselineGrants.contains(PRICING_ROLE_MARK_END),
            "基线 04 缺 20261230 定价中心角色/套餐标记块");
        String normBaselineRef = normalized(baselineRef);
        String normGrants = normalized(baselineGrants);
        String normMigration = normalized(migration);
        for (String key : List.of("'BOOST24'", "'BOOST60'", "'BOOST144'", "ai.credit.standard-multiplier")) {
            assertTrue(normBaselineRef.contains(key), "基线 02 缺定价种子 " + key);
            assertTrue(normMigration.contains(key), "迁移缺定价种子 " + key);
        }
        assertTrue(normBaselineRef.contains("VALUES (210001, 'LITE', 'SUBSCRIBE', '轻量版 · 季度', 199.00, 2000, 400, 5, 12, '适合小团队：每周 2,000 积分（约 1,500 轮对话），5 小时内最多用 400', '0'"),
            "基线 02 旧 LITE 应已停售 enabled='0'");
        assertTrue(normBaselineRef.contains("VALUES (210004, 'BOOST99', 'BOOST', '加油包 5000 积分', 50.00, 5000, 0, 5, 0, '一次性 5,000 积分，周池用尽时顶上，不受 5 小时窗口限制', '0'"),
            "基线 02 旧 BOOST99 应已停售 enabled='0'");
        assertTrue(normMigration.contains("UPDATE public.ai_credit_plan SET enabled = '0' WHERE plan_code IN ('LITE', 'PRO', 'MAX', 'BOOST99')"),
            "迁移应停售旧套餐与 BOOST99");
        assertTrue(normMigration.contains("ON CONFLICT (plan_code) DO NOTHING"), "新增加油包按 plan_code 幂等");
        assertTrue(migration.contains("逆操作"), "迁移文件要带逆操作/回滚说明");
        assertTrue(normMigration.contains("DELETE FROM public.ai_credit_plan WHERE plan_code IN ('BOOST24', 'BOOST60', 'BOOST144')"),
            "逆操作要能删除新增加油包");

        for (String sql : List.of(baselineGrants, migration)) {
            String norm = normalized(sql);
            assertTrue(norm.contains("SELECT 1, m.menu_id FROM (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)"),
                "超管(1) 要显式授 6/12084/12085/12086/11940/11941");
            assertTrue(norm.contains("CROSS JOIN (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id) WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'"),
                "platform_admin（含 role 8）要授 6/12084/12085/12086/11940/11941");
            assertTrue(norm.contains("CROSS JOIN (VALUES (6), (11940), (11941)) AS m(menu_id) WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'"),
                "启用的 tenant_admin 要授 6/11940/11941");
            assertHasGrantFromMenu(sql, ADVANCED_SETTINGS_MENU_ID, List.of(9060L, 9069L));
            assertHasGrantFromMenu(sql, PLATFORM_OPS_ID, List.of(9060L, 9069L));
            assertFalse(norm.contains("SELECT DISTINCT rm.role_id, 12085"), "12085 不按旧页持有者派生，仅超管+platform_admin 显式授");
            assertFalse(norm.contains("SELECT DISTINCT rm.role_id, 12086"), "12086 不按旧页持有者派生，仅超管+platform_admin 显式授");
            assertTrue(norm.contains("UPDATE public.sys_tenant_package p SET menu_ids = COALESCE(p.menu_ids, '') || ',11941'"),
                "租户套餐含 11940 的要幂等追加 11941");
            assertTrue(norm.contains("LIKE '%,11940,%'") && norm.contains("NOT LIKE '%,11941,%'"),
                "套餐 menu_ids 追加 11941 需避免重复");
            // 2026-12-30 回归审查 P1-2：含旧页 9060/9069 的租户套餐要补父节点 6 与定价中心 12084，否则新父节点不可见
            assertTrue(norm.contains("UPDATE public.sys_tenant_package p SET menu_ids = COALESCE(p.menu_ids, '') || ',6'"),
                "租户套餐含旧页 9060/9069 的要幂等追加父节点 6");
            assertTrue(norm.contains("UPDATE public.sys_tenant_package p SET menu_ids = COALESCE(p.menu_ids, '') || ',12084'"),
                "租户套餐含旧页 9060/9069 的要幂等追加 12084");
            assertTrue(norm.contains("NOT LIKE '%,6,%'") && norm.contains("NOT LIKE '%,12084,%'"),
                "套餐 menu_ids 追加 6/12084 需避免重复");
        }
        assertTrue(normGrants.contains(PRICING_ROLE_MARK_START) && normGrants.contains(PRICING_ROLE_MARK_END));
    }

    @Test
    void q9_超管菜单查询保留文字分隔L兼容() throws IOException {
        String mapper = read("backend/ruoyi-modules/ruoyi-system/src/main/java/org/dromara/system/mapper/SysMenuMapper.java");
        String selectAll = mapper.substring(mapper.indexOf("selectMenuTreeAll()"), mapper.indexOf("selectMenuListByRoleId"));
        assertTrue(selectAll.contains("SystemConstants.TYPE_LABEL"),
            "超管走 selectMenuTreeAll：保留 L 类型兼容，避免后续文字分隔节点在侧栏消失");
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
        assertFalse(g3Violations(g3Bad).isEmpty(), "G3 同父混普通 M（path 非 #）与 C 必须能红");
        Map<Long, MenuRow> g3Allowed = new LinkedHashMap<>();
        g3Allowed.put(1L, menuRow(1, 0, 1, "M", "0", "system", null, "", "#", "系统"));
        g3Allowed.put(2L, menuRow(2, 1, 10, "M", "0", "#", "ParentView", "", "#", "运行监控"));
        g3Allowed.put(100L, menuRow(100, 1, 11, "C", "1", "user", "system/user/index", "system:user:list", "user", "用户管理"));
        assertTrue(g3Violations(g3Allowed).isEmpty(), "G3 允许可折叠容器 M 与隐藏 C 同父（系统三组 + 隐藏直达页）");
        Map<Long, MenuRow> g3ContainerVisibleC = new LinkedHashMap<>();
        g3ContainerVisibleC.put(6L, menuRow(6, 0, 10, "M", "0", "tenant", null, "", "chart", "平台运营"));
        g3ContainerVisibleC.put(12084L, menuRow(12084, 6, 100, "M", "0", "#", "ParentView", "", "#", "高级设置"));
        g3ContainerVisibleC.put(12085L, menuRow(12085, 6, 40, "C", "0", "pricing-center", "pricing/center", "smartdock:pricing:view", "price-tag", "定价中心"));
        assertTrue(g3Violations(g3ContainerVisibleC).isEmpty(), "G3 允许可折叠容器 M 与可见 C 同父（平台运营 + 高级设置）");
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
        return stripMarkedBlock(sql, MARK_START, MARK_END);
    }

    private static String stripMarkedBlock(String sql, String startMarker, String endMarker) {
        int start = sql.indexOf(startMarker);
        int end = sql.indexOf(endMarker, start);
        assertTrue(start >= 0 && end >= 0, "找不到菜单块标记：" + startMarker);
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

    // ==================== 角色授权最小解释器（只模拟指定角色对 sys_role_menu 的插入/删除） ====================

    private static Set<Long> simulateRoleGrants(String sql, long targetRoleId) {
        Set<Long> grants = new LinkedHashSet<>();
        for (String raw : splitStatements(sql)) {
            String stmt = raw.trim();
            if (stmt.isEmpty()) {
                continue;
            }
            String lower = stmt.toLowerCase(Locale.ROOT);
            if (lower.matches("(?is)^insert\\s+into\\s+(?:public\\.)?sys_role_menu\\b.*")) {
                applyRoleMenuInsert(stmt, targetRoleId, grants);
            } else if (lower.matches("(?is)^delete\\s+from\\s+(?:public\\.)?sys_role_menu\\b.*")) {
                applyRoleMenuDelete(stmt, targetRoleId, grants);
            }
        }
        return grants;
    }

    private static void applyRoleMenuInsert(String stmt, long targetRoleId, Set<Long> grants) {
        int valuesAt = findKeywordOutsideQuotes(stmt, "VALUES");
        int selectAt = findKeywordOutsideQuotes(stmt, "SELECT");
        if (valuesAt >= 0 && (selectAt < 0 || valuesAt < selectAt)) {
            for (List<String> tuple : parseTuples(stmt.substring(valuesAt + "VALUES".length()))) {
                if (tuple.size() < 2) {
                    continue;
                }
                String roleRaw = literal(tuple.get(0));
                String menuRaw = literal(tuple.get(1));
                if (roleRaw != null && menuRaw != null && roleRaw.matches("\\d+") && menuRaw.matches("\\d+")
                    && Long.parseLong(roleRaw) == targetRoleId) {
                    grants.add(Long.parseLong(menuRaw));
                }
            }
            return;
        }
        if (selectAt < 0) {
            return;
        }
        String selectBody = stmt.substring(selectAt + "SELECT".length()).trim();
        int fromAt = findKeywordOutsideQuotes(selectBody, "FROM");
        if (fromAt < 0) {
            return;
        }
        List<String> selectList = splitTopLevel(selectBody.substring(0, fromAt), ',').stream()
            .map(String::trim).toList();
        if (selectList.size() < 2) {
            return;
        }
        String roleExpr = selectList.get(0);
        if (roleExpr.regionMatches(true, 0, "DISTINCT ", 0, "DISTINCT ".length())) {
            roleExpr = roleExpr.substring("DISTINCT ".length()).trim();
        }
        String menuExpr = selectList.get(1);
        String tail = selectBody.substring(fromAt + "FROM".length());

        boolean matchesRole = false;
        if (roleExpr.matches("\\d+")) {
            matchesRole = Long.parseLong(roleExpr) == targetRoleId;
        } else if (roleExpr.equalsIgnoreCase("rm.role_id")) {
            matchesRole = roleQualifies(tail, targetRoleId, grants) && roleSourceHeld(tail, grants);
        } else if (roleExpr.equalsIgnoreCase("r.role_id")) {
            matchesRole = roleQualifies(tail, targetRoleId, grants);
        }
        if (!matchesRole) {
            return;
        }
        grants.addAll(roleTargetMenus(menuExpr, tail));
    }

    private static boolean roleQualifies(String tail, long targetRoleId, Set<Long> grants) {
        String norm = tail.replaceAll("\\s+", " ");
        Matcher keyIn = Pattern.compile("(?i)role_key\\s+IN\\s*\\(([^)]*)\\)").matcher(norm);
        if (keyIn.find()) {
            if (!keyIn.group(1).toLowerCase(Locale.ROOT).contains("'member'")) {
                return false;
            }
        }
        Matcher keyEq = Pattern.compile("(?i)role_key\\s*=\\s*'([^']*)'").matcher(norm);
        if (keyEq.find() && !"member".equalsIgnoreCase(keyEq.group(1))) {
            return false;
        }
        Matcher keyNe = Pattern.compile("(?i)role_key\\s*<>\\s*'([^']*)'").matcher(norm);
        if (keyNe.find() && "member".equalsIgnoreCase(keyNe.group(1))) {
            return false;
        }
        Matcher idFilter = Pattern.compile("(?i)(?:r|rm)\\.role_id\\s*=\\s*(\\d+)").matcher(norm);
        while (idFilter.find()) {
            if (Long.parseLong(idFilter.group(1)) != targetRoleId) {
                return false;
            }
        }
        Matcher exists = Pattern.compile(
            "(?i)EXISTS\\s*\\(\\s*SELECT 1 FROM (?:public\\.)?sys_role_menu x\\s+"
                + "WHERE x\\.role_id = (?:r|rm)\\.role_id\\s+AND x\\.menu_id = (\\d+)\\s*\\)").matcher(norm);
        while (exists.find()) {
            boolean negated = norm.substring(Math.max(0, exists.start() - 4), exists.start())
                .toUpperCase(Locale.ROOT).endsWith("NOT ");
            if (!negated && !grants.contains(Long.parseLong(exists.group(1)))) {
                return false;
            }
        }
        return true;
    }

    private static boolean roleSourceHeld(String tail, Set<Long> grants) {
        Matcher single = Pattern.compile("(?i)rm\\.menu_id\\s*=\\s*(\\d+)").matcher(tail);
        if (single.find()) {
            return grants.contains(Long.parseLong(single.group(1)));
        }
        Matcher in = Pattern.compile("(?i)rm\\.menu_id\\s+IN\\s*\\(([^)]*)\\)").matcher(tail);
        if (in.find()) {
            return parseIdList(in.group(1)).stream().anyMatch(grants::contains);
        }
        return true;
    }

    private static List<Long> roleTargetMenus(String menuExpr, String tail) {
        if (menuExpr.matches("\\d+")) {
            return List.of(Long.parseLong(menuExpr));
        }
        if (menuExpr.equalsIgnoreCase("m.menu_id")) {
            Matcher m = Pattern.compile(
                "(?is)CROSS JOIN\\s*\\(\\s*VALUES\\s*(.*?)\\s*\\)\\s*AS\\s+m\\s*\\(\\s*menu_id\\s*\\)")
                .matcher(tail);
            if (!m.find()) {
                return List.of();
            }
            List<Long> out = new ArrayList<>();
            for (List<String> tuple : parseTuples(m.group(1))) {
                if (tuple.isEmpty()) {
                    continue;
                }
                String v = literal(tuple.get(0));
                if (v != null && v.matches("\\d+")) {
                    out.add(Long.parseLong(v));
                }
            }
            return out;
        }
        // 其余动态菜单表达式目前仅用于平台管理员照抄超管等场景，普通成员不参与
        return List.of();
    }

    private static void applyRoleMenuDelete(String stmt, long targetRoleId, Set<Long> grants) {
        String norm = stmt.replaceAll("\\s+", " ").trim();
        Matcher byRole = Pattern.compile(
            "(?is)^DELETE FROM (?:public\\.)?sys_role_menu WHERE role_id = (\\d+) AND menu_id IN \\(([^)]*)\\)$")
            .matcher(norm);
        if (byRole.matches()) {
            if (Long.parseLong(byRole.group(1)) == targetRoleId) {
                grants.removeAll(parseIdList(byRole.group(2)));
            }
            return;
        }
        Matcher byMenu = Pattern.compile(
            "(?is)^DELETE FROM (?:public\\.)?sys_role_menu WHERE menu_id IN \\(([^)]*)\\)$").matcher(norm);
        if (byMenu.matches()) {
            grants.removeAll(parseIdList(byMenu.group(1)));
            return;
        }
        if (norm.toUpperCase(Locale.ROOT).startsWith("DELETE FROM PUBLIC.SYS_ROLE_MENU RM USING")) {
            // 基线的 USING 删除都是收回非超管/非平台管理员/死角色的绑定，成员角色 5 属于被收回范围
            Matcher single = Pattern.compile("(?i)rm\\.menu_id\\s*=\\s*(\\d+)").matcher(norm);
            if (single.find()) {
                grants.remove(Long.parseLong(single.group(1)));
            }
            Matcher in = Pattern.compile("(?i)rm\\.menu_id\\s+IN\\s*\\(([^)]*)\\)").matcher(norm);
            if (in.find()) {
                grants.removeAll(parseIdList(in.group(1)));
            }
        }
    }

    // ==================== 断言辅助 ====================

    private static void assertParentAndOrder(Map<Long, MenuRow> menus, String parentId, List<Long> ids, int startOrder) {
        assertParentAndOrder(menus, parentId, ids, startOrder, 1);
    }

    private static void assertParentAndOrder(Map<Long, MenuRow> menus, String parentId, List<Long> ids,
                                             int startOrder, int step) {
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            int expectedOrder = startOrder + i * step;
            MenuRow row = menus.get(id);
            assertNotNull(row, "菜单 " + id + " 不存在");
            assertEquals(parentId, row.get("parent_id"), "菜单 " + id + " 父级应为 " + parentId);
            assertEquals(String.valueOf(expectedOrder), row.get("order_num"),
                "菜单 " + id + " " + row.get("menu_name") + " 的 order 应为 " + expectedOrder);
        }
    }

    private static void assertPageFields(Map<Long, MenuRow> menus, long id, String perms, String moduleKey) {
        MenuRow row = menus.get(id);
        assertNotNull(row, "菜单 " + id + " 不存在");
        assertEquals(perms, row.get("perms"), "菜单 " + id + " 权限串应保持原样");
        assertEquals(moduleKey, row.get("module_key"), "菜单 " + id + " module_key 应保持原样");
    }

    private static List<Long> visibleDescendantPages(Map<Long, MenuRow> menus, long rootId) {
        Map<Long, List<MenuRow>> children = childrenByParent(menus);
        List<Long> out = new ArrayList<>();
        List<Long> stack = new ArrayList<>();
        stack.add(rootId);
        while (!stack.isEmpty()) {
            long current = stack.remove(stack.size() - 1);
            for (MenuRow child : children.getOrDefault(current, List.of())) {
                long id = child.id();
                if ("C".equals(child.get("menu_type")) && "0".equals(child.get("visible"))
                    && "0".equals(child.get("status"))) {
                    out.add(id);
                }
                stack.add(id);
            }
        }
        out.sort(Long::compareTo);
        return out;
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

    /** 可折叠容器 M：path='#' + component='ParentView' + visible='0'（前端渲染为可展开分组，不计可点层数）。 */
    private static boolean isCollapsibleContainer(MenuRow row) {
        return "M".equals(row.get("menu_type"))
            && "#".equals(row.get("path"))
            && "ParentView".equals(row.get("component"))
            && "0".equals(row.get("visible"));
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
