package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.tools.WebSearchTools;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.support.AssistantWebSearchHolder;
import com.smartdock.assistant.support.ExpertAssemblyPolicy;
import com.smartdock.assistant.support.ExpertIdParser;
import com.smartdock.assistant.support.TeamIdParser;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.model.AguiMessage;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.core.agui.runtime.AguiRuntimeContextRequest;
import io.agentscope.core.agui.runtime.AguiRuntimeContextResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.engine.security.AssistantInputGuard;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantExpertTeamService;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import com.smartdock.assistant.service.AssistantModelSettingService;
import com.smartdock.assistant.service.AssistantUserPrefService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.domain.AiConfig;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.service.IAiSearchService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * AGUI 官方身份钩子（批A Task A2；批D D2 准入闸；批G 五环链 2026-10-06）。
 *
 * <p>每个 /agui/run 请求进入框架前由此解析身份并过全链前置闸（费用发生前的
 * 全部拦截点，任何一环拒绝都不产生模型成本）：</p>
 * <ol>
 *   <li>身份：Authorization Bearer → Sa-Token（拿不到=401，绝不 null→ANON 共享会话）；</li>
 *   <li>权限补审 P1-2（2026-10-12 用户点名补审）：角色须持有 smartdock:assistant:use——
 *       与 REST 面同口径，未开通助手的角色（发布人/领导/协调等）持合法 token 也不再放行；</li>
 *   <li>G4 输入体积闸（16K，本地零成本最先跑）；</li>
 *   <li>G1 租户开关闸（未开通=403 人话；PG 不可读=503 降级拒绝）；</li>
 *   <li>G5 日限额（回合 INCR+比限 / 租户日预算=账本真值直查）——后续环节异常补偿回退；</li>
 *   <li>D2 准入闸（Redis 滑窗活跃双限）。</li>
 * </ol>
 * <p>全环过后落 G2 持久化（thread 归属首绑 + run 登记 + user 消息）：归属冲突=403
 * 并补偿回合；PG 闪断=降级继续对话（历史缺失可容忍，§6.1），绝不让记录故障拖死对话。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantRuntimeContextResolver implements AguiRuntimeContextResolver {

    private final AssistantAdmissionGate admissionGate;
    private final AssistantConfigService configService;
    private final AssistantInputGuard inputGuard;
    private final AssistantDailyQuota dailyQuota;
    /** 7C-1：run 台账（一轮准入 + 三表同事务落库 + 失联收割） */
    private final RunLedgerService runLedgerService;
    /** 7C-1：会话只读（首轮判定按 thread 取会话） */
    private final ConversationQueryService conversationQueryService;
    private final AssistantUserQuotaService quotaService;
    /** ZCode 对齐 Q1（批A 2026-10-10）：首条消息后异步起标题的侧车 */
    private final com.smartdock.assistant.service.AssistantTitleService titleService;
    /** 批7 Q12-④: 模型切换失效缓存 agent（agent 按 (user,thread) 缓存且模型建时固化） */
    private final io.agentscope.spring.boot.agui.common.ThreadSessionManager threadSessionManager;
    /** 业务批4 Q1-A：白名单范围指纹比对——管理员改 switch_scope 后缓存会话下一请求即失效重建 */
    private final com.smartdock.assistant.service.AssistantModelSettingService modelSettingService;
    private final com.smartdock.assistant.service.AssistantConfigService assistantConfigService;
    /** 批A-1：压缩触发线指纹需要按当前模型窗口派生（与建侧同源解析） */
    private final com.smartdock.assistant.infrastructure.AssistantModelFactory modelFactory;
    /** N3：搜索 Key 可用性进装配指纹（管理员刚配好 Key 时缓存会话下一请求即重建） */
    private final ConfigService sysConfigService;
    /** 2026-12-19 联网搜索装配指纹：钥匙池（ai_search_service）可用性无副作用只读探测 */
    private final IAiSearchService searchService;
    /** 题8 案1（三席回修）：计划待确认态的解除口子（前端 planDecision 上报） */
    private final AssistantPlanSignal planSignal;
    /** 题2 案3（收口回修）：技能取用统计——手动胶囊选中也要记（原先只统计模型自取会漏主路径） */
    private final com.smartdock.assistant.service.AssistantSkillUsageService skillUsageService;
    /** 平台转向（2026-12-14）：模块版本进装配指纹 + 状态变化作废本会话批准代次 */
    private final ModuleGate moduleGate;
    /** D3（2026-12-16）：完全访问风险确认回执校验（full/旧 auto 必需，缺失/失效降级 ask） */
    private final AssistantFullAccessTicketService fullAccessTicketService;

    /** 专家服务（专家模式一期：每轮快照档位校验；必须注入——缺了这个 bean 启动就失败，免得用户选了专家却静默按普通会话跑；用 setter 而不用构造器，是为了既有单测的构造器调用不变） */
    private AssistantExpertService expertService;

    @org.springframework.beans.factory.annotation.Autowired
    void setExpertService(AssistantExpertService expertService) {
        this.expertService = expertService;
    }

    /** 专家团服务（专家团第三期：forwardedProps.teamId 校验与主理人解析；用 setter 保持既有单测构造器不变） */
    private AssistantExpertTeamService expertTeamService;
    /** 回答偏好服务（2026-12-25 顺手必修 6）：只用于比对装配指纹，setter 注入以保持既有单测构造器不变 */
    private AssistantUserPrefService answerPreferenceService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAnswerPreferenceService(AssistantUserPrefService answerPreferenceService) {
        this.answerPreferenceService = answerPreferenceService;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setExpertTeamService(AssistantExpertTeamService expertTeamService) {
        this.expertTeamService = expertTeamService;
    }

    /** 专家档位覆盖纯函数（专家模式一期）：快照档位非空优先，否则沿用请求上行值。 */
    static Object effectiveThinkTier(Object forwarded, String expertTier) {
        return expertTier == null || expertTier.isBlank() ? forwarded : expertTier;
    }

    /**
     * resolve() 里设置档位那一步（专家模式一期）：会话绑定专家且快照 thinkTier 非空时每轮以快照为准
     * （agent 被缓存复用的后续轮次也不被请求上行的 thinkTier 覆盖），并把快照交给后面的装配指纹复用
     * （同一次读取，不重复查库）；快照档位为空 / 未绑专家沿用请求上行值。
     *
     * @param limits 本请求生效的限额（失败收尾时按它决定要不要退日回合，与上方 catch 补偿同口径）
     */
    ExpertSnapshot applyExpertThinkTier(String tenantId, String threadId, Object forwarded,
                                        RunAgentInput input, AssistantUserQuotaService.BillingAwareLimits limits) {
        try {
            ExpertSnapshot snapshot = boundExpertSnapshot(tenantId, threadId);
            AssistantThinkingTierHolder.set(threadId, effectiveThinkTier(forwarded, tierOf(snapshot)));
            return snapshot;
        } catch (ServiceException e) {
            settleAfterSnapshotFailure(tenantId, input, limits);
            throw e;
        } catch (DataAccessException e) {
            // 与下方 persistUserSide 的专家分支同一句：数据库报错原文不往前端抛
            settleAfterSnapshotFailure(tenantId, input, limits);
            log.warn("[AssistantExpert] 取专家快照时数据库报错 tenant={} thread={}: {}", tenantId, threadId, e.toString());
            throw new ServiceException("专家配置暂不可用，请稍后重试", 503);
        }
    }

    /**
     * 取快照失败的收尾（与计划卡 409 分支同一套补偿，R4-P1-1）：这一步之前已经扣过日回合、落了 RUNNING run，
     * 先把本轮 run 条件收尾、按收尾到的行退还回合，再把原话抛给用户——否则 run 零事件挂到收割器、
     * 回合白扣、期间同会话新消息被双 RUNNING 门挡住。收尾自己出错只记日志，不把原先那句错顶掉。
     * 积分订阅没扣日回合，不退。
     */
    private void settleAfterSnapshotFailure(String tenantId, RunAgentInput input,
                                            AssistantUserQuotaService.BillingAwareLimits limits) {
        String runId = input == null ? null : input.getRunId();
        try {
            List<AssistantRun> closed = runId == null
                ? List.of() : runLedgerService.finalizeStalledRun(tenantId, runId);
            if (limits != null && !limits.creditsMode()) {
                for (AssistantRun row : closed) {
                    dailyQuota.refundTurn(row.getTenantId(), row.getUserId());
                }
            }
        } catch (RuntimeException settleEx) {
            log.warn("[AssistantExpert] 取专家快照失败后的收尾也失败了，本轮 run 交给收割器收尾 tenant={} runId={}: {}",
                tenantId, runId, settleEx.toString());
        }
    }

    /** 快照里的档位；未绑专家 / 档位为空返回 null（= 沿用请求上行值）。 */
    static String tierOf(ExpertSnapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        String tier = snapshot.thinkTier();
        return tier == null || tier.isBlank() ? null : tier;
    }

    /**
     * 读取会话绑定专家的快照；未绑专家 / 会话不存在 / 参数缺失返回 null。
     *
     * <p>读会话行遇到数据库故障按「未绑专家」继续——与改造前普通会话的降级口径一致（默认会话行为不变，
     * 板上红线）；真绑了专家的会话，后面建 agent 还会再读一次，那里失败按「建会话失败」收尾并退还回合。
     * 快照校验失败（缺失/篡改）抛业务异常 fail-closed，不在这里吞、不静默回落实时行；怎么收尾由调用方决定。</p>
     */
    ExpertSnapshot boundExpertSnapshot(String tenantId, String threadId) {
        if (expertService == null || tenantId == null || tenantId.isBlank()
            || threadId == null || threadId.isBlank()) {
            return null;
        }
        AssistantConversation conv;
        try {
            conv = conversationQueryService.conversationByThread(tenantId, threadId);
        } catch (DataAccessException e) {
            log.warn("[AssistantExpert] 读会话行遇到数据库故障，本轮按未绑定专家继续 tenant={} thread={}: {}",
                tenantId, threadId, e.toString());
            return null;
        }
        if (conv == null || conv.getExpertId() == null) {
            return null;
        }
        return expertService.verifySnapshot(tenantId, conv.getExpertId());
    }

    @Override
    public RuntimeContext resolve(AguiRuntimeContextRequest<?> request) {
        String token = extractBearerToken(request);
        if (token == null || token.isBlank()) {
            throw new ServiceException("未登录，无法使用 AI 助手", 401);
        }
        LoginUser user = LoginHelper.getLoginUser(token);
        if (user == null) {
            throw new ServiceException("登录状态无效或已过期，请重新登录", 401);
        }
        // 权限补审 P1-2（2026-10-12）：/agui/run 此前只验登录不验助手权限——未发 use 的角色
        // （发布人/领导/协调等）持合法 token 也能跑模型烧租户钱包。与 REST 面（11920/11921
        // 菜单串）同口径。注意：resolver 跑在框架流线程，Sa-Token 请求上下文已解绑
        // （E2E 实证 StpUtil 报「上下文尚未初始化」）——用 LoginUser 登录快照里的权限集判定；
        // 超管快照含 *:*:* 通配（SysPermissionServiceImpl 装载），RuoYi 体系无部分通配形态。
        // 拒绝走框架错误帧通道（同各闸），不产生模型成本
        java.util.Set<String> menuPerms = user.getMenuPermission();
        boolean assistantGranted = LoginHelper.isSuperAdmin(user.getUserId())
            || (menuPerms != null && (menuPerms.contains("*:*:*") || menuPerms.contains("smartdock:assistant:use")));
        if (!assistantGranted) {
            log.warn("[AssistantGate] 角色未开通 AI 助手, 拒绝: tenant={} userId={}", user.getTenantId(), user.getUserId());
            throw new ServiceException("您所在的角色未开通 AI 助手，如需使用请联系管理员开通", 403);
        }
        // 业务反馈批1015b Q10b（写路径口径对齐）：超管切租户后，助手读面（会话列表等 REST）
        // 已改 TenantHelper.getTenantId()（动态优先）；本 resolver 跑在框架流线程，Sa-Token
        // 请求上下文已解绑（TenantHelper.getDynamic 的 SaHolder/StpUtil 不可用），但动态租户
        // 的 Redis 键按 userId 可直读（与 setDynamic(tenantId,true) 同键）。普通用户无此键
        // → 回退登录快照租户，行为不变；读不到 Redis（异常）也回退，不让租户解析拖死对话
        String tenantId = resolveTenantId(user);
        Long userId = user.getUserId();
        RunAgentInput input = request.getInput();

        // ①G4 体积闸（本地校验最先跑，零外部依赖）
        inputGuard.validate(input);

        // ①b 子会话只读闸（WP-G 收口）：子会话 threadId（parent#sub:runId）不能直接跑 /agui/run
        // （发消息 / HITL 恢复都走这里）；必须在租户开关与回合计数之前拒绝，不产生成本
        SubagentReadOnlyGuard.assertNotSubagentThread(tenantId, input == null ? null : input.getThreadId());

        // ②G1 租户开关闸
        configService.assertOpen(tenantId);

        // ②b 用户禁用闸（业务批3-③ #16）：管理员可单独暂停某用户（覆盖行 disabled='1'），
        // 在回合计数之前拒绝——被拒请求不消耗额度；话术人话化指明联系管理员
        quotaService.assertEnabled(tenantId, userId);

        // ③G5 日限额（回合计数在此发生后，后续任一环拒绝都要补偿——被拒的回合不算数）；
        // 限额取单人生效值（覆盖行 > 租户默认，业务批3-③）
        // 业务批7 Q1：计费感知限额——积分订阅租户回合不限次（套餐积分即消耗闸）；
        // 日预算闸默认跳过，但「订阅 + 余额兜底开」时钱包会真扣钱、必须继续跑
        // （两层账本批后「钱包不动账」的前提已不成立，见 dailyBudgetApplies）；
        // 回合急停(配0)仍拦截不被套餐绕过
        AssistantConfigService.EffectiveConfig cfg = configService.effective(tenantId);
        AssistantUserQuotaService.BillingAwareLimits limits =
            quotaService.billingAwareLimits(tenantId, userId);
        // glm53 终审 P1-1 回修：订阅租户的回合急停(配0)必须仍走 tryTurn——credits 分支
        // 跳过 tryTurn 会连"limit<=0 抛 503 急停"一起跳过，刹车失效；UNLIMITED_ROUNDS
        // 在 tryTurn 内天然放行，非订阅路径行为不变
        if (!limits.creditsMode() || limits.roundLimit() <= 0) {
            dailyQuota.tryTurn(tenantId, userId, limits.roundLimit());
        }
        // ③b 个人积分闸（额度三级管控批 2026-11-26 / Q5=1 + Q9=2）：进门先拦一次，早失败体验好。
        // 不能挂在 ④ 日预算后面——积分模式下日预算整段被跳过（见下面 if），故自带「积分模式才走」。
        // 放在 tryTurn 之后、try 块之前：被拒的请求不消耗任何计数，也不需要回合补偿
        if (limits.creditsMode()) {
            quotaService.assertPersonalCredits(tenantId, userId, "进门");
        }
        // 项目工作区 Q8：本轮持久化解析出的工作区作用域（空=普通/未解析/降级），随身份桥下传给 AgentFactory
        WorkspaceScope workspaceScope = null;
        try {
            // ④G5 租户日预算（账本真值直查）。订阅 + 余额兜底时钱包会真扣钱，闸不能跳
            // （两层账本批后「钱包不动账」的前提已不成立，见 dailyBudgetApplies）
            if (AssistantUserQuotaService.dailyBudgetApplies(limits)) {
                dailyQuota.checkBudget(tenantId, cfg.dailyBudgetAmount());
            }
            // ⑤D2 准入闸（在册成员续期, 新成员判限才入册）
            admissionGate.admit(tenantId, userId);
            // ⑥G2 持久化：归属首绑 + run 登记 + user 消息（X-08 明文例外通道）；返回本轮解析出的工作区作用域
            workspaceScope = persistUserSide(tenantId, userId, input);
        } catch (RuntimeException e) {
            // 补偿只退本请求扣过的回合：credits 模式 tryTurn 已跳过，退了会误退
            // 当天早前非订阅期扣的计数（Lua 下限保护防负数，但计数方向偏松）
            if (!limits.creditsMode()) {
                dailyQuota.refundTurn(tenantId, userId);
            }
            throw e;
        }

        // 身份桥：同线程稍后的 registry 工厂 supplier（无 Sa-Token 上下文）从这里取身份；
        // threadId 一并桥给附件工具（按会话取附件，AGUI 每轮必带）；runId 桥给工厂
        // 建会话失败时的同步终局化（Q4/ISSUE-007①）；workspaceScope 桥给工厂直接建工作区（Q8）
        AssistantIdentityHolder.set(user, input == null ? null : input.getThreadId(),
            input == null ? null : input.getRunId(), workspaceScope);

        // 批8-3 回修（glm53 P1-3/dspro P2-3）：思考档/模型选择写入与缓存失效挪到全部门禁+
        // thread 归属校验之后——被拒请求（403/413/429/异主）不再污染会话级暂存，同租户伪造
        // 他人 threadId 也无法注入模型选择或打掉他人缓存会话。thinkTier 原位置同款缺陷一并后移。
        String aguiThreadId = input == null ? null : input.getThreadId();
        // Q8/Q19：作用域随本条 run 上行，必须在失效判断/指纹计算之前落 holder——否则
        // 首次请求或切换作用域的首轮仍用旧 scope 建 agent/算工具面（个人→租户切换存在放宽窗口）
        Object rawActiveScope = input == null ? null : input.getForwardedProp("activeScope");
        if (rawActiveScope == null && input != null) {
            rawActiveScope = input.getForwardedProp("active_scope");
        }
        AssistantSkillHolder.setScope(aguiThreadId, rawActiveScope);
        // 专家模式一期：每轮档位以绑定专家的发布快照为准（缓存复用轮次不被请求上行值覆盖）
        Object forwardedThinkTier = input == null ? null : input.getForwardedProp("thinkTier");
        ExpertSnapshot expertSnapshot =
            applyExpertThinkTier(tenantId, aguiThreadId, forwardedThinkTier, input, limits);
        AssistantModelChoiceHolder.set(aguiThreadId, input == null ? null : input.getForwardedProp("modelConfigId"));
        // 题10 案1（2026-10-31 反转）：联网开关逐请求上行——默认自动（模型判断），
        // 只有显式 false/0/no/off 才是「本会话停用」；缺省不改现状（旧前端不带键不会误恢复联网）
        AssistantWebSearchHolder.set(aguiThreadId, input == null ? null : input.getForwardedProp("webSearchEnabled"));
        // C 七行·提问自动继续（2026-11-06）：默认开=反问卡 5 分钟没答就按空答案收尾（模型走稳妥默认）；
        // 只有显式 false/0/no/off 才关。缺省不改现状，旧前端/自动化跑批仍是默认开。
        AssistantAskPrefHolder.set(aguiThreadId, input == null ? null : input.getForwardedProp("askAutoContinue"));
        // 题8 案1（三席回修）：计划待确认态靠用户动作解除——前端点「直接执行/改计划/取消」
        // 时随请求带 planDecision，这里清闸；不带=计划卡还挂着，写操作继续被硬拒（TTL 30 分钟兜底）
        // ②（2026-10-31）：清闸 owner 必须用 user.getTenantId() 登录快照（与 PlanTools submit
        // 的 ToolIdentity.from 同源）——不能用 resolveTenantId 的动态值：超管切换态下动态 B≠快照 A，
        // owner 匹配不上=本人清不掉只剩 TTL。该路径上游 persistUserSide 异主 403 已挡，owner 属纵深防御
        boolean planRunConfirmed = false;
        if (input != null) {
            Object planDecision = input.getForwardedProp("planDecision");
            String pd = planDecision == null ? "" : String.valueOf(planDecision).trim().toLowerCase(java.util.Locale.ROOT);
            if ("confirm".equals(pd) || "cancel".equals(pd) || "adjust".equals(pd)) {
                Object planIdRaw = input.getForwardedProp("planId");
                String planId = planIdRaw == null ? null : String.valueOf(planIdRaw).trim();
                String decision = switch (pd) {
                    case "confirm" -> "confirmed";
                    case "adjust" -> "adjusted";
                    default -> "cancelled";
                };
                boolean consumed = planSignal.decide(aguiThreadId, user.getTenantId(), userId, planId, decision);
                planRunConfirmed = "confirm".equals(pd) && consumed;
                if ("confirm".equals(pd) && !consumed) {
                    // 旧卡/第二次抢点：pending 已被另一处消费或 planId 不匹配，禁止再跑一轮。
                    // 二审回修（dspro-P1-3）：persistUserSide 已落 RUNNING run + 扣回合，这里抛错
                    // 前必须条件收尾并退还——否则该 run 零事件挂 60 秒，期间同 thread 新消息被
                    // 双 RUNNING 门挡住，用户以为系统坏了。
                    // 三审回修（dspro-P1-1）：run 行是按动态租户 tenantId 落的（见上方 persistUserSide），
                    // 这里若用登录快照 user.getTenantId()，超管切租户时恒 0 行=收尾失败；
                    // 退款同口径跳过 credits 订阅（否则会误退钱包期计数，见 resolver catch 补偿注释）。
                    java.util.List<AssistantRun> closed =
                        runLedgerService.finalizeStalledRun(tenantId, input.getRunId());
                    if (!limits.creditsMode()) {
                        for (AssistantRun row : closed) {
                            dailyQuota.refundTurn(row.getTenantId(), row.getUserId());
                        }
                    }
                    throw new ServiceException("这张计划卡已经处理过了，请刷新后再试", 409);
                }
            }
        }
        // 题9 案1：自主权档位逐请求上行（always/once/auto；非法值回落 always，不能靠伪造参数放宽）
        // 业务走向板 Q7 D3（2026-12-16）：full / 旧 auto 属完全访问档，必须带服务端签发且绑定
        // 当前租户+用户的 forwardedProps.fullAccessTicket 回执才生效；缺/过期/伪造/跨用户跨租户
        // 一律降级 ask 并 warn（不抛错，避免打断已持久化 full 的旧页面；卡面仍逐次确认）
        Object rawAutoLevel = input == null ? null : input.getForwardedProp("autoLevel");
        Object fullAccessTicket = input == null ? null : input.getForwardedProp("fullAccessTicket");
        AssistantAutonomyHolder.set(aguiThreadId,
            resolveAutoLevel(rawAutoLevel, fullAccessTicket, tenantId, userId, fullAccessTicketService));
        String effectiveAutoLevel = AssistantAutonomyHolder.level(aguiThreadId);
        // Q3-1（2026-12-10）：「计划」模式的闸——新的一条用户消息重新要求先出计划；
        // 只有用户点「确认」的那一轮续跑放行写操作（换档由 set 自己作废确认）。
        if (aguiThreadId != null) {
            if (input != null && !input.hasResume()) {
                AssistantAutonomyHolder.clearPlanConfirmed(aguiThreadId);
            }
            if (planRunConfirmed) {
                AssistantAutonomyHolder.markPlanConfirmed(aguiThreadId);
            }
        }
        // 五需求批 R1：技能选择逐请求上行（未选=不传）。与 thinkTier/model 不同，装饰器每次
        // 模型调用现读 holder——换选/摘掉下一轮即生效，无需失效缓存 agent。
        // 5b 三审回修（dspro P1-3）：判存必须带租户——本方法跑在框架流线程，Sa-Token 上下文
        // 已解绑，SkillAssets.exists 无参版会兜底 000000 视图，租户私有新增技能被当未知 id
        // 静默清除（胶囊还挂着但正文永远不注入）
        AssistantSkillHolder.set(aguiThreadId,
            input == null ? null : input.getForwardedProp("skillId"), tenantId);
        // 题2 案3 收口回修（dspro P1）：手动胶囊选中同样是「取用」——统计原先只挂模型自取
        // 工具（load_skill_through_path/view_skill），而输入框选技能才是主路径，不补这一笔
        // 管理页会恒显示「0 / 从未」。口径=一个请求记一次；与注入装饰器同过租户可见闸
        // （角色不达标/租户已关闭的技能本轮不注入，这里也不记）。
        // 三席回修（dspro P1-1）：HITL 确认/取消的补跑也走 /agui/run 且仍带 skillId，
        // 不跳过会把同一轮记成 2 次、点取消也记一次。hasResume=true 只算续跑，不算新取用。
        // 已知取舍：刷新丢卡后发新消息时，ResumeUnlockFilter 会注入 resume=cancelled，
        // 这一条新消息会少记一次（罕见恢复路径，登记为已知口径，不为此改过滤器）。
        String pickedSkill = AssistantSkillHolder.get(aguiThreadId);
        if (pickedSkill != null && AssistantSkillUsageMiddleware.shouldRecordManualPick(input != null && input.hasResume())
            && AssistantSkillGateMiddleware.visibleTo(pickedSkill,
                com.smartdock.assistant.engine.tools.ToolIdentity.from(user).getRoleLevel(),
                cfg.toolGate(), tenantId)) {
            skillUsageService.record(tenantId, user.getUserId(), pickedSkill);
        }
        // 批8-3 回修（dspro P1-1，javap 字节码实证）：agent 会话键=(复合用户"t:租户:用户", threadId)，
        // removeSession 单参版本按 ("__anon__",threadId) 查键恒 miss（原实现=死代码）——必须双参直指；
        // 「跟随默认」(声明 null)也参与差异判定（Holder.needsRebuild 已同步修），未命中返回 false 记 debug。
        // 批④：联网开关翻转同样失效缓存（工具集建时固化，不失效=关掉后模型仍带 web_search schema）
        // 业务批4 Q1-A：自选范围白名单变化同样失效（指纹比对，管理员保存后该租户所有会话
        // 下一请求即按新范围重建——不再吃满 60 分钟会话超时才生效）
        // 业务批5 Q4-A：指纹扩「助手默认指向」段（defaultAwareFingerprint 与 AgentFactory 建
        // 侧同源）——管理员换助手默认后缓存会话下一条消息即用新模型，不吃会话超时延迟
        // 业务批5 回修：组合读一次同帧取白名单+默认指向（原先两次独立 selectOne，热路径翻倍且可半新半旧）
        AssistantModelSettingService.ScopeAndDefault sd = modelSettingService.scopeAndDefault(tenantId);
        // 题9 案1：档位翻转=权限规则要重算，缓存 agent 必须重建。
        // 符合性审查（dspro P1，2026-10-31）：档位/批准代次变化属「权限面变化」——重建后
        // 新规则必须装回旧会话持久化 state（框架复用旧 state，不装=auto→always 降级失效）
        boolean autonomyChanged = AssistantAutonomyHolder.needsRebuild(aguiThreadId);
        // G1 遗留#3：工具闸/记忆/压缩配置变化同样失效重建（与 Factory 建侧同源指纹）。
        // 三审回修（dspro P1-5）：比对侧必须用 Factory 落标同款租户源（user 登录快照）——
        // 原用 resolveTenantId 的动态租户，超管切租户且两租户配置有差时每请求恒失配=空转重建。
        // 工具闸也改权限面（off 工具的 ALLOW/ASK 规则随指纹重算），同列「权限面变化」
        // 平台转向（2026-12-14）：模块版本同入指纹（与 Factory 同源），开关一次下一请求即按新工具面重建
        long moduleVersion = moduleVersion(user.getTenantId());
        boolean configChanged = AssistantModelChoiceHolder.needsConfigRebuild(aguiThreadId,
            currentAssemblyFingerprint(tenantId, user.getTenantId(), aguiThreadId, expertSnapshot,
                user.getUserId(), moduleVersion));
        boolean moduleVersionChanged = AssistantModelChoiceHolder.moduleVersionChanged(aguiThreadId, moduleVersion);
        boolean rebuildNeeded = AssistantModelChoiceHolder.needsRebuild(aguiThreadId)
            || AssistantWebSearchHolder.needsRebuild(aguiThreadId)
            || autonomyChanged
            || AssistantModelChoiceHolder.needsScopeRebuild(aguiThreadId,
                AssistantModelChoiceHolder.defaultAwareFingerprint(sd.scopeIds(), sd.defaultConfigId(),
                    sd.usableSignature(), AssistantSkillHolder.scope(aguiThreadId)))
            || configChanged;
        if (moduleVersionChanged) {
            // 计划 §3.4.3「批准代次失效」：模块开/关后，本会话旧的「始终允许」批准立即作废，
            // 重开模块也要重新确认一次（批准代次变化同时令缓存 agent 重建，规则按新工具面重算）
            AssistantAutonomyHolder.invalidateApprovals(aguiThreadId);
            log.info("[AgentRebuild] 模块状态变化，本会话批准代次已作废 thread={} moduleVersion={}",
                aguiThreadId, moduleVersion);
        }
        if (aguiThreadId != null && rebuildNeeded) {
            boolean removed = threadSessionManager.removeSession("t:" + tenantId + ":" + userId, aguiThreadId);
            if (removed) {
                log.info("[AgentRebuild] 模型选择/联网开关/自选范围变化, 失效缓存 agent 重建 thread={}", aguiThreadId);
            } else {
                log.debug("[AgentRebuild] 声明变化但无可失效缓存(首次构建/已过期) thread={}", aguiThreadId);
            }
            // P1 修复配套：权限面变化的重建置「待装规则」标记，AgentFactory 建完 agent
            // 消费并调 replacePermissionContext 把新规则装进旧会话 state
            if (autonomyChanged || configChanged || moduleVersionChanged) {
                AssistantAutonomyHolder.markRuleInstallPending(aguiThreadId);
            }
        }
        return buildRuntimeContext(tenantId, userId, effectiveAutoLevel);
    }

    /** Q19/03C P0 #5：随运行时上下文回传实际生效自动档位，前端不得在后端降级时自动确认 */
    static RuntimeContext buildRuntimeContext(String tenantId, Long userId, String effectiveAutoLevel) {
        return RuntimeContext.builder()
            .userId("t:" + tenantId + ":" + userId)
            .put("effectiveAutoLevel", effectiveAutoLevel)
            .build();
    }

    /**
     * 自主权档位服务端校验（业务走向板 Q7 D3，2026-12-16）：{@code full} 与权限面同为全放行的
     * 旧 {@code auto} 必须携带服务端签发且绑定当前租户+用户的 {@code fullAccessTicket} 回执；
     * 缺失、伪造、过期、跨用户/跨租户一律降级为先问档 {@code ask} 并 warn。其余档位原样交回
     * {@link AssistantAutonomyHolder#set} 做既有归一（非法值仍回落默认，不能借校验放宽）。
     */
    static String resolveAutoLevel(Object rawLevel, Object rawTicket, String tenantId, Long userId,
                                   AssistantFullAccessTicketService ticketService) {
        String level = rawLevel == null ? "" : String.valueOf(rawLevel).trim().toLowerCase(Locale.ROOT);
        if (!AssistantAutonomyHolder.FULL.equals(level) && !AssistantAutonomyHolder.AUTO.equals(level)) {
            return rawLevel == null ? null : String.valueOf(rawLevel);
        }
        AssistantFullAccessTicketService.TicketStatus status = ticketService == null
            ? AssistantFullAccessTicketService.TicketStatus.UNAVAILABLE
            : ticketService.check(rawTicket, tenantId, userId);
        if (status == AssistantFullAccessTicketService.TicketStatus.VALID) {
            return level;
        }
        log.warn("[AssistantAutonomy] 完全访问档缺少有效风险确认回执，降级为先问档: "
                + "autoLevel={} status={} tenant={} userId={}",
            level, status, tenantId, userId);
        return AssistantAutonomyHolder.ASK;
    }

    /**
     * 装配指纹的「联网搜索可用」位（2026-12-19）：与 ToolRegistry 的注册闸同口径——
     * 开关开着且「系统参数 key 可用」或「钥匙池（ai_search_service）有启用的可用 BOCHA 钥匙」
     * 任一成立；只读无副作用，探测异常 fail-closed。
     */
    static boolean webSearchFingerprintReady(boolean switchOn, String tenantId,
                                             ConfigService configService,
                                             IAiSearchService searchService) {
        return WebSearchTools.shouldRegisterWebSearch(
            switchOn, tenantId,
            () -> WebSearchTools.readTenantKey(configService, tenantId),
            searchService);
    }

    /**
     * 当前请求「该按什么装配」的指纹，与 AssistantAgentFactory 建侧同一公式：租户配置段 + 按本轮真正生效的
     * 模型窗口派生的压缩触发线 + 联网可用位 + 模块版本 + 专家快照段（没绑专家时为空，与改造前逐字相同）。
     *
     * @param tenantId      会话行所在的租户（动态租户；专家模型按它取，与工厂同源）
     * @param loginTenantId 登录快照租户（租户配置 / 模块版本 / 默认模型链按它取，与工厂同源）
     */
    String currentAssemblyFingerprint(String tenantId, String loginTenantId, String aguiThreadId,
                                      ExpertSnapshot expertSnapshot, long moduleVersion) {
        return currentAssemblyFingerprint(tenantId, loginTenantId, aguiThreadId, expertSnapshot, null, moduleVersion);
    }

    /** 含用户回答偏好的装配指纹（与 AssistantAgentFactory 建侧同公式）：改偏好后缓存会话下一请求即重建。 */
    String currentAssemblyFingerprint(String tenantId, String loginTenantId, String aguiThreadId,
                                      ExpertSnapshot expertSnapshot, Long userId, long moduleVersion) {
        String answerPreference = "";
        if (expertSnapshot == null && answerPreferenceService != null && userId != null) {
            try {
                String p = answerPreferenceService.answerPreference(loginTenantId, userId);
                answerPreference = p == null ? "" : p.strip();
            } catch (Exception e) {
                answerPreference = "";
            }
        }
        return AssistantModelChoiceHolder.withAnswerPreferenceSegment(
            AssistantModelChoiceHolder.withExpertSegment(
                AssistantModelChoiceHolder.assemblyFingerprint(assistantConfigService.effective(loginTenantId),
                    derivedTriggerTokens(tenantId, loginTenantId, aguiThreadId, expertSnapshot),
                    webSearchFingerprintReady(AssistantWebSearchHolder.isOn(aguiThreadId),
                        loginTenantId, sysConfigService, searchService),
                    moduleVersion),
                ExpertAssemblyPolicy.assemblyKey(expertSnapshot)),
            answerPreference);
    }

    /** 与 AssistantAgentFactory 建侧同源的压缩触发线（解析失败按兜底窗口，不阻断会话） */
    private int derivedTriggerTokens(String tenantId, String loginTenantId, String aguiThreadId,
                                     ExpertSnapshot expertSnapshot) {
        try {
            AiConfig cfg = effectiveModelConfig(tenantId, loginTenantId, aguiThreadId, expertSnapshot);
            return AssistantCompactionPolicy.deriveTriggerTokens(cfg.getContextWindow(), cfg.getMaxTokens());
        } catch (Exception e) {
            return AssistantCompactionPolicy.deriveTriggerTokens(null, null);
        }
    }

    /**
     * 本轮真正生效的模型，取法与 AssistantAgentFactory 建侧一字不差（R4-P1-2）：专家钉了模型就按专家的取
     * （会话行所在租户），否则走用户选择 / 默认链（登录快照租户）。两侧若不同源，专家钉了模型的会话
     * 每条消息都会失配重建。
     */
    com.smartdock.domain.AiConfig effectiveModelConfig(String tenantId, String loginTenantId, String aguiThreadId,
                                                       ExpertSnapshot expertSnapshot) {
        if (expertSnapshot != null && expertSnapshot.modelConfigId() != null) {
            return modelFactory.resolveConfigById(tenantId, expertSnapshot.modelConfigId());
        }
        return modelFactory.resolveConfigWithUserChoice(loginTenantId, aguiThreadId);
    }

    /** 与 AssistantAgentFactory 建侧同源的模块版本（读不出来按 -1；工具面由模块闸 fail-closed 兜住） */
    private long moduleVersion(String tenantId) {
        try {
            return moduleGate.version(tenantId);
        } catch (Exception e) {
            log.warn("[AgentRebuild] 模块状态版本读取失败，装配指纹按 -1 处理 tenant={}: {}",
                tenantId, e.getMessage());
            return -1L;
        }
    }

    /**
     * user 侧持久化：thread 首绑（异主 403）→ run 登记制 → user 消息落库。
     * 归属冲突=403 上抛（S-12）。
     *
     * <p>项目工作区（契约 §3.9 / Q8）：读 forwardedProps.folderId 经 {@link #parseFolderId(Object)}
     * 严格解析后进 {@code persistUserRound}；返回本轮解析出的工作区作用域供身份桥下传（供工厂建
     * 工作区，不再二次查库）。PG 异常时：带 folderId 一律 503 fail-closed（不静默落普通目录），
     * 仅无 folderId 的旧请求保持吞 DataAccessException 并记 WARN 降级继续。</p>
     */
    private WorkspaceScope persistUserSide(String tenantId, Long userId, RunAgentInput input) {
        if (input == null || input.getThreadId() == null) {
            return null;
        }
        Long folderId = parseFolderId(input.getForwardedProp("folderId"));
        // 专家模式一期：首条消息 forwardedProps.expertId 透传；空白 = 未携带，带了却解析不出明确 400
        //（2026-12-22 收紧：原先按未携带处理并 warn——界面显示「已选专家」而会话按普通会话跑）
        Object rawExpertId = input.getForwardedProp("expertId");
        if (ExpertIdParser.isInvalid(rawExpertId)) {
            throw new ServiceException("专家参数不合法，请重新选择专家", 400);
        }
        Long expertId = ExpertIdParser.parse(rawExpertId);
        // 专家团第三期（计划 §7.6）：forwardedProps.teamId 严格解析；带了却解析不出明确 400，
        // 不能静默按普通或单专家会话跑
        Object rawTeamId = input.getForwardedProp("teamId");
        if (TeamIdParser.isInvalid(rawTeamId)) {
            throw new ServiceException("专家团参数不合法，请重新选择专家团", 400);
        }
        Long teamId = TeamIdParser.parse(rawTeamId);
        WorkspaceScope workspaceScope = null;
        try {
            if (teamId != null) {
                Long leadExpertId = expertTeamService.bindTeam(tenantId, teamId);
                if (expertId != null && !expertId.equals(leadExpertId)) {
                    throw new ServiceException("专家团参数与专家不一致，请重新选择", 400);
                }
                expertId = leadExpertId;
            }
            String threadId = input.getThreadId();
            // ZCode 对齐 Q1：会话行不存在=首条消息，落库后触发标题侧车（AGUI 每轮重传全量
            // 历史，必须用「落库前查行」判首条，否则每轮都会重复起标题）
            boolean firstRound = conversationQueryService.conversationByThread(tenantId, threadId) == null;
            String title = firstUserText(input);
            // 当轮口径（glm53 P1-2/dsflash 同源修）：AGUI 每轮重传全量历史，
            // 只落最后一条 user 消息（本轮新增）——逐条落库会在批E 客户端上线后
            // 每轮重复入库污染会话表；与 AssistantInputGuard 同一口径。
            // 三步下沉 persistUserRound 单事务（dspro P2-8：防 PG 闪断留空壳会话）
            AguiMessage current = AssistantInputGuard.lastUserMessage(input);
            // E-3（2026-11-06）：确认/取消的 resume 轮 AGUI 会重传全量历史，尾条仍是原问题——
            // 再落一次就是库里两条一模一样的 user 行（重开会话多出一个「没等到回答」的空回合）。
            // 只认前端显式 resumeRound 标记：不能只看 hasResume()——丢卡后过滤器会注入
            // resume=cancelled，那一路不是用户写的字，同样不该新增 user 行。
            boolean resumeRound = truthy(input.getForwardedProp("resumeRound"));
            // glm53 P2-3 回修：按码点截断（substring 会劈开边界代理对，与 shouldGenerate 的码点口径对齐）
            String initialTitle = title == null ? "新会话"
                : title.substring(0, title.offsetByCodePoints(0, Math.min(30, title.codePointCount(0, title.length()))));
            String roundContent = resumeRound || current == null ? null : current.getTextContent();
            if (teamId != null) {
                workspaceScope = runLedgerService.persistUserRound(tenantId, userId, threadId, input.getRunId(),
                    initialTitle, roundContent, folderId, expertId, teamId);
            } else if (expertId != null) {
                workspaceScope = runLedgerService.persistUserRound(tenantId, userId, threadId, input.getRunId(),
                    initialTitle, roundContent, folderId, expertId);
            } else {
                workspaceScope = runLedgerService.persistUserRound(tenantId, userId, threadId, input.getRunId(),
                    initialTitle, roundContent, folderId);
            }
            // 首条且够长：异步侧车把截断标题总结成短标题（CAS 防覆盖用户重命名）
            if (firstRound && title != null) {
                titleService.tryStart(tenantId, userId, threadId, title, initialTitle);
            }
        } catch (ServiceException se) {
            throw se;
        } catch (DataAccessException e) {
            if (folderId != null) {
                // 带项目请求的 PG 故障必须 fail-closed（不静默落到无项目目录）
                throw new ServiceException("项目工作区暂不可用，请稍后重试", 503);
            }
            if (teamId != null) {
                // 专家团第三期：带团的 PG 故障 fail-closed（否则用户选了团却拿到通用助手回答）
                throw new ServiceException("专家团配置暂不可用，请稍后重试", 503);
            }
            if (expertId != null) {
                // 专家模式一期收紧：带专家请求的 PG 故障同样 fail-closed（否则用户选了专家却拿到通用助手回答）
                throw new ServiceException("专家配置暂不可用，请稍后重试", 503);
            }
            log.warn("[AssistantPersist] PG 闪断, user 侧降级跳过(对话继续) tenant={}: {}", tenantId, e.getMessage());
        }
        return workspaceScope;
    }

    /** forwardedProps.folderId 数字串规则（契约 §3.9 / 设计 §2.8.3）：无前导 0 / 负号 / 小数 / 空白，
     *  最多 19 位且须能放进 Long；浮点用精确转换，不静默截断 */
    private static final Pattern FOLDER_ID_DIGITS = Pattern.compile("^[1-9]\\d{0,18}$");

    /**
     * 严格解析 forwardedProps.folderId：null 或空白串 → null（无项目）；合法正 Long / 包装 Integer 等 →
     * 正 Long；其余（≤0、非整数、溢出、布尔/对象/数组）→ ServiceException(400)。
     * 包级可见供纯函数单测直接覆盖。
     */
    static Long parseFolderId(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            if (!FOLDER_ID_DIGITS.matcher(trimmed).matches()) {
                throw new ServiceException("项目编号格式不正确", 400);
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                throw new ServiceException("项目编号格式不正确", 400);
            }
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            long value = ((Number) raw).longValue();
            if (value <= 0) {
                throw new ServiceException("项目编号格式不正确", 400);
            }
            return value;
        }
        if (raw instanceof Number n) {
            try {
                long value = new BigDecimal(n.toString()).longValueExact();
                if (value <= 0) {
                    throw new ServiceException("项目编号格式不正确", 400);
                }
                return value;
            } catch (NumberFormatException | ArithmeticException e) {
                throw new ServiceException("项目编号格式不正确", 400);
            }
        }
        throw new ServiceException("项目编号格式不正确", 400);
    }

    /** forwardedProps 真值口径（resumeRound 等布尔标记）：缺省/垃圾值一律当假，只认显式真值。 */
    private static boolean truthy(Object raw) {
        if (raw == null) {
            return false;
        }
        String s = String.valueOf(raw).trim().toLowerCase(java.util.Locale.ROOT);
        return "true".equals(s) || "1".equals(s) || "yes".equals(s) || "on".equals(s);
    }

    private String firstUserText(RunAgentInput input) {
        if (input.getMessages() == null) {
            return null;
        }
        for (AguiMessage m : input.getMessages()) {
            if (m != null && m.isUserMessage() && m.getTextContent() != null && !m.getTextContent().isBlank()) {
                return m.getTextContent();
            }
        }
        return null;
    }

    /**
     * 兼容 Bearer 前缀与裸 token 两种 Authorization 形态（AGUI 前端标准是 Bearer）。
     */
    private String extractBearerToken(AguiRuntimeContextRequest<?> request) {
        String header = request.firstHeader("Authorization");
        if (header == null || header.isBlank()) {
            return null;
        }
        return header.startsWith("Bearer ") ? header.substring(7).trim() : header.trim();
    }

    /** Q10b（业务反馈批1015b）：流线程内解析"当前看的租户"——Redis 动态租户键（超管切换产生，
     * 与 TenantHelper.setDynamic(tenantId,true) 同键）优先，否则回登录快照租户；读键异常也回退，
     * 不让租户解析拖死对话。普通用户无该键，行为不变。
     *
     * <p>包内可见（多审二轮第 3 席 S3-1）：{@link AssistantAgentFactory} 用同一个解析结果拼会话文件夹——
     * 会话行落在哪个租户，文件就放在哪个租户的目录下。</p>
     */
    static String resolveTenantId(LoginUser user) {
        try {
            String dynamic = org.dromara.common.redis.utils.RedisUtils.getCacheObject(
                org.dromara.common.core.constant.GlobalConstants.GLOBAL_REDIS_KEY
                    + "dynamicTenant:" + user.getUserId());
            if (dynamic != null && !dynamic.isBlank()) {
                return dynamic;
            }
        } catch (Exception e) {
            log.debug("[AssistantGate] 动态租户键读取失败，回退登录租户 userId={}", user.getUserId());
        }
        return user.getTenantId();
    }
}
