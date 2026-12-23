package com.smartdock.assistant.engine.core;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.DynamicSkillMiddleware;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import com.smartdock.assistant.support.ToolGateTiers;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * B 批翻译层（2026-10-27 拍板 题3=甲·官方考证吻合）：官方技能动态中间件的我们侧子类——
 * 「谁能用哪个技能」的唯一判定层。
 *
 * <p>每次模型调用重组可见技能视图：先按技能 frontmatter 的 minRole（内置门槛），
 * 再按租户工具开关矩阵的 {@code skill:<name>} 行（off=剔除；member/admin=只升不降），
 * 语义与工具行完全同构（{@link ToolRegistry#effectiveMinRoleSingle} 单一真相）。
 * 中间件实例随会话建（构造捕获该用户的 roleLevel 与建会话时刻的矩阵快照），
 * 矩阵改动经装配面指纹失效缓存会话→下一请求重建即吃到新开关（题4 甲口径：
 * 关掉的技能对<b>新对话</b>不可见，进行中对话不踢）。</p>
 *
 * <p>框架钩子即官方预留位：DynamicSkillMiddleware.filterVisible 注释原话
 * 「canary lists, environment gates」——灰度名单/环境门控正是本类做的事；
 * 可见视图内容寻址缓存由官方维护（同视图零重建），我们零缓存代码。</p>
 */
public class AssistantSkillGateMiddleware extends DynamicSkillMiddleware {

    private final int roleLevel;
    private final Map<String, String> toolGate;
    private final String tenantId;
    /** 5b 批：本租户停用遮罩集（构造时取——停用行把内置/目录层同名技能一并藏起） */
    private final Set<String> disabledIds;
    /** 平台转向 B2：本租户关闭的业务模块集（构造时取——模块关着的技能不进模型目录） */
    private final Set<String> closedModules;
    /** 作用域（Q8/Q19）：个人/团队·公司跳过角色档，但租户停用/仅管理员仍是硬底线 */
    private final String scope;
    /** 技能自助读取开关（专家模式一期）：关 = 不注册读技能工具、不拼技能目录，系统提示词原样返回 */
    private final boolean skillSelfService;

    /**
     * 仓分层栈取 {@link AssistantSkillSource}（前两层进程级共享，FileSystem 记忆化才生效；
     * 5b 批起第三层=数据库在线层，按本租户绑定）。
     * agentscope 2.0.4→2.1.0 适配：基类构造器瘦身为 (repositories, codeExecutionEnabled)——
     * toolkit 改为 per-pass 从调用方 Agent 的活体 toolkit 解析（load_skill_through_path
     * 首个 prompt pass 前自动注册，早于工具 schema 枚举），workDir 改从
     * {@code Agent.getSkillWorkDir()} 解析（我们在装配面 {@code .skillWorkDir(...)} 传进程级
     * 单根，P1-3 清理语义不变）；JVM 级兜底目录基类自建一次挂 shutdown hook，原「每实例
     * mkdtemp 无界增长」病根上游已结构性消除。
     */
    public AssistantSkillGateMiddleware(int roleLevel,
                                        Map<String, String> toolGate, String tenantId) {
        this(roleLevel, toolGate, tenantId,
            ToolGateTiers.SCOPE_TENANT);
    }

    public AssistantSkillGateMiddleware(int roleLevel, Map<String, String> toolGate,
                                        String tenantId, String scope) {
        this(roleLevel, toolGate, tenantId, scope, true);
    }

    /**
     * 专家模式一期：{@code skillSelfService=false} 的会话不装技能自助读取（自定义工具范围的专家——
     * 那个读技能工具不在可勾选的名册里，见 {@code ExpertAssemblyPolicy.skillSelfService}）。
     */
    public AssistantSkillGateMiddleware(int roleLevel, Map<String, String> toolGate,
                                        String tenantId, String scope, boolean skillSelfService) {
        // 停用集 / 模块关闭集都在构造路径取（filterVisible 禁 IO；见 filterVisibleImpl 护栏注释）
        this(AssistantSkillSource.repositories(tenantId), roleLevel, toolGate, tenantId, scope,
            DatabaseSkillRepository.disabledIds(
                tenantId == null || tenantId.isBlank() ? DatabaseSkillRepository.GLOBAL_TENANT : tenantId),
            SkillModuleGate.closedModules(
                tenantId == null || tenantId.isBlank() ? DatabaseSkillRepository.GLOBAL_TENANT : tenantId),
            skillSelfService);
    }

    /** 各集合由调用方给齐，构造路径不查库（单测用；生产走上面两条） */
    AssistantSkillGateMiddleware(List<AgentSkillRepository> repositories, int roleLevel,
                                 Map<String, String> toolGate, String tenantId, String scope,
                                 Set<String> disabledIds, Set<String> closedModules,
                                 boolean skillSelfService) {
        super(repositories, false);
        this.roleLevel = roleLevel;
        this.toolGate = toolGate;
        this.tenantId = tenantId == null || tenantId.isBlank()
            ? DatabaseSkillRepository.GLOBAL_TENANT : tenantId;
        this.scope = scope;
        this.disabledIds = disabledIds;
        this.closedModules = closedModules;
        this.skillSelfService = skillSelfService;
    }

    /**
     * 关掉技能自助读取时整段不走框架（R4-P2-2）：框架这条钩子的第一步就是把 {@code load_skill_through_path}
     * 注册进工具箱，之后再拼技能目录。只删工具不拦这一步，会留一份「目录里写着有、实际调不了」的技能清单，
     * 模型照着调只会撞出一串询问卡。系统提示词原样返回。
     */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String prompt) {
        if (!skillSelfService) {
            return Mono.justOrEmpty(prompt);
        }
        return super.onSystemPrompt(agent, ctx, prompt);
    }

    @Override
    protected List<AgentSkill> filterVisible(List<AgentSkill> raw, RuntimeContext ctx) {
        return filterVisibleImpl(raw, roleLevel, toolGate, disabledIds, closedModules, scope);
    }

    /**
     * 纯函数判定（@Tag dev 单测锚点）：按 minRole + 矩阵行过滤可见技能。
     * 静态可测——不经框架运行时，正反例直接构造 AgentSkill 断言。
     *
     * <p><b>护栏约束（三审 glm53 P2-3）</b>：本方法<b>禁抛异常、禁引入可失败 IO/查库</b>——
     * 官方基类对 filterVisible 的异常按 pass-through 全量放行处理，本方法是「谁能用哪个技能」
     * 的唯一判定层，未来扩展只允许纯内存计算；矩阵快照与停用遮罩集在构造时取得，
     * 一切可失败读取必须发生在构造路径（失败即建会话失败=关闭面）而非判定路径。</p>
     */
    static List<AgentSkill> filterVisibleImpl(List<AgentSkill> raw, int roleLevel,
                                              Map<String, String> toolGate) {
        return filterVisibleImpl(raw, roleLevel, toolGate, null);
    }

    /** 5b 批：带停用遮罩集的判定（null/空=无停用行）；停用=整技能剔除，优先于档位判定 */
    static List<AgentSkill> filterVisibleImpl(List<AgentSkill> raw, int roleLevel,
                                              Map<String, String> toolGate,
                                              Set<String> disabledIds) {
        return filterVisibleImpl(raw, roleLevel, toolGate, disabledIds, null);
    }

    /**
     * 平台转向 B2：带模块关闭集的判定（null/空=全部模块可用）。模块关着的技能等同停用
     * （整技能剔除），先于档位判定；模块集在构造路径取得，本方法仍保持纯内存计算。
     */
    static List<AgentSkill> filterVisibleImpl(List<AgentSkill> raw, int roleLevel,
                                              Map<String, String> toolGate,
                                              Set<String> disabledIds,
                                              Set<String> closedModules) {
        return filterVisibleImpl(raw, roleLevel, toolGate, disabledIds, closedModules, null);
    }

    static List<AgentSkill> filterVisibleImpl(List<AgentSkill> raw, int roleLevel,
                                              Map<String, String> toolGate,
                                              Set<String> disabledIds,
                                              Set<String> closedModules,
                                              String scope) {
        List<AgentSkill> out = new ArrayList<>(raw.size());
        for (AgentSkill s : raw) {
            if (s == null || s.getName() == null) {
                continue;
            }
            if (disabledIds != null && disabledIds.contains(s.getName())) {
                continue;
            }
            if (!SkillModuleGate.visible(AssistantSkillSource.moduleKeyOf(s), closedModules)) {
                continue;
            }
            int builtin = AssistantSkillSource.minRoleOf(s);
            int effective = ToolRegistry.effectiveMinRoleSingleForScope(
                scope, gateKey(s.getName()), builtin,
                toolGate == null ? null : toolGate.get(gateKey(s.getName())));
            if (effective >= 0 && roleLevel >= effective) {
                out.add(s);
            }
        }
        return out;
    }

    /** 矩阵行键：技能名加 skill: 前缀，与工具名/mcp: 行互不撞名（id 型消费方共用） */
    public static String gateKey(String skillName) {
        return "skill:" + skillName;
    }

    /**
     * id 型可见性判定单一真相（三审回修 P1-1，dspro/dsflash 两席共识）：注入装饰器/
     * view_skill 取正文前过同一道闸——矩阵 off/提档后，陈旧 localStorage 胶囊、
     * 模型自取两条旁路一并封死（与模型侧目录段、/skills 端点同口径）。
     */
    public static boolean visibleTo(String skillId, int roleLevel, Map<String, String> toolGate) {
        return visibleTo(skillId, roleLevel, toolGate, SkillAssets.currentTenant());
    }

    /**
     * id 型可见性判定单一真相（三审回修 P1-1，dspro/dsflash 两席共识）：注入装饰器/
     * view_skill 取正文前过同一道闸——矩阵 off/提档后，陈旧 localStorage 胶囊、
     * 模型自取等旁路一并封死（与模型侧目录段、/skills 端点同口径）。
     * 5b 批：按租户视图判定（agent 线程显式传租户——LoginHelper 在那里不可用）。
     */
    public static boolean visibleTo(String skillId, int roleLevel, Map<String, String> toolGate,
                                    String tenantId) {
        return visibleTo(skillId, roleLevel, toolGate, tenantId, null);
    }

    public static boolean visibleTo(String skillId, int roleLevel, Map<String, String> toolGate,
                                    String tenantId, String scope) {
        if (skillId == null || skillId.isBlank()) {
            return false;
        }
        for (SkillAssets.LoadedSkill s : SkillAssets.skills(tenantId)) {
            if (s.id().equals(skillId.trim())) {
                int effective = ToolRegistry.effectiveMinRoleSingleForScope(
                    scope, gateKey(s.id()), s.minRole(),
                    toolGate == null ? null : toolGate.get(gateKey(s.id())));
                return effective >= 0 && roleLevel >= effective;
            }
        }
        return false;
    }
}
