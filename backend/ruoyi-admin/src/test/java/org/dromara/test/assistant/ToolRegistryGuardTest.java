package org.dromara.test.assistant;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Toolkit;
import com.smartdock.assistant.support.AssistantWebSearchHolder;
import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.tools.KnowledgeSearchGuard;
import com.smartdock.assistant.engine.tools.KnowledgeSearchTools;
import com.smartdock.assistant.engine.tools.SubmitTeamPlanTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.domain.vo.AiSearchServiceVo;
import com.smartdock.service.IAiSearchService;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * S-3 工具注册表守卫单测（清剿批 2026-10-07；批3 微核心化重写 2026-10-18）：
 * 注册表是工具名/权限/门槛的唯一真相。批3 起本表只剩 6 个平台工具（题7 后 7 个；业务工具全走
 * BizToolProvider SPI），本测试守三件事——①清单完整（名不丢不重 + TOOL_META 同步）；
 * ②配置门控（web_search 随会话联网开关、save_memory 随租户记忆开关）；
 * ③权限口径（读 = ALLOW；写文件三件 = ASK，且档位是全自动时也不改成放行——
 * 写文件拍板板 Q4-1 / Q7-1，2026-12-04；其余 ASK 业务工具仍在 SPI 侧注册，坑71 回归防线不变）。
 *
 * <p>纯静态构造（不依赖 Spring 上下文与数据库）：工具构造器只存依赖引用，
 * null 依赖在本测试不触发调用。</p>
 */
@Tag("local")
class ToolRegistryGuardTest {

    /** 写文件拍板板（2026-12-04）Q4-1 / Q7-1 ＋ 写文件总板 v1.2（2026-12-05）Q6 / Q14：
     *  写类工具登记在平台注册表，权限一律「每次都问」——名单与前端不自动放行名单同源。
     *  总板 v1.2 加两件：doc_toolbox（文档工具箱，Q6-1「每次都问」）、execute（运行脚本，Q14-1 每次确认卡）。 */
    private static final Set<String> ALWAYS_ASK_TOOLS = Set.of(
        "write_file", "edit_file", "list_files", "doc_toolbox", "convert_document", "execute");

    /** 运行环境没开（默认）时不注册的工具：只认「超管打开 ＋ 三步检测通过」 */
    private static final Set<String> RUNTIME_GATED = Set.of("execute", "job_output");

    /** 文档转换默认关时不注册：AssistantConversionHolder.visible()==false（设计页第一期）。 */
    private static final Set<String> CONVERSION_GATED = Set.of("convert_document");

    /** P2 清单模式才注册：默认字面打分 + 非只读（旧 19 参构造默认组合）时 memory_read 不出现。 */
    private static final Set<String> CATALOG_GATED = Set.of("memory_read");

    /** WP3：专家冻结快照带生效知识来源绑定时才注册 knowledge_search；默认无绑定不出现。 */
    private static final Set<String> KB_GATED = Set.of("knowledge_search");

    /** 专家团第三期：仅绑定专家团且团可用的根会话回填 teamPlan 依赖后注册 submit_team_plan；默认不注册。 */
    private static final Set<String> TEAM_GATED = Set.of("submit_team_plan");

    /** 题10 案1（2026-10-31）：联网默认可用——守卫测试用未登记停用的 thread-t 作对照；
     *  只有显式停用（thread-off 调 Holder.set(...,"false")）才少 web_search 一枚。 */
    private static void webOff(String threadId) {
        AssistantWebSearchHolder.set(threadId, "false");
    }

    /** 预期全量工具名（增删工具时同步改这里——本测试的存在就是逼人显式改清单）。
     * 批3 微核心化：18 个业务域工具退役（走 SPI），平台自留 6 个；
     * 题7（2026-10-31）加 read_file 工作区回读 = 7 个；
     * 写文件拍板板（2026-12-04）加 write_file / edit_file / list_files = 10 个；
     * 写文件总板 v1.2（2026-12-05，全部按推荐）加 grep_files / glob_files（Q3-2 官方底座）、
     * doc_toolbox（Q6-1）、execute（Q2-2 / Q14-1，运行环境打开后才注册）= 15 个。 */
    private static final Set<String> EXPECTED_ALL = Set.of(
        "web_search", "read_attachment", "submit_plan", "ask_user", "save_memory", "todo_write",
        "view_skill", "read_file", "grep_files", "glob_files",
        "write_file", "edit_file", "list_files", "doc_toolbox", "convert_document", "execute",
        // 运行环境板 v2.3 三层时钟（2026-12-09）：execute 转后台后按任务号查结果（只读、与 execute 同闸）
        "job_output",
        // 三张板并行 Q6（2026-12-17）：被挡说明卡“登记用不了”工具（只读、恒注册、不弹卡）
        "report_blocked_capability",
        // 三张板并行 Q9（2026-12-17）：聊天里只读查技能库（不安装；安装走确认卡 + Q16 服务端接口）
        "search_skill_library",
        // P2 清单常驻（2026-12-20）：模型按编号读长期记忆完整卡片（只在清单模式非只读时注册）
        "memory_read",
        // 子智能体派活/收结果（执行计划 §4.5/§5.2，2026-12-19）：主助手专属，ALLOW + 全角色
        "dispatch_subagent", "wait_subagents",
        // 外接知识库（WP3，二期之二）：专家绑定生效时注册的只读检索工具
        "knowledge_search",
        // 专家团第三期（2026-12-24）：绑定团且团可用的根会话注册的派工计划工具
        "submit_team_plan");

    /** 默认装配（运行环境没开、转换没开）时管理员能看到的全部工具 */
    private static final Set<String> EXPECTED_DEFAULT;
    static {
        Set<String> names = new LinkedHashSet<>(EXPECTED_ALL);
        names.removeAll(RUNTIME_GATED);
        names.removeAll(CONVERSION_GATED);
        names.removeAll(CATALOG_GATED);
        names.removeAll(KB_GATED);
        names.removeAll(TEAM_GATED);
        EXPECTED_DEFAULT = Set.copyOf(names);
    }

    /** 成员默认视图：Q19（2026-12-16）租户作用域「高危默认仅管理员」——web_search 标灰不可用；
     *  execute 已由运行环境闸挡在外面，其余低/中风险工具成员默认全部可见。 */
    private static final Set<String> EXPECTED_MEMBER_DEFAULT;
    static {
        Set<String> names = new LinkedHashSet<>(EXPECTED_DEFAULT);
        names.remove("web_search");
        EXPECTED_MEMBER_DEFAULT = Set.copyOf(names);
    }

    private static ToolIdentity identity(int level) {
        return new ToolIdentity(1L, "000000", level, null);
    }

    /** N3 起 web_search 还要求本租户已配 key：守卫测试喂一个可用 key 的假配置服务。 */
    private static final org.dromara.common.core.service.ConfigService KEY_CONFIG =
        org.mockito.Mockito.mock(org.dromara.common.core.service.ConfigService.class);

    static {
        org.mockito.Mockito.when(KEY_CONFIG.getConfigValue(com.smartdock.assistant.engine.tools.WebSearchTools.CONFIG_KEY))
            .thenReturn("sk-guard-test");
    }

    /** 平台工具构造器只存依赖引用，其余依赖可全 null。 */
    private static ToolRegistry.ToolDeps readyDeps(Boolean memoryEnabled) {
        return readyDeps(memoryEnabled, "thread-t");
    }

    private static ToolRegistry.ToolDeps readyDeps(Boolean memoryEnabled, String threadId) {
        return readyDeps(memoryEnabled, threadId, true);
    }

    private static ToolRegistry.ToolDeps readyDeps(Boolean memoryEnabled, String threadId, boolean interactive) {
        return new ToolRegistry.ToolDeps(
            KEY_CONFIG, null, null,
            null, null, memoryEnabled, threadId, "000000", "000000", null, null, null, null,
            // 额度三级管控批 Q16=1：搜索服务表不注入（null=只读系统参数，与老版本一致）
            null,
            null,
            // 题7：read_file 构造只存根路径，不读盘
            java.nio.file.Path.of("."),
            // 题12：ask_user 只存桥引用
            null,
            // 三批③：账本 hook 测试不注入（save_memory 构造只存引用，null 不触发调用）
            null,
            // Q5：交互式会话=true；自动化/后台=false
            interactive,
            null);
    }

    /** ①清单完整：全局名字无重复，与预期全集全等；每条 spec 字段齐。 */
    @Test
    void specListCompleteAndUnique() {
        List<String> seen = new ArrayList<>();
        for (ToolRegistry.ToolSpec spec : ToolRegistry.SPECS) {
            assertNotNull(spec.behavior(), "behavior 必填");
            assertNotNull(spec.factory(), "factory 必填");
            assertTrue(spec.minRoleLevel() >= ToolIdentity.LEVEL_MEMBER, "门槛合法");
            seen.addAll(spec.toolNames());
        }
        assertEquals(seen.size(), new LinkedHashSet<>(seen).size(), "工具名全局不重复");
        assertEquals(EXPECTED_ALL, ToolRegistry.allToolNames(), "全量工具名与预期清单一致");
        // dspro P2-5 回修：全景中文元数据是第二注册点，漏写 meta 管理页会静默显示英文码——
        // 守卫逼新增工具时 SPECS 与 TOOL_META 两处同步
        assertEquals(ToolRegistry.allToolNames(), ToolRegistry.TOOL_META.keySet(), "TOOL_META 与 SPECS 工具名一一对应");
    }

    /** ②角色口径：Q19（2026-12-16）租户作用域高危工具默认仅管理员——成员不注册 web_search，
     *  其余低/中风险平台工具成员全量可见；管理员可见平台默认全量（业务面的角色裁剪仍走 SPI）。 */
    @Test
    void memberSeesDefaultToolsExceptHighRiskAndAdminSeesAll() {
        Set<String> memberNames = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_MEMBER),
            readyDeps(true), PermissionContextState.builder(), null);
        assertEquals(EXPECTED_MEMBER_DEFAULT, memberNames,
            "成员=平台默认 " + EXPECTED_MEMBER_DEFAULT.size() + " 工具（高危 web_search 仅管理员；运行环境没开，execute 不注册）");
        assertFalse(memberNames.contains("web_search"), "高危 web_search 默认仅管理员（Q19）");

        Set<String> adminNames = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true), PermissionContextState.builder(), null);
        assertEquals(EXPECTED_DEFAULT, adminNames,
            "管理员=平台默认 " + EXPECTED_DEFAULT.size() + " 工具（含 web_search）；运行环境没开，execute 不注册");
    }

    /** 总板 Q2-2 / Q4-1：运行环境默认关——没打开时，运行脚本这一枚对任何角色都不可见。 */
    @Test
    void runtimeGatedToolsStayUnregisteredByDefault() {
        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN + 5),
            readyDeps(true, "thread-runtime-off"), PermissionContextState.builder(), null);
        for (String name : RUNTIME_GATED) {
            assertFalse(names.contains(name), "运行环境没开时 " + name + " 不许注册（超级管理员也一样）");
        }
    }

    /** ②b 配置门控（二站④）：租户记忆关（null 或 false）→ save_memory 不注册。 */
    @Test
    void memoryGateCutsSaveMemoryWhenDisabled() {
        for (Boolean mem : new Boolean[] {null, false}) {
            Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
                readyDeps(mem), PermissionContextState.builder(), null);
            assertFalse(names.contains("save_memory"), "记忆关(" + mem + ")时 save_memory 不可见");
            assertEquals(EXPECTED_DEFAULT.size() - 1, names.size());
        }
    }

    /** ②c 配置门控（二站④）：联网停用 → web_search 不注册。 */
    @Test
    void webSearchGateCutsWhenThreadWebOff() {
        webOff("thread-off");
        Set<String> offNames = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true, "thread-off"), PermissionContextState.builder(), null);
        assertFalse(offNames.contains("web_search"), "显式停用的线程不可见 web_search");
        assertEquals(EXPECTED_DEFAULT.size() - 1, offNames.size(), "仅少 web_search 一枚，其余不受联网门控影响");

        Set<String> onNames = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true, "thread-never-touched"), PermissionContextState.builder(), null);
        assertTrue(onNames.contains("web_search"), "没停用过的线程默认可用（模型自主判断）");
        assertEquals(EXPECTED_DEFAULT, onNames, "默认开=平台全量（运行环境没开的那一份）");
    }

    /** 注册闸钥匙池用例：系统参数配置与搜索服务可替换（其余依赖同 readyDeps）。 */
    private static ToolRegistry.ToolDeps depsWithKeySources(ConfigService configService,
                                                            IAiSearchService searchService) {
        return new ToolRegistry.ToolDeps(
            configService, null, null,
            null, null, true, "thread-key-pool", "000000", "000000", null, null, null, null,
            searchService,
            null,
            java.nio.file.Path.of("."),
            null,
            null,
            true,
            null);
    }

    /** ②d 注册闸（2026-12-19）：系统参数 key 未配，但钥匙管理页（ai_search_service 钥匙池）
     *  配了启用的可用 BOCHA 钥匙 → 仍应注册 web_search（模型看得到工具）。
     *  探测必须走无副作用的 list（不调用 pickKey——pickKey 会推进轮询序号、改写 lastPickedId）。 */
    @Test
    void webSearchRegistersWhenOnlyKeyPoolHasUsableBochaKey() {
        ConfigService noSysKey = mock(ConfigService.class);
        IAiSearchService pool = mock(IAiSearchService.class);
        AiSearchServiceVo bocha = new AiSearchServiceVo();
        bocha.setProvider("BOCHA");
        bocha.setEnabled("1");
        bocha.setHasKey(true);
        when(pool.list("000000")).thenReturn(List.of(bocha));

        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            depsWithKeySources(noSysKey, pool), PermissionContextState.builder(), null);

        assertTrue(names.contains("web_search"),
            "系统参数未配 key、钥匙池有可用 BOCHA 钥匙时也应注册 web_search");
        assertEquals(EXPECTED_DEFAULT, names);
        verify(pool).list("000000");
        verify(pool, never()).pickKey(anyString(), anyString());
    }

    /** ②e 注册闸失败关闭：系统参数无 key 且钥匙池探测抛异常 → 不注册（不因探测失败放行）。 */
    @Test
    void webSearchGateFailsClosedWhenPoolProbeFailsAndNoSysKey() {
        ConfigService noSysKey = mock(ConfigService.class);
        IAiSearchService brokenPool = mock(IAiSearchService.class);
        when(brokenPool.list("000000")).thenThrow(new IllegalStateException("db down"));

        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            depsWithKeySources(noSysKey, brokenPool), PermissionContextState.builder(), null);

        assertFalse(names.contains("web_search"), "系统参数无 key 且钥匙池探测失败时不得注册（fail-closed）");
        assertEquals(EXPECTED_DEFAULT.size() - 1, names.size());
    }

    /** ②e2 注册闸只认启用、BOCHA、已填 key 的行：停用/无 key/别家厂商都不算可用。 */
    @Test
    void webSearchGateIgnoresDisabledKeylessAndOtherProviderRows() {
        ConfigService noSysKey = mock(ConfigService.class);
        IAiSearchService pool = mock(IAiSearchService.class);
        AiSearchServiceVo disabled = new AiSearchServiceVo();
        disabled.setProvider("BOCHA");
        disabled.setEnabled("0");
        disabled.setHasKey(true);
        AiSearchServiceVo keyless = new AiSearchServiceVo();
        keyless.setProvider("BOCHA");
        keyless.setEnabled("1");
        keyless.setHasKey(false);
        AiSearchServiceVo otherProvider = new AiSearchServiceVo();
        otherProvider.setProvider("OTHER");
        otherProvider.setEnabled("1");
        otherProvider.setHasKey(true);
        when(pool.list("000000")).thenReturn(List.of(disabled, keyless, otherProvider));

        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            depsWithKeySources(noSysKey, pool), PermissionContextState.builder(), null);

        assertFalse(names.contains("web_search"), "系统参数无 key 且池行均不可用时不得注册");
        assertEquals(EXPECTED_DEFAULT.size() - 1, names.size());
    }

    /** ②f Q5 甲：自动化/后台装配没有真人可答，ask_user 必须整枚消失，不让 run 白等。 */
    @Test
    void askUserGateCutsWhenNotInteractive() {
        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true, "thread-auto", false), PermissionContextState.builder(), null);
        assertFalse(names.contains("ask_user"), "非交互装配不注册 ask_user");
        assertEquals(EXPECTED_DEFAULT.size() - 1, names.size(), "仅少 ask_user 一枚");
    }

    /** ②g P2：memory_read 只在「记忆开 + 取用方式=清单 + 非只读」三条件同时成立时注册。 */
    @Test
    void memoryReadGateRequiresCatalogAndNotReadOnly() {
        Set<String> catalog = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            catalogDeps(true, false), PermissionContextState.builder(), null);
        assertTrue(catalog.contains("memory_read"), "清单模式非只读应注册 memory_read");

        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            catalogDeps(true, true), PermissionContextState.builder(), null).contains("memory_read"),
            "只读运行不给 memory_read（D9）");
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true), PermissionContextState.builder(), null).contains("memory_read"),
            "默认字面打分旧路不给 memory_read");
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            catalogDeps(false, false), PermissionContextState.builder(), null).contains("memory_read"),
            "记忆关时不给 memory_read");
    }

    private static ToolRegistry.ToolDeps catalogDeps(Boolean memoryEnabled, boolean readOnly) {
        return new ToolRegistry.ToolDeps(KEY_CONFIG, null, null, null, null, memoryEnabled,
            "thread-catalog", "000000", "000000", null, null, null, null, null, null,
            java.nio.file.Path.of("."), null, null, true, null,
            com.smartdock.assistant.service.AssistantConfigService.MEMORY_RECALL_CATALOG, readOnly);
    }

    /** 专家团第三期：submit_team_plan 只在回填 teamPlan 依赖且非只读时注册（默认不出现、只读运行不出现）。 */
    @Test
    void submitTeamPlanGateRequiresTeamPlanDepsAndNotReadOnly() {
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true), PermissionContextState.builder(), null).contains("submit_team_plan"),
            "未绑定/未回填团依赖时不注册 submit_team_plan");

        ToolRegistry.ToolDeps withTeam = readyDeps(true).withTeamPlan(
            new SubmitTeamPlanTools.Deps(null, "run-1"));
        assertTrue(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            withTeam, PermissionContextState.builder(), null).contains("submit_team_plan"),
            "回填团依赖且非只读时注册 submit_team_plan");

        ToolRegistry.ToolDeps withTeamReadOnly = catalogDeps(true, true).withTeamPlan(
            new SubmitTeamPlanTools.Deps(null, "run-1"));
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            withTeamReadOnly, PermissionContextState.builder(), null).contains("submit_team_plan"),
            "只读运行不注册 submit_team_plan");
    }

    /** WP3：knowledge_search 只在专家绑定生效时注册，且只读 ALLOW（默认无绑定不可见）。 */
    @Test
    void knowledgeSearchGateRequiresEffectiveBinding() {
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            readyDeps(true), PermissionContextState.builder(), null).contains("knowledge_search"),
            "无知识来源绑定时不注册 knowledge_search");

        KbBinding effective = new KbBinding(1L, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_DEGRADE, true);
        ToolRegistry.ToolDeps withKb = readyDeps(true).withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(null, 1L, effective, new KnowledgeSearchGuard(), "thread-kb"));
        Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            withKb, PermissionContextState.builder(), null);
        assertTrue(names.contains("knowledge_search"), "绑定生效时注册 knowledge_search");

        KbBinding disabled = new KbBinding(1L, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_DEGRADE, false);
        ToolRegistry.ToolDeps disabledDeps = readyDeps(true).withKnowledgeSearch(
            new KnowledgeSearchTools.Deps(null, 1L, disabled, new KnowledgeSearchGuard(), "thread-kb"));
        assertFalse(ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
            disabledDeps, PermissionContextState.builder(), null).contains("knowledge_search"),
            "绑定停用时不注册 knowledge_search");
    }

    /** ②e 权限通配三态口径（批2 glm53 P2-8 单点化）：ProviderToolRegistry 的 provider
     *  权限门共用本方法——null 拒 / 裸 * 与 *:*:* 通配放行 / 精确串才比对。 */
    @Test
    void wildcardOrContainsSemantics() {
        assertTrue(ToolRegistry.wildcardOrContains(java.util.Set.of("*:*:*"), "smartdock:task:add"), "*:*:* 超管真实形态放行");
        assertTrue(ToolRegistry.wildcardOrContains(java.util.Set.of("*"), "smartdock:task:add"), "裸 * 放行");
        assertTrue(ToolRegistry.wildcardOrContains(java.util.Set.of("smartdock:task:add"), "smartdock:task:add"), "精确串放行");
        assertFalse(ToolRegistry.wildcardOrContains(java.util.Set.of("smartdock:task:list"), "smartdock:task:add"), "无 add 且非通配拒");
        assertFalse(ToolRegistry.wildcardOrContains(null, "smartdock:task:add"), "null 拒");
        assertFalse(ToolRegistry.wildcardOrContains(java.util.Set.of(), "smartdock:task:add"), "空集拒");
    }

    /** ③权限口径守卫：读 = ALLOW，写文件三件 = ASK（坑71 回归防线：其余动作类确认卡工具
     *  只在 SPI 侧注册，不许混进平台注册表）。 */
    @Test
    void permissionMatrixMatchesSpec() {
        for (ToolRegistry.ToolSpec spec : ToolRegistry.SPECS) {
            for (String name : spec.toolNames()) {
                PermissionBehavior expected = ALWAYS_ASK_TOOLS.contains(name)
                    ? PermissionBehavior.ASK : PermissionBehavior.ALLOW;
                assertEquals(expected, spec.behavior(),
                    "平台工具 " + name + " 的权限行为应为 " + expected + "（读=不用问，写=每次都问）");
            }
        }
    }

    /** ③b 写文件拍板板 Q4-1 / Q7-1 ＋ 总板 v1.2 Q6-1 / Q14-1：平台注册表里「每次都问」的恰好是
     *  写 / 改 / 列目录 / 文档工具箱 / 运行脚本——多一个少一个都红
     *  （前端「不自动放行名单」与本名单同源，靠这条对齐）。 */
    @Test
    void askRosterIsExactlyTheWriteTools() {
        Set<String> askRoster = new LinkedHashSet<>();
        for (ToolRegistry.ToolSpec spec : ToolRegistry.SPECS) {
            if (spec.behavior() == PermissionBehavior.ASK) {
                askRoster.addAll(spec.toolNames());
            }
        }
        assertEquals(ALWAYS_ASK_TOOLS, askRoster, "平台注册表里「每次都问」的 = 写 / 改 / 列目录 / 文档工具箱 / 运行脚本，不多不少");
    }

    /** 总板 Q14-1：运行环境打开后 execute 注册，但**不建规则**——它自己在 checkPermissions 里判
     *  「危险 / 白名单外直接拒、安全才 ASK」；若建了 ASK 规则，规则会先命中，危险命令就走到确认卡了。
     *  Q19 起 execute 属高危默认仅管理员，所以用管理员身份验注册；成员在运行环境打开时仍看不到它。 */
    @Test
    void executeRegistersWhenRuntimeReadyWithoutBuildingRules() {
        com.smartdock.assistant.engine.runtime.AssistantRuntimeGate.set(true);
        try {
            Set<String> memberNames = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_MEMBER),
                readyDeps(true, "thread-runtime-member"), PermissionContextState.builder(), null);
            assertFalse(memberNames.contains("execute"), "成员默认看不到高危 execute（Q19）");
            assertTrue(memberNames.contains("job_output"), "只读 job_output 风险低，成员运行环境打开后可见");

            PermissionContextState.Builder pb = PermissionContextState.builder();
            Set<String> names = ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_ADMIN),
                readyDeps(true, "thread-runtime-on"), pb, null);
            assertTrue(names.contains("execute"), "运行环境打开后管理员能看到 execute");
            assertTrue(names.contains("job_output"), "运行环境打开后 job_output 也要注册（它和 execute 同源开门）：" + names);
            PermissionContextState state = pb.build();
            assertFalse(toolNames(state.getAskRules()).contains("execute"),
                "execute 不建 ASK 规则（否则危险命令会先命中规则、绕过工具的硬拒绝）");
            assertFalse(toolNames(state.getAllowRules()).contains("execute"),
                "execute 也不建 ALLOW 规则（不能绕过每次确认）");
        } finally {
            com.smartdock.assistant.engine.runtime.AssistantRuntimeGate.set(false);
        }
    }

    /** ③c 规则真的按 ASK 落下：注册后 ask 规则里有这些写类工具、allow 规则里没有；
     *  read_file / grep_files / glob_files 仍在 allow 一侧（只读不弹卡）。 */
    @Test
    void writeToolsLandInAskRulesOnly() {
        PermissionContextState.Builder pb = PermissionContextState.builder();
        ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_MEMBER), readyDeps(true), pb, null);
        PermissionContextState state = pb.build();
        Set<String> allow = toolNames(state.getAllowRules());
        Set<String> ask = toolNames(state.getAskRules());
        for (String name : ALWAYS_ASK_TOOLS) {
            // 被运行时闸 / 转换开关挡住的工具默认不注册，也就没有 ASK 规则可查；各自的注册用例单独验
            if (!RUNTIME_GATED.contains(name) && !CONVERSION_GATED.contains(name)) {
                assertTrue(ask.contains(name), "ask 规则缺 " + name + "（实际 ask=" + ask + "）");
            }
            assertFalse(allow.contains(name), "写类工具 " + name + " 不许出现在 allow 规则里");
        }
        for (String name : new String[] {"read_file", "grep_files", "glob_files"}) {
            assertTrue(allow.contains(name), name + " 是只读工具，应在 allow 规则里");
        }
    }

    /** ③c2 总板 Q3-2：读文件 / 搜内容 / 找文件三件是官方 FilesystemTool 上的薄壳——
     *  查的是编译产物（WorkspaceReadTools 的字节码里真的引用了官方类才算数，字符串里提到不算）。 */
    @Test
    void readToolsAreThinShellsOverTheOfficialFilesystemTool() throws Exception {
        String marker = "io/agentscope/harness/agent/tool/FilesystemTool";
        try (java.io.InputStream in = ToolRegistryGuardTest.class.getClassLoader()
                .getResourceAsStream("com/smartdock/assistant/engine/tools/WorkspaceReadTools.class")) {
            assertNotNull(in, "classpath 上找不到 WorkspaceReadTools.class");
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            assertTrue(text.contains(marker),
                "WorkspaceReadTools 没有引用官方 " + marker + "——Q3-2 定的是「官方底座 + 本仓薄壳」，不是继续自研");
        }
    }

    /** ③d 档位是「全自动」时也一样：平台注册表不按档位给写文件工具配放行规则
     *  （Q7-1「后端在全自动档下也不给它们配放行规则」；总板 Q7-1 的「自动改文件」是单独一档，见下）。 */
    @Test
    void writeToolsStayAskUnderFullAuto() {
        AssistantAutonomyHolder.set("thread-full-auto", AssistantAutonomyHolder.AUTO);
        try {
            PermissionContextState.Builder pb = PermissionContextState.builder();
            ToolRegistry.registerAll(new Toolkit(), identity(ToolIdentity.LEVEL_MEMBER),
                readyDeps(true, "thread-full-auto"), pb, null);
            PermissionContextState state = pb.build();
            Set<String> allow = toolNames(state.getAllowRules());
            for (String name : ALWAYS_ASK_TOOLS) {
                assertFalse(allow.contains(name), "全自动档下 " + name + " 仍不许进 allow 规则");
            }
        } finally {
            AssistantAutonomyHolder.set("thread-full-auto", null);
        }
    }

    /** ③e 管理页「工具闸」与工作台工具表读的是 TOOL_META：写类工具与三件只读工具的中文名必须齐
     *  （漏写 = 管理页静默显示英文码，dspro P2-5 同族）。 */
    @Test
    void writeToolMetaCarriesChineseNames() {
        assertEquals("写文件", ToolRegistry.TOOL_META.get("write_file").displayName());
        assertEquals("改文件", ToolRegistry.TOOL_META.get("edit_file").displayName());
        assertEquals("列目录", ToolRegistry.TOOL_META.get("list_files").displayName());
        assertEquals("文档工具箱", ToolRegistry.TOOL_META.get("doc_toolbox").displayName());
        assertEquals("运行脚本", ToolRegistry.TOOL_META.get("execute").displayName());
        assertEquals("搜内容", ToolRegistry.TOOL_META.get("grep_files").displayName());
        assertEquals("找文件", ToolRegistry.TOOL_META.get("glob_files").displayName());
    }

    /** PermissionContextState 的规则按工具名分组：取全部组里的工具名集合。 */
    private static Set<String> toolNames(java.util.Map<String, List<PermissionRule>> rules) {
        Set<String> names = new LinkedHashSet<>();
        for (List<PermissionRule> list : rules.values()) {
            for (PermissionRule rule : list) {
                names.add(rule.toolName());
            }
        }
        return names;
    }
}
