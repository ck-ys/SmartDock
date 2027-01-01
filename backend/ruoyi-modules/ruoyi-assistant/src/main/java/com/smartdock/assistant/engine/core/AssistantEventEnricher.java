package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.assistant.support.PlatformAdminResolver;
import io.agentscope.core.agui.adapter.strategy.AguiEventEnricher;
import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.event.AguiEventType;
import io.agentscope.core.event.AgentEvent;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AGUI 事件 enricher：思考内容洪流过滤（批A Task A3）+ 会话记录挂点（批G G2）。
 *
 * <p>背景：DeepSeek 推理模型思考期 13-20s 可产 3000-5000 帧
 * REASONING_MESSAGE_CONTENT——yml enable-reasoning=true 放数据到服务端（三层第一层），
 * 本件按 {@link AssistantReasoningGate}（第二层）过滤：</p>
 * <ul>
 *   <li>闸关：丢弃 REASONING_MESSAGE_CONTENT/CHUNK 内容帧（洪流源头），
 *       保留 REASONING_START/END + REASONING_MESSAGE_START/END 结构标记
 *       ——前端据此渲染"思考中"占位，不显示内容（用户拍板口径）；</li>
 *   <li>闸开：全放行，前端显示思考内容。</li>
 * </ul>
 * <p>TEXT、TOOL、RUN 等其余事件一律原样透传；批G 起每批事件先喂
 * {@link AssistantRunRecorder}（会话持久化+RunContext 刷新，自吞异常不打断主流）。</p>
 */
@Slf4j
@Component
public class AssistantEventEnricher implements AguiEventEnricher {

    /** 闸关时要丢弃的内容帧类型（结构标记不在内，前端要靠它们显示"思考中"） */
    private static final Set<AguiEventType> REASONING_CONTENT_TYPES = Set.of(
        AguiEventType.REASONING_MESSAGE_CONTENT,
        AguiEventType.REASONING_MESSAGE_CHUNK
    );

    /** dcsToolInput 镜像用（toolInput JSON 字符串形态解析） */
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    private final AssistantReasoningGate gate;
    private final AssistantRunRecorder recorder;
    /** 回合成本累加器(批E E4): RUN_FINISHED 前取走, 发 cost_meta CUSTOM 帧给前端角标 */
    private final AssistantCostLedger costLedger;
    /** 计划卡信号仓(二站③ AU-51): submit_plan 工具落计划, 本件取走转发 plan CUSTOM 帧 */
    private final AssistantPlanSignal planSignal;
    /** TODO 清单信号仓(ZCode 对齐 Q2, 批A): todo_write 工具落清单, 本件取走转发 todo CUSTOM 帧 */
    private final AssistantTodoSignal todoSignal;
    /** G1 乙类#2（#3104 事件源落地）：用户拒绝工具确认→动作账本 REJECTED 留痕 */
    private final com.smartdock.assistant.service.AssistantActionService actionService;
    /** G3-A1：MCP elicitation 反问卡——桥里挂起的卡信号在本批事件前转发 CUSTOM 帧 */
    private final AssistantElicitationBridge elicitationBridge;
    /** 题12 案1：结构化反问卡（ask_user）信号仓 */
    private final AssistantAskUserBridge askUserBridge;
    /** B 批题5「续看」：进行中 run 事件广播汇——出网最终视图（闸后）喂汇，供刷新后 attach 重放 */
    private final AssistantRunStreamHub runStreamHub;
    /** 题5 案1（2026-10-31）：自选模型回退默认链的提示信号，本批事件前转 model_degrade CUSTOM 帧 */
    private final AssistantModelDegradeSignal modelDegradeSignal;
    /** ckys3 解锁板题8/题9（2026-11-12）：回合记忆账本——注入条数/字数与同主题覆盖，
     *  RUN_FINISHED 前转 memory_turn CUSTOM 帧（前端回答下方一行小字/一张小卡） */
    private final AssistantMemoryTurnLedger memoryTurnLedger;
    /** Q22-1⑤：拒绝留痕的操作人上下文——框架流线程没有登录态，按 run.userId 回查用户归属与显示名 */
    private final ISysUserService rejectUserLookup;
    /** Q22-1⑤：拒绝留痕的平台管理员判据（与租户上下文同一入口）；纯单测直构可空 */
    private final PlatformAdminResolver rejectPlatformAdmin;
    /** 专家团计划信号仓（第三期）：setter 注入，兼容既有直构单测 */
    private AssistantTeamPlanSignal teamPlanSignal;
    /** 审慎专家系统先查信号仓（Q1）：setter 注入，兼容既有直构单测 */
    private AssistantKnowledgePreSearchSignal knowledgePreSearchSignal;

    @Autowired(required = false)
    public void setTeamPlanSignal(AssistantTeamPlanSignal teamPlanSignal) {
        this.teamPlanSignal = teamPlanSignal;
    }

    @Autowired(required = false)
    public void setKnowledgePreSearchSignal(AssistantKnowledgePreSearchSignal knowledgePreSearchSignal) {
        this.knowledgePreSearchSignal = knowledgePreSearchSignal;
    }

    @Autowired
    public AssistantEventEnricher(AssistantReasoningGate gate,
                                  AssistantRunRecorder recorder,
                                  AssistantCostLedger costLedger,
                                  AssistantPlanSignal planSignal,
                                  AssistantTodoSignal todoSignal,
                                  AssistantActionService actionService,
                                  AssistantElicitationBridge elicitationBridge,
                                  AssistantAskUserBridge askUserBridge,
                                  AssistantRunStreamHub runStreamHub,
                                  AssistantModelDegradeSignal modelDegradeSignal,
                                  AssistantMemoryTurnLedger memoryTurnLedger,
                                  ISysUserService rejectUserLookup,
                                  PlatformAdminResolver rejectPlatformAdmin) {
        this.gate = gate;
        this.recorder = recorder;
        this.costLedger = costLedger;
        this.planSignal = planSignal;
        this.todoSignal = todoSignal;
        this.actionService = actionService;
        this.elicitationBridge = elicitationBridge;
        this.askUserBridge = askUserBridge;
        this.runStreamHub = runStreamHub;
        this.modelDegradeSignal = modelDegradeSignal;
        this.memoryTurnLedger = memoryTurnLedger;
        this.rejectUserLookup = rejectUserLookup;
        this.rejectPlatformAdmin = rejectPlatformAdmin;
    }

    /** 既有 11 参直构（纯过滤/账本单测）：不带操作人上下文，拒绝留痕沿用旧口径 */
    public AssistantEventEnricher(AssistantReasoningGate gate,
                                  AssistantRunRecorder recorder,
                                  AssistantCostLedger costLedger,
                                  AssistantPlanSignal planSignal,
                                  AssistantTodoSignal todoSignal,
                                  AssistantActionService actionService,
                                  AssistantElicitationBridge elicitationBridge,
                                  AssistantAskUserBridge askUserBridge,
                                  AssistantRunStreamHub runStreamHub,
                                  AssistantModelDegradeSignal modelDegradeSignal,
                                  AssistantMemoryTurnLedger memoryTurnLedger) {
        this(gate, recorder, costLedger, planSignal, todoSignal, actionService,
            elicitationBridge, askUserBridge, runStreamHub, modelDegradeSignal, memoryTurnLedger,
            null, null);
    }

    private AssistantKnowledgePreSearchSignal.Payload takeKnowledgePreSearch(
        io.agentscope.core.agui.adapter.strategy.AguiStreamContext context) {
        if (knowledgePreSearchSignal == null || context == null || context.getThreadId() == null
            || actionService == null || context.getRunId() == null) {
            return null;
        }
        // 信号键含租户+用户+线程：先按 thread 判有无待转发（通常为空，避免每批事件查库），
        // 有才按 runId 反查归属取用——流线程无登录态，不能靠 threadId 裸取（跨租户同 thread 会串号）
        if (!knowledgePreSearchSignal.hasPendingThread(context.getThreadId())) {
            return null;
        }
        try {
            AssistantRun run = actionService.findRun(context.getRunId());
            if (run == null) {
                return null;
            }
            return knowledgePreSearchSignal.take(run.getTenantId(), run.getUserId(), context.getThreadId());
        } catch (Exception e) {
            log.warn("[KnowledgePreSearch] 信号取用失败（不连坐事件流）：{}", e.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    public List<AguiEvent> enrich(AgentEvent rawEvent, List<AguiEvent> events,
                                  io.agentscope.core.agui.adapter.strategy.AguiStreamContext context) {
        // G1 乙类#2：拒绝留痕（UserConfirmResultEvent=框架 #3104 官方事件源，含被拒
        // toolCall 与用户 reason；断连/超时不发此事件，天然区分拒绝与掉线）。
        // E2E 实证（2026-10-21）：本事件无 AGUI 转换器→events 恒空，必须放在
        // isEmpty 早退之前，否则拒绝轮永远静默跳过（audit 只依赖 rawEvent，不依赖出网帧）
        // 题9 案1（2026-10-31）：「同类只问一次」——用户确认过的工具名记进本会话，
        // 下一轮建权限规则时直接放行。与拒绝留痕分开：这条不依赖动作账本/run 归属反查
        if (rawEvent instanceof io.agentscope.core.event.UserConfirmResultEvent confirmed
            && context != null && context.getThreadId() != null
            && AssistantAutonomyHolder.ONCE.equals(AssistantAutonomyHolder.level(context.getThreadId()))) {
            for (io.agentscope.core.event.ConfirmResult cr : confirmed.getConfirmResults()) {
                if (cr.isConfirmed() && cr.getToolCall() != null) {
                    AssistantAutonomyHolder.rememberApproved(
                        context.getThreadId(), cr.getToolCall().getName());
                }
            }
        }
        if (actionService != null
            && rawEvent instanceof io.agentscope.core.event.UserConfirmResultEvent ucr
            && context != null && context.getRunId() != null) {
            try {
                // 三审回修（三席共识）：归属锚从 thread 反查会话行改为 runId 反查 run 登记行
                // ——runId 全局唯一且登记时已做归属校验；thread 裸查在跨租户同 threadId
                // （超管切租户复用前端持久化 threadId）时会错挂租户，且无 thread 单列索引
                AssistantRun run = actionService.findRun(context.getRunId());
                if (run != null) {
                    // Q22-1⑤：平台管理员跨租户写操作（含被拒的）要留真实操作人/登录租户/目标租户/
                    // 平台管理员标记；流线程拿不到登录态，按 run.userId 回查（见 rejectTrace）。
                    AssistantActionService.Trace trace = rejectTrace(run);
                    for (io.agentscope.core.event.ConfirmResult cr : ucr.getConfirmResults()) {
                        if (cr.isConfirmed() || cr.getToolCall() == null) {
                            continue;
                        }
                        actionService.recordRejected(run.getTenantId(), run.getUserId(),
                            run.getRunId(), run.getThreadId(),
                            cr.getToolCall().getName(), cr.getToolCall().getId(), cr.getReason(), trace);
                    }
                }
            } catch (Exception e) {
                log.warn("[AssistantHitlAudit] 拒绝留痕失败（不连坐事件流）：{}", e.getMessage());
            }
        }
        if (events == null || events.isEmpty()) {
            // 空事件批不消费先查信号（与 plan/todo/model_degrade 同口径）：实际链路里
            // ModelCallStartEvent 等内部事件先于正文到达且转换后为空列表，若在此取走信号，
            // 仅返回的 custom 帧不会进入前端事件流；留到下一批非空事件插在最前发出。
            return events;
        }
        // 批G G2：会话记录（先记录后过滤——过滤只影响出网，不影响落库完整性）；
        // recorder 可空守卫供纯过滤单测直构（生产由 Spring 注入恒非空）
        if (recorder != null) {
            recorder.onEvents(context, events);
        }
        List<AguiEvent> out = events;
        // 审慎专家系统先查（Q1）：首轮推理前先查结果作为本批第一帧转发，前端来源卡消费
        AssistantKnowledgePreSearchSignal.Payload preSearch = takeKnowledgePreSearch(context);
        if (preSearch != null) {
            out = new ArrayList<>(out);
            out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                "knowledge_pre_search", preSearch.toValue()));
        }
        // 二站③ AU-51：submit_plan 落的计划信号在同线程下一批事件前转发——前端在
        // 回合进行中就亮出计划卡（TurnBlock.plan → PlanCard 三按钮），批首插入=先于
        // 本批业务事件到达前端；可空守卫供纯过滤单测直构（生产 Spring 注入恒非空）
        if (planSignal != null && context != null && context.getThreadId() != null) {
            AssistantPlanSignal.PlanPayload plan = planSignal.take(context.getThreadId());
            if (plan != null) {
                java.util.List<java.util.Map<String, String>> steps = new java.util.ArrayList<>();
                for (String s : plan.steps()) {
                    steps.add(java.util.Map.of("label", s, "state", "pending"));
                }
                java.util.Map<String, Object> value = new java.util.HashMap<>();
                value.put("planId", plan.planId());
                if (plan.title() != null) {
                    value.put("title", plan.title());
                }
                value.put("steps", steps);
                out = new java.util.ArrayList<>(out);
                out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(), "plan", value));
            }
        }
        // 专家团（第三期，计划 §7.4）：submit_team_plan 落的派工计划信号在 plan 之后转发 team_plan
        // CUSTOM 帧；teamRunId/teamId 以字符串形态给前端（与 ExpertTeamRunVo id 口径一致）
        if (teamPlanSignal != null && context != null && context.getThreadId() != null
            && actionService != null && context.getRunId() != null) {
            AssistantRun teamOwnerRun = actionService.findRun(context.getRunId());
            AssistantTeamPlanSignal.TeamPlanPayload teamPlan = teamOwnerRun == null ? null
                : teamPlanSignal.take(teamOwnerRun.getTenantId(), teamOwnerRun.getUserId(), context.getThreadId());
            if (teamPlan != null) {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("teamRunId", teamPlan.teamRunId());
                value.put("teamId", teamPlan.teamId());
                value.put("teamName", teamPlan.teamName());
                if (teamPlan.leadName() != null) {
                    value.put("leadName", teamPlan.leadName());
                }
                List<Map<String, Object>> members = new ArrayList<>();
                for (AssistantTeamPlanSignal.PlanMember m : teamPlan.members()) {
                    Map<String, Object> mo = new LinkedHashMap<>();
                    mo.put("expertId", m.expertId());
                    mo.put("name", m.name());
                    if (m.color() != null) {
                        mo.put("color", m.color());
                    }
                    if (m.icon() != null) {
                        mo.put("icon", m.icon());
                    }
                    mo.put("task", m.task());
                    if (m.version() != null) {
                        mo.put("version", m.version());
                    }
                    members.add(mo);
                }
                value.put("members", members);
                if (teamPlan.question() != null) {
                    value.put("question", teamPlan.question());
                }
                out = new ArrayList<>(out);
                out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                    "team_plan", value));
            }
        }
        // 题8 案1（2026-10-31 三席回修）：计划态硬拒回执——中间件自产的 ToolResult 事件框架
        // 不发布，拒绝可见性走 CUSTOM 'tool_denied'（每拒绝一个工具一帧），前端把步骤标「已拒绝」
        if (planSignal != null && context != null && context.getThreadId() != null) {
            java.util.List<java.util.Map<String, Object>> denials = planSignal.takeDenied(context.getThreadId());
            if (denials != null && !denials.isEmpty()) {
                out = new java.util.ArrayList<>(out);
                for (int i = denials.size() - 1; i >= 0; i--) {
                    out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                        "tool_denied", denials.get(i)));
                }
            }
        }
        // 题12 案1（2026-10-31）：结构化反问卡——ask_user 挂起时桥里排队，本批转发 CUSTOM 'ask_user'
        // （一卡一帧；作答走独立端点，run 保持 RUNNING），前端 AskUserCard 渲染
        if (askUserBridge != null && context != null && context.getThreadId() != null) {
            java.util.List<java.util.Map<String, Object>> cards = askUserBridge.take(context.getThreadId());
            if (cards != null && !cards.isEmpty()) {
                out = new java.util.ArrayList<>(out);
                for (int i = cards.size() - 1; i >= 0; i--) {
                    out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                        "ask_user", cards.get(i)));
                }
            }
        }
        // 题5 案1（2026-10-31）：模型降级提示——用户自选模型失效回退默认链时，本回合
        // 第一帧前带一条 model_degrade，前端弹系统提示（不再「悄悄换模型」）
        if (modelDegradeSignal != null && context != null && context.getThreadId() != null) {
            String notice = modelDegradeSignal.take(context.getThreadId());
            if (notice != null) {
                out = new java.util.ArrayList<>(out);
                out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                    "model_degrade", java.util.Map.of("message", notice)));
            }
        }
        // ZCode 对齐 Q2（批A）：todo_write 落的清单信号同线程下一批事件前转发——前端
        // StatPanel 回合进行中就更新任务清单分区；整表替换语义下同回合多次调用只发最新版
        if (todoSignal != null && context != null && context.getThreadId() != null) {
            java.util.List<AssistantTodoItem> todo = todoSignal.take(context.getThreadId());
            if (todo != null) {
                java.util.List<java.util.Map<String, String>> items = new java.util.ArrayList<>();
                for (AssistantTodoItem item : todo) {
                    items.add(java.util.Map.of(
                        "content", item.content(),
                        "status", item.status(),
                        "priority", item.priority()));
                }
                out = new java.util.ArrayList<>(out);
                out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(), "todo",
                    java.util.Map.of("items", items)));
            }
        }
        // G3-A1：MCP elicitation 反问卡转发——server 反问时桥里挂起（tools/call 在飞），
        // 卡信号搭本批事件出网（工具静默期=心跳批 ≤20s 到卡，E2E 断言按此口径）。
        // 可能多张（多 server 同时反问），逐卡一帧；answer 走独立端点不走 resume
        if (elicitationBridge != null && context != null && context.getThreadId() != null) {
            java.util.List<java.util.Map<String, Object>> cards = elicitationBridge.take(context.getThreadId());
            if (cards != null && !cards.isEmpty()) {
                out = new java.util.ArrayList<>(out);
                // 逆序插头=保持桥的提交顺序（三审回修 P2：正序逐个 add(0) 会把多卡倒放）
                for (int i = cards.size() - 1; i >= 0; i--) {
                    out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                        "elicitation", cards.get(i)));
                }
            }
        }
        // CF-1（批I/J 补件，2026-10-06）：interrupt outcome 里每个 Interrupt 的 metadata 补
        // dcsToolInput=全字符串化工具入参。框架原样透出 toolInput（Long 直序列化成 JSON 数字）
        // ——19 位雪花 ID 在前端 JSON.parse 超 Number.MAX_SAFE_INTEGER 被取整（E2E 实证
        // topic_id …326→…300），确认卡删人回传 editedArgs 会催错科目。服务端 JVM Long 精确，
        // 这里逐值 String.valueOf 落镜像；Interrupt/RunFinished 是 record 不可变 → 整体重建
        out = enrichInterruptMetadata(out, context == null ? null : context.getThreadId());
        // 批E E4：RUN_FINISHED 到达时，把本回合累计成本作为 cost_meta 帧插在最前
        // （前端气泡角标「本次 ¥x.xxxx · N tokens」，后端元值——前端禁自算价格）
        if (costLedger != null && context != null && context.getRunId() != null
            && events.stream().anyMatch(e -> e.getType() == AguiEventType.RUN_FINISHED)) {
            AssistantCostLedger.Cost cost = costLedger.take(context.getRunId());
            // 计费批 Q5：两层明细（来源 / 套餐积分 / 钱包金额）随 cost_meta 一起下发
            AssistantCostLedger.Layer layer =
                costLedger.takeLayers(context.getRunId());
            if (cost != null || layer != null) {
                java.util.Map<String, Object> value = new LinkedHashMap<>();
                value.put("yuan", cost == null ? java.math.BigDecimal.ZERO : cost.yuan());
                value.put("tokens", cost == null ? 0L : cost.tokens());
                value.put("estimated", cost != null && cost.estimated());
                if (cost != null && cost.inputTokens() != null) {
                    value.put("inputTokens", cost.inputTokens());
                }
                if (cost != null && cost.outputTokens() != null) {
                    value.put("outputTokens", cost.outputTokens());
                }
                long credits = layer == null ? 0 : layer.credits();
                java.math.BigDecimal wallet = layer == null ? null : layer.walletYuan();
                value.put("credits", credits);
                if (wallet != null) {
                    value.put("walletYuan", wallet);
                }
                value.put("source", credits > 0 && wallet != null ? "PREPAID+WALLET"
                    : credits > 0 ? "PREPAID"
                    : wallet != null ? "WALLET" : "NONE");
                out = new java.util.ArrayList<>(out);
                out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                    "cost_meta", value));
            }
        }
        // ckys3 解锁板题8/题9（2026-11-12）：回合记忆帧——本轮注入条数/字数（可见行）
        // 与同主题覆盖（旧→新小卡）。判据钉死 RUN_FINISHED；取走即清（同 cost_meta 口径）。
        // 键=threadId（2026-11-12 活体回修）：记账发生在 loom 线程，runId 的 ThreadLocal 读不到，
        // 用会话键才能和装配期/工具侧（ToolDeps.aguiThreadId）对上。
        // P2 清单模式（2026-12-20）：条数/字数由装饰器按实际注入的清单写入账本（清单几条报几条），
        // 这里只透传 injectedCount/injectedChars，不另算——前端「参考 N 条记忆 · 约 X 字」文案不变。
        if (memoryTurnLedger != null && context != null && context.getThreadId() != null
            && events.stream().anyMatch(e -> e.getType() == AguiEventType.RUN_FINISHED)) {
            AssistantMemoryTurnLedger.TurnMemory mem = memoryTurnLedger.take(context.getThreadId());
            if (mem != null) {
                java.util.Map<String, Object> value = new LinkedHashMap<>();
                if (mem.injected() != null) {
                    value.put("injectedCount", mem.injected().count());
                    value.put("injectedChars", mem.injected().chars());
                }
                if (mem.superseded() != null && !mem.superseded().isEmpty()) {
                    java.util.List<java.util.Map<String, Object>> ups = new java.util.ArrayList<>();
                    for (AssistantMemoryTurnLedger.Superseded s : mem.superseded()) {
                        ups.add(java.util.Map.of("from", s.from(), "to", s.to()));
                    }
                    value.put("updated", ups);
                }
                if (!value.isEmpty()) {
                    out = new java.util.ArrayList<>(out);
                    out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                        "memory_turn", value));
                }
            }
        }
        // 三批④（2026-11-01）：全自动档完成通知帧 auto_done——判据钉死：本批含 RUN_FINISHED
        // 且该收尾非 interrupt outcome（用户停止/HITL 挂起收尾不出「已自动执行」卡，与
        // cost_meta 不判 interrupt 的取舍同处：interrupt 收尾的留痕走账本/审计页）且档位
        // =auto 时，直接用 context.getRunId() 全局直查可撤行（不做任何租户解析——run 登记
        // 行=动态租户/账本执行行=登录快照/REJECTED 行=run 租户三源并存，超管切租户态带
        // 租户会查空→卡静默不发）；查不到/异常=无帧不连坐。帧只随本批出网：刷新后历史
        // 回放不重放 CUSTOM 帧，卡片随回合内存态消失=预期（对齐 plan/todo 帧口径）
        // 第四档「自动改文件」同款收尾卡，行从写文件自己的查询取（见下）。
        if (actionService != null && context != null && context.getRunId() != null
            && (AssistantAutonomyHolder.AUTO.equals(AssistantAutonomyHolder.level(context.getThreadId()))
                || AssistantAutonomyHolder.FILE_AUTO.equals(AssistantAutonomyHolder.level(context.getThreadId())))
            && events.stream().anyMatch(e -> e.getType() == AguiEventType.RUN_FINISHED)
            && events.stream().noneMatch(e -> e instanceof AguiEvent.RunFinished fin
                && fin.outcome() instanceof AguiEvent.RunFinishedInterruptOutcome)) {
            try {
                // 第四档（写文件总板 v1.2 Q7-1）：收尾卡列的是本轮自动改文件的两件（write_file / edit_file），
                // 从它自己那条查询取行——可撤清单的 SQL 只认存记忆 / 建任务，写文件的行永远不在里面
                // （第二轮多审 hy4fh P1-1：原来从可撤清单取再过滤，这张卡在第四档永远出不来）。
                // 催办 / 创建任务等在这一档仍然弹卡，不能算作「已自动执行」。
                boolean fileAuto = AssistantAutonomyHolder.FILE_AUTO.equals(
                    AssistantAutonomyHolder.level(context.getThreadId()));
                List<AssistantAction> rows = fileAuto
                    ? actionService.listFileAutoByRun(context.getRunId())
                    : actionService.listRevocableByRun(context.getRunId());
                Map<Long, AssistantActionService.FileUndo> undoPlan = fileAuto
                    ? AssistantActionService.fileUndoPlan(rows) : null;
                if (!rows.isEmpty()) {
                    java.util.List<java.util.Map<String, Object>> items = new java.util.ArrayList<>();
                    for (AssistantAction r : rows) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", String.valueOf(r.getId()));
                        item.put("toolName", r.getToolName() == null ? "" : r.getToolName());
                        item.put("summary", r.getResultSummary() == null ? "" : r.getResultSummary());
                        if (undoPlan != null) {
                            // 每一项怎么撤：restore 恢复上一版 / remove 拿掉新建的文件 / none 不能直接撤（reason 说明原因）
                            AssistantActionService.FileUndo undo = undoPlan.getOrDefault(r.getId(),
                                AssistantActionService.FileUndo.none("", ""));
                            item.put("undo", undo.kind());
                            item.put("reasonCode", undo.code());
                            item.put("reason", undo.reason());
                            AssistantActionService.FileRef ref = AssistantActionService.parseFileRef(r.getResultSummary());
                            item.put("path", ref == null ? "" : ref.path());
                        }
                        items.add(item);
                    }
                    out = new ArrayList<>(out);
                    out.add(0, new AguiEvent.Custom(context.getThreadId(), context.getRunId(),
                        "auto_done", Map.of("items", items)));
                }
            } catch (Exception e) {
                log.warn("[AssistantAutoDone] 完成帧查询失败（不连坐事件流）：{}", e.getMessage());
            }
        }
        // gate 可空守卫（纯逻辑单测直构 null=视为开闸透传；生产由 Spring 注入恒非空）
        List<AguiEvent> finalOut = out;
        if (gate != null && !gate.isEnabled()) {
            finalOut = out.stream()
                .filter(e -> !REASONING_CONTENT_TYPES.contains(e.getType()))
                .toList();
        }
        // B 批题5「续看」：出网最终视图喂广播汇（闸后=重挂重放的就是客户端本该看到的）；
        // RUN_FINISHED/RUN_ERROR 由汇侧 complete+定时逐出。喂汇失败不连坐主流（accept 内自吞）。
        if (runStreamHub != null && context != null && context.getRunId() != null) {
            try {
                runStreamHub.accept(context.getRunId(), finalOut);
            } catch (Exception e) {
                log.warn("[AssistantResume] run {} 事件入汇失败（续看降级轮询，不连坐主流）：{}",
                    context.getRunId(), e.getMessage());
            }
        }
        return finalOut;
    }

    /**
     * Q22-1⑤：拒绝留痕的跨租户上下文快照（真实操作人 / 登录租户 / 目标租户 / 平台管理员标记）。
     *
     * <p>框架流线程没有登录态（见 {@link AssistantActionService#recordRejected} 的归属口径），
     * 用 run 登记行的 userId 回查用户：登录租户/显示名来自 sys_user，平台管理员判据走模块统一
     * 入口。查询包在 {@link TenantHelper#ignore} 里——跨租户写操作的目标租户（run.tenantId）
     * 与操作人登录租户不是同一个，不跳过租户过滤会按目标租户查空。任何查询失败返回 null，
     * 让 recordRejected 按旧口径照常落行，不能因为补字段把拒绝留痕整条丢掉。</p>
     */
    private AssistantActionService.Trace rejectTrace(AssistantRun run) {
        if (run == null || run.getUserId() == null || rejectUserLookup == null) {
            return null;
        }
        try {
            SysUserVo operator = TenantHelper.ignore(() -> rejectUserLookup.selectUserById(run.getUserId()));
            if (operator == null) {
                return null;
            }
            String operatorName = operator.getNickName();
            if (operatorName == null || operatorName.isBlank()) {
                operatorName = operator.getUserName();
            }
            boolean platformAdmin = rejectPlatformAdmin != null
                && rejectPlatformAdmin.isPlatformAdmin(run.getUserId());
            return AssistantActionService.Trace.of(
                operator.getTenantId(), run.getTenantId(), operatorName, platformAdmin);
        } catch (Exception e) {
            log.warn("[AssistantHitlAudit] 拒绝留痕操作人上下文查询失败，按旧口径落行：{}", e.getMessage());
            return null;
        }
    }

    /**
     * CF-1：RUN_FINISHED(interrupt outcome) 里每个 Interrupt 的 metadata 补 dcsToolInput。
     * 注意 Interrupt 是 outcome 载荷内的嵌套 record（不实现 AguiEvent，不单独出现在事件
     * 列表）——须重建 Interrupt 与 RunFinished。toolInput 两形态归一：Map（框架直放）与
     * JSON 字符串（resolveToolCallArgsJson）。失败自吞（镜像缺失时前端按不安全 id 降级）。
     */
    private List<AguiEvent> enrichInterruptMetadata(List<AguiEvent> events, String threadId) {
        String effectiveAutoLevel = threadId == null || threadId.isBlank()
            ? null : AssistantAutonomyHolder.level(threadId);
        for (int i = 0; i < events.size(); i++) {
            AguiEvent e = events.get(i);
            if (!(e instanceof AguiEvent.RunFinished fin)
                || !(fin.outcome() instanceof AguiEvent.RunFinishedInterruptOutcome oc)) {
                continue;
            }
            java.util.List<AguiEvent.Interrupt> patched = null;
            for (int j = 0; j < oc.interrupts().size(); j++) {
                AguiEvent.Interrupt intr = oc.interrupts().get(j);
                java.util.Map<String, Object> flat = flattenToolInput(intr.metadata());
                if (flat == null && effectiveAutoLevel == null) {
                    continue;
                }
                if (patched == null) {
                    patched = new java.util.ArrayList<>(oc.interrupts());
                }
                java.util.Map<String, Object> newMd = intr.metadata() == null
                    ? new LinkedHashMap<>() : new LinkedHashMap<>(intr.metadata());
                if (flat != null) {
                    newMd.put("dcsToolInput", flat);
                }
                if (effectiveAutoLevel != null) {
                    // 后端实际生效档位：前端自动确认必须以它为准（缓存回执失效/租户不符时后端已降级 ask）
                    newMd.put("effectiveAutoLevel", effectiveAutoLevel);
                }
                patched.set(j, new AguiEvent.Interrupt(intr.id(), intr.reason(), intr.message(),
                    intr.toolCallId(), intr.responseSchema(), intr.expiresAt(), newMd));
            }
            if (patched != null) {
                java.util.List<AguiEvent> out = new java.util.ArrayList<>(events);
                out.set(i, new AguiEvent.RunFinished(fin.threadId(), fin.runId(), fin.result(),
                    new AguiEvent.RunFinishedInterruptOutcome(patched), fin.timestamp(), fin.rawEvent()));
                log.debug("[smartdock-assistant] interrupt 入参镜像/生效档位已注入(dcsToolInput/effectiveAutoLevel)");
                return out;
            }
        }
        return events;
    }

    /** toolInput → 精度安全镜像；无可镜像内容（无 metadata/toolInput/空）返回 null。
     * 批W3 三审定案（glm53/dspro/dsflash P0 链）：此前逐值 String.valueOf 全字符串化——
     * 19 位 Long 的精度保护是对的，但 Boolean/Integer 一并字符串化会让确认卡 editedArgs
     * 全量回传时框架参数绑定静默 null（"20" 绑不上 Integer，P0 T2 同族），act_audit 的
     * pass/版本参数被毁。口径：Boolean/安全域整数（|v|&lt;2^53 且无损）保留类型，
     * 超安全域数字与其余值仍字符串化。 */
    private java.util.Map<String, Object> flattenToolInput(java.util.Map<String, Object> md) {
        if (md == null || md.containsKey("dcsToolInput") || !md.containsKey("toolInput")) {
            return null;
        }
        try {
            java.util.Map<String, Object> flat = new LinkedHashMap<>();
            Object ti = md.get("toolInput");
            if (ti instanceof java.util.Map<?, ?> m) {
                for (java.util.Map.Entry<?, ?> en : m.entrySet()) {
                    flat.put(String.valueOf(en.getKey()), mirrorValue(en.getValue()));
                }
            } else if (ti instanceof String s && !s.isBlank()) {
                com.fasterxml.jackson.databind.JsonNode n = MAPPER.readTree(s);
                if (n.isObject()) {
                    java.util.Iterator<String> fields = n.fieldNames();
                    while (fields.hasNext()) {
                        String k = fields.next();
                        flat.put(k, mirrorJsonValue(n.get(k)));
                    }
                }
            }
            return flat.isEmpty() ? null : flat;
        } catch (Exception ex) {
            log.debug("[smartdock-assistant] dcsToolInput 镜像失败(前端将降级通用卡): {}", ex.getMessage());
            return null;
        }
    }

    /** Map 形态值的镜像规则（见 {@link #flattenToolInput} 注释口径） */
    private static Object mirrorValue(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Boolean || v instanceof Integer || v instanceof Short || v instanceof Byte) {
            return v;
        }
        if (v instanceof java.lang.Number num) {
            return isJsSafeInteger(num) ? num : String.valueOf(v);
        }
        return String.valueOf(v);
    }

    /** JSON 形态值的镜像规则（同 {@link #mirrorValue}） */
    private static Object mirrorJsonValue(com.fasterxml.jackson.databind.JsonNode v) {
        if (v == null || v.isNull()) {
            return null;
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        if (v.isNumber() && v.canConvertToLong() && Math.abs(v.longValue()) < 9007199254740992L) {
            return v.longValue();
        }
        return v.isValueNode() ? v.asText() : v.toString();
    }

    /** JS Number 安全整数域（2^53）且无小数——超出即会被前端取整，必须字符串化 */
    private static boolean isJsSafeInteger(java.lang.Number num) {
        double d = num.doubleValue();
        if (Math.floor(d) != d || Math.abs(d) >= 9007199254740992.0) {
            return false;
        }
        // 字符串长度兜底（科学计数等异常形态一律走字符串）
        return String.valueOf(num).length() <= 15;
    }
}
