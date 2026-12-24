package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.conversion.AssistantConversionHolder;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeProbeHolder;
import com.smartdock.assistant.engine.runtime.ProcessCommandRunner;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.subagent.DispatchSubagentTools;
import com.smartdock.assistant.engine.subagent.SubagentToolDeps;
import com.smartdock.assistant.engine.subagent.WaitSubagentsTools;
import com.smartdock.assistant.engine.tools.ConvertDocumentTool;
import com.smartdock.assistant.engine.tools.JobOutputTool;
import com.smartdock.assistant.engine.tools.KnowledgeSearchTools;
import com.smartdock.assistant.engine.tools.MemoryReadTool;
import com.smartdock.assistant.engine.tools.ReportBlockedCapabilityTool;
import com.smartdock.assistant.engine.tools.RuntimeExecTool;
import com.smartdock.assistant.engine.tools.SkillLibrarySearchTool;
import com.smartdock.assistant.engine.tools.SubmitTeamPlanTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceDocTools;
import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.service.AssistantAttachmentService;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.service.AssistantMemoryTurnService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.MessageWriteService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.service.IAiSearchService;
import com.smartdock.assistant.support.AssistantWebSearchHolder;
import com.smartdock.assistant.support.ToolGateTiers;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Toolkit;
import org.dromara.common.core.service.ConfigService;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * 平台工具注册表（批3 微核心化，2026-10-18）：助手「平台自留」工具的
 * 「构造器 + 工具名清单 + 权限行为 + 角色门槛」唯一登记处。
 *
 * <p><b>批3 口径</b>：业务域工具（查任务/催办/审核/建任务等 18 个）随旧 dcs
 * 一起退役，业务能力一律走 {@link ProviderToolRegistry} 的 BizToolProvider
 * SPI（微核心提供 ToolProvider）。本表只剩 7 个平台工具：联网搜索、
 * 读附件、计划卡、TODO 清单、长期记忆、技能自取、工作区回读——全部与具体业务域无关，
 * 任何业务模块缺席都不影响其注册。</p>
 *
 * <p><b>怎么加新平台工具</b>：在 {@link #SPECS} 加一条 ToolSpec——工具类带
 * @Tool 注解的方法名全列进 toolNames，权限行为按 query=ALLOW / act=ASK
 * 分（坑71：规则键=工具方法名精确匹配，禁通配）。业务工具别来这里，
 * 去 BizToolProvider。</p>
 */
public final class ToolRegistry {

    private ToolRegistry() {
    }

    /**
     * 工具构造依赖包：工厂持有的全部 service 依赖显式集中，
     * 测试可自建假实现注入（禁 Spring 上下文也能构造注册表）。
     */
    public record ToolDeps(
        ConfigService configService,
        com.smartdock.assistant.support.AssistantPiiFilter piiFilter,
        com.smartdock.assistant.service.AssistantAttachmentService attachmentService,
        com.smartdock.assistant.engine.core.AssistantPlanSignal planSignal,
        com.smartdock.assistant.service.AssistantMemoryTurnService memoryService,
        Boolean memoryEnabled,
        String aguiThreadId,
        /** 建 agent 的生效租户（登录快照）；异步 supplier 线程无 Sa-Token，租户必须显式带进来 */
        String tenantId,
        /** 会话文件归哪个租户（＝会话行所在的租户：超管切了租户后对话，会话行落在被切到的租户下）；
         *  配置 / 额度类查询仍用 {@code tenantId}，两者只在超管切换态下不同 */
        String fileTenantId,
        com.smartdock.assistant.engine.core.AssistantTodoSignal todoSignal,
        MessageWriteService messageWriteService,
        com.smartdock.assistant.infrastructure.AssistantWebSearchQuota webSearchQuota,
        com.smartdock.assistant.service.AssistantUserQuotaService quotaService,
        /** 额度三级管控批（Q16=1）：搜索服务表——优先从这里读 key，成功搜一次给资源包估算 +1。
         *  null=不接（单测/未注入，行为与老版本一致：只读系统参数、不计资源包） */
        IAiSearchService searchService,
        /** 三审回修 P1-1：view_skill 自取过闸用的租户矩阵快照 */
        Map<String, String> toolGate,
        /** 题7 案1：驱逐中间件落盘目录（助手工作区）；read_file 只在此根下回读 */
        java.nio.file.Path workspaceRoot,
        /** 题12 案1：结构化反问桥（ask_user 挂起等用户点选） */
        com.smartdock.assistant.engine.core.AssistantAskUserBridge askUserBridge,
        /** 三批③：写操作审计挂钩（只传 hook 本身，不传任何集合——AuditScope 内含在 hook 里；
         *  null=不挂账本，测试路径。record 无重载，构造点必须回填末位实参。
         *  {@link #registerAll} 给内置工具建「按档位放行」的规则时会往这个 hook 里登记一笔） */
        com.smartdock.assistant.engine.core.AssistantActionLedgerHook actionLedger,
        /** Q5 甲：当前装配面有没有真人可答（false=自动化/后台，ask_user 不注册） */
        boolean interactive,
        /** P2：memory_read 读完整卡片（旧 19 参构造留空，默认不注册——保持旧测试/旧装配面不变） */
        AssistantMemoryService memoryReadService,
        /** P2：记忆取用方式（catalog=清单常驻 / digest=字面打分旧路） */
        String memoryRecallMode,
        /** P2 D9：只读运行不注册 memory_read */
        boolean readOnly,
        /** 子智能体派活/收结果依赖（Provider/MCP 注册完成后回填父工具快照；null=测试未接） */
        SubagentToolDeps subagent,
        /** 工作区目录键（项目工作区批次）：普通会话=aguiThreadId；项目=folder.workspace_key */
        String workspaceKey,
        /** true=项目共享工作区（配额 / 文案按项目算；归档项目由工厂侧先拦截写操作） */
        boolean projectScope,
        /** WP3：知识库检索依赖（专家绑定生效时才非空；null=不注册 knowledge_search） */
        KnowledgeSearchTools.Deps knowledgeSearch,
        /** 专家团计划依赖（绑定团且可用时才非空；null=不注册 submit_team_plan） */
        SubmitTeamPlanTools.Deps teamPlan
    ) {
        /** 兼容旧 19 参调用（默认字面打分、非只读 → memory_read 不注册，注册面与旧版一致） */
        public ToolDeps(ConfigService configService, AssistantPiiFilter piiFilter,
                        AssistantAttachmentService attachmentService, AssistantPlanSignal planSignal,
                        AssistantMemoryTurnService memoryService, Boolean memoryEnabled,
                        String aguiThreadId, String tenantId, String fileTenantId,
                        AssistantTodoSignal todoSignal, MessageWriteService messageWriteService,
                        AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService,
                        IAiSearchService searchService, Map<String, String> toolGate,
                        Path workspaceRoot, AssistantAskUserBridge askUserBridge,
                        AssistantActionLedgerHook actionLedger, boolean interactive) {
            this(configService, piiFilter, attachmentService, planSignal, memoryService, memoryEnabled,
                aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService, webSearchQuota,
                quotaService, searchService, toolGate, workspaceRoot, askUserBridge, actionLedger,
                interactive, null, AssistantConfigService.MEMORY_RECALL_DIGEST, false,
                null, aguiThreadId, false, null, null);
        }

        /** 旧 20 参兼容构造（子智能体批）：默认记忆按字面打分、非只读，workspaceKey=threadId、projectScope=false */
        public ToolDeps(
            ConfigService configService, AssistantPiiFilter piiFilter,
            AssistantAttachmentService attachmentService, AssistantPlanSignal planSignal,
            AssistantMemoryTurnService memoryService, Boolean memoryEnabled,
            String aguiThreadId, String tenantId, String fileTenantId,
            AssistantTodoSignal todoSignal, MessageWriteService messageWriteService,
            AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService,
            IAiSearchService searchService, Map<String, String> toolGate,
            Path workspaceRoot, AssistantAskUserBridge askUserBridge,
            AssistantActionLedgerHook actionLedger, boolean interactive,
            SubagentToolDeps subagent
        ) {
            this(configService, piiFilter, attachmentService, planSignal, memoryService, memoryEnabled,
                aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService, webSearchQuota,
                quotaService, searchService, toolGate, workspaceRoot, askUserBridge, actionLedger,
                interactive, null, AssistantConfigService.MEMORY_RECALL_DIGEST, false,
                subagent, aguiThreadId, false, null, null);
        }

        /** 记忆批 22 参兼容构造：显式 memory_read 三参，子智能体/工作区走默认 */
        public ToolDeps(
            ConfigService configService, AssistantPiiFilter piiFilter,
            AssistantAttachmentService attachmentService, AssistantPlanSignal planSignal,
            AssistantMemoryTurnService memoryService, Boolean memoryEnabled,
            String aguiThreadId, String tenantId, String fileTenantId,
            AssistantTodoSignal todoSignal, MessageWriteService messageWriteService,
            AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService,
            IAiSearchService searchService, Map<String, String> toolGate,
            Path workspaceRoot, AssistantAskUserBridge askUserBridge,
            AssistantActionLedgerHook actionLedger, boolean interactive,
            AssistantMemoryService memoryReadService, String memoryRecallMode, boolean readOnly
        ) {
            this(configService, piiFilter, attachmentService, planSignal, memoryService, memoryEnabled,
                aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService, webSearchQuota,
                quotaService, searchService, toolGate, workspaceRoot, askUserBridge, actionLedger,
                interactive, memoryReadService, memoryRecallMode, readOnly,
                null, aguiThreadId, false, null, null);
        }

        /** 旧 25 参兼容构造（WP3 前）：knowledge_search 依赖默认 null */
        public ToolDeps(
            ConfigService configService, AssistantPiiFilter piiFilter,
            AssistantAttachmentService attachmentService, AssistantPlanSignal planSignal,
            AssistantMemoryTurnService memoryService, Boolean memoryEnabled,
            String aguiThreadId, String tenantId, String fileTenantId,
            AssistantTodoSignal todoSignal, MessageWriteService messageWriteService,
            AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService,
            IAiSearchService searchService, Map<String, String> toolGate,
            Path workspaceRoot, AssistantAskUserBridge askUserBridge,
            AssistantActionLedgerHook actionLedger, boolean interactive,
            AssistantMemoryService memoryReadService, String memoryRecallMode, boolean readOnly,
            SubagentToolDeps subagent, String workspaceKey, boolean projectScope
        ) {
            this(configService, piiFilter, attachmentService, planSignal, memoryService, memoryEnabled,
                aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService, webSearchQuota,
                quotaService, searchService, toolGate, workspaceRoot, askUserBridge, actionLedger,
                interactive, memoryReadService, memoryRecallMode, readOnly,
                subagent, workspaceKey, projectScope, null, null);
        }

        /** 回填知识库检索依赖（其余字段原样） */
        public ToolDeps withKnowledgeSearch(KnowledgeSearchTools.Deps knowledgeSearch) {
            return new ToolDeps(configService, piiFilter, attachmentService, planSignal, memoryService,
                memoryEnabled, aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService,
                webSearchQuota, quotaService, searchService, toolGate, workspaceRoot, askUserBridge,
                actionLedger, interactive, memoryReadService, memoryRecallMode, readOnly,
                subagent, workspaceKey, projectScope, knowledgeSearch, teamPlan);
        }

        /** 回填专家团计划依赖（其余字段原样） */
        public ToolDeps withTeamPlan(SubmitTeamPlanTools.Deps teamPlan) {
            return new ToolDeps(configService, piiFilter, attachmentService, planSignal, memoryService,
                memoryEnabled, aguiThreadId, tenantId, fileTenantId, todoSignal, messageWriteService,
                webSearchQuota, quotaService, searchService, toolGate, workspaceRoot, askUserBridge,
                actionLedger, interactive, memoryReadService, memoryRecallMode, readOnly,
                subagent, workspaceKey, projectScope, knowledgeSearch, teamPlan);
        }
    }

    /**
     * 一条注册项：一个工具类（可含多个 @Tool 方法）。
     *
     * @param toolNames   该类全部 @Tool 方法名（权限规则逐名生成）
     * @param behavior    权限行为：查询类 ALLOW 直过；动作类 ASK 进 HITL 确认卡
     * @param minRoleLevel 角色门槛（低于此等级不注册 schema——模型不可见）
     * @param factory     构造器引用（每会话 new，身份随构造器进，禁 static holder）
     * @param gate        配置门控（null=恒注册；二站④：save_memory 仅租户开记忆时注册）
     */
    public record ToolSpec(
        Set<String> toolNames,
        PermissionBehavior behavior,
        int minRoleLevel,
        BiFunction<ToolIdentity, ToolDeps, Object> factory,
        Predicate<ToolDeps> gate,
        /**
         * true=这条工具自己判「问还是拒」（{@code ToolBase.checkPermissions}），注册时<b>不建规则</b>：
         * 危险 / 白名单外的命令在确认卡出现之前就 DENY（写文件总板 v1.2 Q14-1 的 execute 用这条）。
         * 默认 false=照旧按 behavior 建 ALLOW / ASK 规则。
         */
        boolean ownPermissionCheck
    ) {
        /** 老写法（五参）：行为按 behavior 建规则 */
        public ToolSpec(Set<String> toolNames, PermissionBehavior behavior, int minRoleLevel,
                        BiFunction<ToolIdentity, ToolDeps, Object> factory,
                        Predicate<ToolDeps> gate) {
            this(toolNames, behavior, minRoleLevel, factory, gate, false);
        }
    }

    /** 全部平台工具的唯一清单（顺序即注册顺序，新增工具只改这里；守卫测试直读）。 */
    public static final List<ToolSpec> SPECS = List.of(
        // 联网搜索（默认可用；2026-12-19 起输入框不再提供手动开关）：本租户已配置可用搜索 key
        // （系统参数或钥匙管理页 ai_search_service 钥匙池任一有可用 BOCHA key）才注册 schema
        // （不满足=模型看不见）；旧客户端/脚本显式 webSearchEnabled=false 仍由
        // AssistantWebSearchHolder 记停用；工具内保留 DISABLED 兜底处理会话期间 key 被清空。
        // 执行链再过日配额闸（单人覆盖>租户默认 20 次/天，上游失败补偿）
        new ToolSpec(Set.of("web_search"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.WebSearchTools(id, d.configService(), d.piiFilter(),
                d.webSearchQuota(), d.quotaService()).searchService(d.searchService())
                .ledgerTenantId(d.fileTenantId()),
            d -> com.smartdock.assistant.engine.tools.WebSearchTools.shouldRegisterWebSearch(
                AssistantWebSearchHolder.isOn(d.aguiThreadId()), d.tenantId(),
                () -> com.smartdock.assistant.engine.tools.WebSearchTools.readTenantKey(d.configService(), d.tenantId()),
                d.searchService())),
        // 专家知识库检索（WP3，二期之二）：只读查询工具，仅当专家冻结快照带生效的知识来源绑定
        // 时注册；连接 / 库范围 / topK / 阈值 / 故障策略由绑定注入，模型只能传 query。
        new ToolSpec(Set.of("knowledge_search"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new KnowledgeSearchTools(id, d.knowledgeSearch()),
            d -> d.knowledgeSearch() != null && d.knowledgeSearch().binding() != null
                && d.knowledgeSearch().binding().effective()),
        // 会话附件：全角色可用（只读自己会话的文件；threadId 随 agent 会话绑定；
        // G5 批G：出口统一 secureJson（PII+注入打标），piiFilter 不再单独注入）
        new ToolSpec(Set.of("read_attachment"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.AttachmentTools(id, d.aguiThreadId(),
                d.attachmentService()), null),
        // 计划卡（二站③ AU-51）：全角色可用——纯信号展示无副作用，模型按提示词
        // 触发规则调用，enricher 转 plan CUSTOM 帧，前端 PlanCard 三按钮
        new ToolSpec(Set.of("submit_plan"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.PlanTools(id, d.planSignal(), d.aguiThreadId()), null),
        // 结构化反问（题12 案1 2026-10-31）：只读工具、全角色可用；用户点选后结果作为工具结果
        // 返回模型继续跑（卡走 CUSTOM ask_user 帧，作答走独立端点，不进 HITL resume）
        new ToolSpec(Set.of("ask_user"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.AskUserTools(d.askUserBridge(), d.tenantId(),
                id.getUserId(), d.aguiThreadId()), d -> d.interactive()),
        // TODO 清单（ZCode 对齐 Q2，批A）：全角色可用——整表替换式工作计划，
        // 落会话行 todo_items 列 + enricher 转 todo CUSTOM 帧，前端 StatPanel 分区
        new ToolSpec(Set.of("todo_write"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.TodoTools(id, d.todoSignal(),
                d.messageWriteService(), d.aguiThreadId()), null),
        // 长期记忆（二站④ AU-53）：仅租户 memoryEnabled='1' 时注册——
        // 未开启租户模型不可见 save_memory，也拿不到记忆注入（工厂侧同开关）
        // 三批③（2026-11-01）：save_memory 挂动作账本（平台放行 release_mode=allow）
        new ToolSpec(Set.of("save_memory"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.MemoryTools(id, d.memoryService(), d.actionLedger(), d.aguiThreadId()),
            d -> Boolean.TRUE.equals(d.memoryEnabled())),
        // 读长期记忆完整卡片（P2 清单常驻，2026-12-20）：只在「租户开记忆 + 取用方式=清单 + 非只读」
        // 时注册；只读运行（自动化/后台）保持旧字面打分路径且不给 memory_read（D9）
        new ToolSpec(Set.of("memory_read"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new MemoryReadTool(id, d.memoryReadService()),
            d -> Boolean.TRUE.equals(d.memoryEnabled())
                && AssistantConfigService.MEMORY_RECALL_CATALOG.equals(d.memoryRecallMode())
                && !d.readOnly()),
        // 技能自取（五需求批 R1，2026-10-13）：全角色注册；目录按角色裁剪+体内 minRole 兜底
        new ToolSpec(Set.of("view_skill"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new com.smartdock.assistant.engine.tools.SkillTools(id, d.toolGate()), null),
        // 读三件（写文件总板 v1.2 Q3-2，2026-12-06）：官方 FilesystemTool 上的薄壳——分页 / 条数上限 /
        // 返回格式用官方实现，本仓只补官方没有的两样：边界（SessionFilesystem：真实路径核验 ＋ 会话锁）
        // 与壳（一条注册项一个工具，管理页才能一件一行分别收紧）。
        // read_file 的名字必须与驱逐中间件占位文案里的工具名对齐，否则模型会按提示词去调一个不存在的工具。
        new ToolSpec(Set.of("read_file"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceReadTools.ReadFileOnly(workspaceReadTools(id, d)), null),
        new ToolSpec(Set.of("grep_files"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceReadTools.GrepFilesOnly(workspaceReadTools(id, d)), null),
        new ToolSpec(Set.of("glob_files"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceReadTools.GlobFilesOnly(workspaceReadTools(id, d)), null),
        // 会话文件三件（写文件拍板板 Q3-2 / Q4-1 / Q7-1，2026-12-04）：写 / 改 / 列目录。
        // 权限一律 ASK——列目录也是（板上「登记表加三条（权限：每次都问）」原文照做）；
        // 前端 autoOk 另有不自动放行名单（hitlAuto.ts），全自动档也不跳卡。
        // 留底目录在会话文件夹外面，store 由「会话文件夹」反推工作区根（WorkspacePaths.baseOf）。
        new ToolSpec(Set.of("write_file"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceWriteTools.WriteFileOnly(workspaceWriteTools(id, d)), null),
        new ToolSpec(Set.of("edit_file"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceWriteTools.EditFileOnly(workspaceWriteTools(id, d)), null),
        new ToolSpec(Set.of("list_files"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceWriteTools.ListFilesOnly(workspaceWriteTools(id, d)), null),
        // 文档工具箱（写文件总板 v1.2 Q1-2 / Q6-1 / Q10-2 / Q11-1，2026-12-06）：看结构 / 读文字 / 改一列 / 替换文字 /
        // 原样另存 / 存成 Word——不靠 Docker，在后端自己的进程里处理 Excel / Word / PPT / PDF。
        // 权限 ASK：板上「工具箱每次都问」——看结构也出确认卡。上传的原件只读，改完一律另存成「原名-改动说明」。
        // 限时（默认 60 秒）是系统参数，只在建 agent 的这条路上读一次（AssistantDocWorkLimits）。
        new ToolSpec(Set.of("doc_toolbox"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WorkspaceDocTools(id, workspaceStore(d, id), d.actionLedger(), d.aguiThreadId(),
                AssistantDocWorkLimits.read(d.configService(), d.tenantId())), null),
        // 文档转换（Docker 转换运行时设计页第一期，2026-12-06）：只下单，后台工人转；结果另存新文件。
        // 默认关（assistant.conversion.enabled=false），关着时不注册——用户不会看到一个永远失败的按钮。
        new ToolSpec(Set.of("convert_document"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new ConvertDocumentTool(
                d.fileTenantId(), id.getUserId(), d.aguiThreadId()),
            d -> AssistantConversionHolder.visible()),
        // 跑脚本（写文件总板 v1.2 Q2-2 / Q14-1 / STEP 6，2026-12-06）：只有超管打开「运行环境」且三步全绿
        // 才注册（gate 读 AssistantRuntimeGate）。ownPermissionCheck=true：白名单 / 危险名单在
        // checkPermissions 里就判，命中直接 DENY——确认卡不会出现（A30 / A31）；安全命令才 ASK。
        new ToolSpec(Set.of("execute"),
            PermissionBehavior.ASK, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new RuntimeExecTool(
                workspaceStore(d, id),
                d.actionLedger(), d.aguiThreadId(),
                AssistantRuntimeLimits.read(d.configService(), d.tenantId()),
                new ProcessCommandRunner(),
                AssistantRuntimeProbeHolder::probe,
                RuntimeConfig.dockerBin()),
            d -> AssistantRuntimeGate.ready(),
            true),
        // 登记用不了（三张板并行 Q6，2026-12-17）：只读当前运行环境状态并落一条被挡登记，
        // 不执行任何脚本/文件操作；恒注册（没有运行环境时正好要登记），权限 ALLOW、不弹卡。
        new ToolSpec(Set.of("report_blocked_capability"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new ReportBlockedCapabilityTool(id, d), null),
        // 技能库只读查询（三张板并行 Q9，2026-12-17）：模型没有安装权限，只查不装；
        // 安装必须由用户确认后、前端以当前用户身份调 Q16 服务端接口。只读 ALLOW 全角色。
        new ToolSpec(Set.of("search_skill_library"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new SkillLibrarySearchTool(id), null),
        // 查后台脚本结果（运行环境与工具链板 v2.3「三层时钟」决定①，2026-12-09）：
        // execute 跑超过前台 120 秒会转后台返任务号，模型用本工具按任务号查进度 / 结果。
        // 只读、不弹卡；可用条件与 execute 同源（没有运行环境就没有后台任务可查）。
        new ToolSpec(Set.of("job_output"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new JobOutputTool(d.aguiThreadId()),
            d -> AssistantRuntimeGate.ready(), false),
        // 子智能体派活/收结果（执行计划 §4.5/§5.2，2026-12-19）：主助手专属，子体 toolkit 不注册。
        // 两者权限一律 ALLOW + 全角色门槛——gate 在工具体内按名字/权限/并发/租户开关判定，不弹确认卡；
        // 可见性仍受租户工具档位（toolGate）与父装配快照约束。
        new ToolSpec(Set.of("dispatch_subagent"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new DispatchSubagentTools(
                d.subagent() == null ? null : d.subagent().dispatcher(),
                d.subagent() == null ? null : d.subagent().defCatalog(),
                d.subagent() == null ? null : d.subagent().context()),
            null),
        new ToolSpec(Set.of("wait_subagents"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new WaitSubagentsTools(
                d.subagent() == null ? null : d.subagent().dispatcher(),
                d.subagent() == null ? null : d.subagent().context()),
            null),
        // 专家团主理人派工计划（第三期，计划 §7.4）：只在绑定团且团可用的根会话注册（gate 由工厂回填
        // teamPlan 依赖控制）；不受主理人专家白名单裁剪（工厂裁剪后 retainImplicit 补回）；子体安全带不含它。
        new ToolSpec(Set.of("submit_team_plan"),
            PermissionBehavior.ALLOW, ToolIdentity.LEVEL_MEMBER,
            (id, d) -> new SubmitTeamPlanTools(
                d.teamPlan() == null ? null : d.teamPlan().runService(), id, d.aguiThreadId(),
                d.teamPlan() == null ? null : d.teamPlan().parentRunId()),
            d -> d.teamPlan() != null && !d.readOnly())
    );

    /** 写 / 改 / 列目录三件共用（Q3-2 登记表三条：管理页各占一行，档位可分别收紧）。 */
    private static WorkspaceWriteTools workspaceWriteTools(
            ToolIdentity id, ToolDeps d) {
        return new WorkspaceWriteTools(id, workspaceStore(d, id),
            d.actionLedger(), d.aguiThreadId());
    }

    /** 读三件共用：与写三件是同一个会话文件夹的同一个 store（锁、租户口径全部一致）。 */
    private static WorkspaceReadTools workspaceReadTools(
            ToolIdentity id, ToolDeps d) {
        return new WorkspaceReadTools(workspaceStore(d, id));
    }

    /** 从 ToolDeps 建本会话工作区 store（项目任务走项目共享目录） */
    private static WorkspaceStore workspaceStore(ToolDeps d, ToolIdentity id) {
        return workspaceStore(d.workspaceRoot(), d.fileTenantId(), id.getUserId(), d.aguiThreadId(),
            d.workspaceKey(), d.projectScope());
    }

    /**
     * 本会话的工作区 store（项目工作区批次）：读三件、写三件、动手之前的闸（{@link AssistantToolGuardMiddleware}）
     * 共用这一个口径。{@code workspaceKey} 普通会话=threadId、项目=项目共享目录键；{@code projectScope=true}
     * 时配额按项目总量算（含子体）。留底目录在工作区外面的兄弟树，store 由「工作区目录」反推工作区根。
     */
    public static WorkspaceStore workspaceStore(Path threadWorkspace, String fileTenantId, Long userId,
                                                String threadId, String workspaceKey, boolean projectScope) {
        return new WorkspaceStore(WorkspacePaths.baseOf(threadWorkspace), fileTenantId, userId,
            workspaceKey, threadId, projectScope);
    }

    /** 旧 4 参兼容重载：workspaceKey=threadId、projectScope=false（普通会话 / 旧测试） */
    public static WorkspaceStore workspaceStore(Path threadWorkspace, String fileTenantId, Long userId,
                                                String threadId) {
        return workspaceStore(threadWorkspace, fileTenantId, userId, threadId, threadId, false);
    }

    /** 权限通配三态口径单点(批2 glm53 P2-8 收敛): null 拒; 裸 * / *:*:* / 精确串 放行。
     *  ProviderToolRegistry 的 provider 权限门引用本方法, 口径演进只改这一处。 */
    public static boolean wildcardOrContains(java.util.Set<String> menuPermissions, String requiredPermission) {
        return menuPermissions != null
            && (menuPermissions.contains("*:*:*")
                || menuPermissions.contains("*")
                || menuPermissions.contains(requiredPermission));
    }

    /**
     * 按角色注册全部达标工具并同步生成权限规则（注册与规则同循环=零第二真相）。
     *
     * @param toolGate 批1 Q1=B：租户级工具档位覆盖（工具名→off/member/admin；null/空=内置门槛）
     * @return 实际注册成功的工具名集合（守卫断言用）
     */
    public static Set<String> registerAll(Toolkit toolkit, ToolIdentity identity, ToolDeps deps,
                                          PermissionContextState.Builder pb,
                                          Map<String, String> toolGate) {
        return registerAll(toolkit, identity, deps, pb, toolGate,
            ToolGateTiers.SCOPE_TENANT);
    }

    /**
     * 作用域版注册（Q8/Q19）：个人 / 团队·公司跳过角色档、平台内置全开；租户显式
     * off/admin 仍硬底线，关闭模块与危险写确认不在本方法范围。
     */
    public static Set<String> registerAll(Toolkit toolkit, ToolIdentity identity, ToolDeps deps,
                                          PermissionContextState.Builder pb,
                                          Map<String, String> toolGate, String scope) {
        Set<String> registered = new LinkedHashSet<>();
        for (ToolSpec spec : SPECS) {
            int minRole = effectiveMinRoleForScope(spec, toolGate, scope);
            if (minRole < 0 || identity.getRoleLevel() < minRole) {
                continue;
            }
            if (spec.gate() != null && !spec.gate().test(deps)) {
                continue;
            }
            Object tool = spec.factory().apply(identity, deps);
            if (tool instanceof io.agentscope.core.tool.AgentTool agentTool) {
                // 自定义 ToolBase（execute）：它自己实现 checkPermissions，必须按 AgentTool 注册
                toolkit.registerAgentTool(agentTool);
            } else {
                toolkit.registerTool(tool);
            }
            for (String name : spec.toolNames()) {
                if (spec.ownPermissionCheck()) {
                    // 工具自己在 checkPermissions 里判「问还是拒」——这里不建规则，
                    // 否则 ASK 规则会先于工具判定命中，危险命令就走到确认卡了
                    registered.add(name);
                    continue;
                }
                PermissionRule rule = new PermissionRule(name, "", spec.behavior(), "smartdock-assistant");
                if (spec.behavior() == PermissionBehavior.ASK
                    && AssistantAutonomyHolder.fileAutoAllows(deps.aguiThreadId(), name)) {
                    // 第四档「自动改文件」（写文件总板 v1.2 Q7-1）：只把写 / 改文件建规则时直接放行
                    // （自动留底、可撤回）；其它动作、其它档位一个字不变
                    pb.addAllowRule(name, rule);
                    // 账本也得知道这一笔是「档位自动放行」：审计快照只收业务工具，
                    // 内置工具不登记就会在审计页记成「确认后执行」（glm54 P1-2）
                    if (deps.actionLedger() != null) {
                        deps.actionLedger().markAutoAllowedAtBuild(name);
                    }
                } else if (spec.behavior() == PermissionBehavior.ASK) {
                    pb.addAskRule(name, rule);
                } else {
                    pb.addAllowRule(name, rule);
                }
                registered.add(name);
            }
        }
        return registered;
    }

    /**
     * 批1 Q1=B（2026-10-21）：租户级工具档位单点判定——注册面/目录/全景三面共用。
     * 覆盖值 off=-1（彻底关闭，模型不可见）；member/admin=门槛只升不降
     * （内置门槛高的工具如管理员专用项，租户配 member 也不能降到全员）；
     * 未配置/非法值/空表=内置门槛不变。多工具 spec 全量聚合取最严（G1 遗留#1）：
     * 任一 off→整组关；否则取命中档位最高者——不再依赖 Set 迭代序的"先命中"。
     */
    public static int effectiveMinRole(ToolSpec spec, java.util.Map<String, String> toolGate) {
        int strictest = ToolIdentity.LEVEL_MEMBER;
        for (String name : spec.toolNames()) {
            String v = toolGate == null ? null : toolGate.get(name);
            int single = effectiveMinRoleSingle(name, spec.minRoleLevel(), v);
            if (single < 0) {
                return -1;
            }
            strictest = Math.max(strictest, single);
        }
        return strictest;
    }

    /**
     * 单键档位核心（B 批 2026-10-27 抽出）：off=-1；member/admin 与内置门槛取 max（只升不降）；
     * 未配置/非法值=内置门槛。工具（矩阵行）与技能（skill:&lt;name&gt; 行）共用此函数=
     * 两类对象的开关语义单一真相，演进只改这一处。
     *
     * <p>2026-12-16 一致性预审修正：TOOL_META.riskLevel=high 的工具在租户作用域未配置覆盖时
     * 默认仅管理员（有效档=2），管理员显式保存 member 后降为成员可用；技能键不在 TOOL_META 中，
     * 不受影响。</p>
     */
    public static int effectiveMinRoleSingle(String key, int builtinLevel, String override) {
        return ToolGateTiers.minRole(
            ToolGateTiers.SCOPE_TENANT, builtinLevel, override,
            highRisk(key));
    }

    /** 高危风险判定：只认元数据 riskLevel=high（web_search / execute），未登记工具按非高危保守。 */
    static boolean highRisk(String toolName) {
        ToolMeta meta = TOOL_META.get(toolName);
        return meta != null && "high".equals(meta.riskLevel());
    }

    /**
     * 带作用域的单键档位（2026-12-16 Q8/Q19）：个人 / 团队·公司跳过角色档、平台内置全开，
     * 但租户显式「停用 / 仅管理员」仍是硬底线；租户作用域与 {@link #effectiveMinRoleSingle} 同口径。
     */
    public static int effectiveMinRoleSingleForScope(String scope, String key, int builtinLevel, String override) {
        return ToolGateTiers.minRole(scope, builtinLevel, override,
            highRisk(key));
    }

    /** 多工具 spec 聚合的作用域版（规则同 {@link #effectiveMinRole(ToolSpec, Map)}，角色档按作用域）。 */
    public static int effectiveMinRoleForScope(ToolSpec spec, Map<String, String> toolGate, String scope) {
        int strictest = ToolIdentity.LEVEL_MEMBER;
        for (String name : spec.toolNames()) {
            String v = toolGate == null ? null : toolGate.get(name);
            int single = effectiveMinRoleSingleForScope(scope, name, spec.minRoleLevel(), v);
            if (single < 0) {
                return -1;
            }
            strictest = Math.max(strictest, single);
        }
        return strictest;
    }

    /** 全量工具名（不分角色，守卫测试比对用）。 */
    public static Set<String> allToolNames() {
        Set<String> names = new LinkedHashSet<>();
        for (ToolSpec spec : SPECS) {
            names.addAll(spec.toolNames());
        }
        return names;
    }

    /**
     * 工具名 → 场景类别（运行环境与文档工具链板 R4-1，2026-12-08）：
     * 工具面按场景裁剪时「谁属于哪一类」的唯一口径，{@link ToolScenePolicy}、管理页
     * tool-scene 端点与前端镜像共用这一份。类别只有三种：
     * {@code execute}=跑脚本；{@code file}=文件与文档（读 / 写 / 列 / 工具箱 / 转换 / 附件）；
     * {@code interactive}=其余（聊天、清单、计划、反问、记忆、技能）。
     * 名册外的名字不在表里（查不到 = 不参与裁剪）。
     */
    public static Map<String, Set<String>> sceneCategories() {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (String name : allToolNames()) {
            out.put(name, switch (name) {
                case "execute", "job_output" -> Set.of("execute");
                case "read_attachment", "read_file", "grep_files", "glob_files", "list_files",
                     "write_file", "edit_file", "doc_toolbox", "convert_document" -> Set.of("file");
                case "dispatch_subagent", "wait_subagents" -> Set.of("interactive");
                default -> Set.of("interactive");
            });
        }
        return out;
    }

    /** 批1 Q1=B：spec 清单只读视图（toolgate 管理端合并视图用——不暴露可变 SPECS）。 */
    public static List<ToolSpec> SPECS_VIEW() {
        return List.copyOf(SPECS);
    }

    /**
     * 工具展示元数据（能力全景/管理页，批A Q4）：与 SPECS 同文件=单点注册不破。
     *
     * @param gateDesc  给管理员看的不可用原因（技术话，管理页/闸矩阵用）
     * @param riskLevel 能力风险档（low/mid/high）——管理页「一键推荐」按此 × 策略推档位；
     *                  口径：low=查询与轻量交互，mid=会落数据或改文件，high=出网/接外部服务。
     *                  注意 low <b>不等于</b>只读：这一档里混着轻量写入与交互（todo_write 写待办、
     *                  report_blocked_capability 记能力缺口、memory_read 更新最后使用时间、ask_user / submit_plan
     *                  改会话状态）；要判「只读」用 AssistantAgentFactory.PLATFORM_READ_ONLY_TOOLS（专家「仅只读」走它）
     * @param userDesc  给成员看的一句话（工作台设置页工具表第二行，2026-11-05 题3 甲）：
     *                  只说「它是干什么的」，不写内部键名/注册条件；与 gateDesc 一样是
     *                  展示层文案，不改模型行为
     */
    public record ToolMeta(String displayName, String category, int station, String gateDesc,
                           String riskLevel, String userDesc) {
    }

    /**
     * 工具名 → 中文展示元数据。gateDesc 空=恒可用；save_memory 随租户记忆开关注册；
     * web_search 默认可用，租户无可用 key 时不注册（输入框已无手动开关）。
     */
    public static final java.util.Map<String, ToolMeta> TOOL_META = java.util.Map.ofEntries(
        java.util.Map.entry("web_search", new ToolMeta("联网搜索", "查询", 1, "租户未配可用 key 时不注册", "high", "查资料、核实时效信息（每天有次数上限）")),
        Map.entry("knowledge_search", new ToolMeta("查询知识库", "查询", 1, "专家绑定知识库后可用", "low", "查专家绑定的知识库资料并给出来源")),
        java.util.Map.entry("read_attachment", new ToolMeta("读会话附件", "查询", 1, "", "low", "读你上传到本会话的文件")),
        java.util.Map.entry("submit_plan", new ToolMeta("计划卡", "交互", 2, "", "low", "把要做的事摊成一张确认卡")),
        java.util.Map.entry("ask_user", new ToolMeta("结构化反问", "交互", 2, "", "low", "缺信息时弹选项问你")),
        java.util.Map.entry("save_memory", new ToolMeta("保存长期记忆", "交互", 2, "租户开启长期记忆后", "mid", "把偏好记到跨会话")),
        Map.entry("memory_read", new ToolMeta("读长期记忆详情", "查询", 1, "租户开启长期记忆且取用方式为清单、非只读时", "low", "按编号读一条长期记忆的完整内容")),
        java.util.Map.entry("todo_write", new ToolMeta("任务清单", "交互", 3, "", "low", "在会话里维护待办")),
        java.util.Map.entry("view_skill", new ToolMeta("查看技能指引", "交互", 3, "", "low", "按需取技能说明（技能本身在技能页）")),
        java.util.Map.entry("read_file", new ToolMeta("读文件", "查询", 1, "", "low", "读本会话文件夹里的文本文件，也用来读回被归档的超长结果")),
        java.util.Map.entry("grep_files", new ToolMeta("搜内容", "查询", 1, "", "low", "在本会话文件夹里按文字内容搜索")),
        java.util.Map.entry("glob_files", new ToolMeta("找文件", "查询", 1, "", "low", "在本会话文件夹里按文件名找文件")),
        Map.entry("write_file", new ToolMeta("写文件", "写操作", 1, "", "mid", "在本会话文件夹里新建或覆盖一个纯文本文件")),
        Map.entry("edit_file", new ToolMeta("改文件", "写操作", 1, "", "mid", "精确替换本会话文件里的一段内容")),
        Map.entry("list_files", new ToolMeta("列目录", "查询", 1, "", "low", "列本会话文件夹里已有的文件")),
        Map.entry("doc_toolbox", new ToolMeta("文档工具箱", "写操作", 1, "",
            "mid", "看表格 / 文档结构，改一列、替换文字，另存新文件（原件不动）")),
        Map.entry("convert_document", new ToolMeta("转成 PDF", "执行", 1, "管理员启用文档转换、有工人在线时才可用",
            "mid", "把本会话的 PPT 转成 PDF，结果另存为新文件，原文件只读")),
        Map.entry("execute", new ToolMeta("运行脚本", "执行", 1, "管理员打开运行环境、三步检测全过后才可用",
            "high", "隔离容器跑脚本（非 root；断网 / 只读根看部署；危险命令拒绝）")),
        Map.entry("job_output", new ToolMeta("查任务结果", "查询", 1, "只有跑脚本转到后台时才有任务可查",
            "low", "查后台脚本跑到哪了、结果是什么")),
        Map.entry("report_blocked_capability", new ToolMeta("登记用不了", "交互", 2, "",
            "low", "登记这次用不了的能力，给管理员一个信号（不执行任何操作）")),
        Map.entry("search_skill_library", new ToolMeta("查询技能库", "查询", 1, "",
            "low", "查技能库里有什么可装的技能（只看，不安装）")),
        Map.entry("dispatch_subagent", new ToolMeta("派发子智能体", "交互", 2, "",
            "mid", "把独立任务交给子智能体并行执行")),
        Map.entry("wait_subagents", new ToolMeta("等待子智能体", "交互", 2, "",
            "low", "等子智能体做完并收结果")),
        Map.entry("submit_team_plan", new ToolMeta("专家团派工计划", "交互", 2, "仅在绑定专家团的会话可用",
            "low", "给专家团成员分派任务并等你确认"))
    );
}
