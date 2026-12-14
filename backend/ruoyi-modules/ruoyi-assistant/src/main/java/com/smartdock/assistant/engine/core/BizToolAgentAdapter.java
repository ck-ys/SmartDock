package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.spi.BizToolCall;
import com.smartdock.assistant.spi.BizToolProvider;
import com.smartdock.assistant.spi.BizToolResult;
import com.smartdock.assistant.spi.BizToolSpec;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * BizToolProvider → agentscope ToolBase 桥(批2 SPI 化; G1 E2E-2 改继承)。
 *
 * <p>桥持有会话身份快照(每会话 new, 与内置工具同纪律); 契约包业务侧完全不感知
 * agentscope。结果统一 JSON 文本喂模型; 异常兜底转错误块, 不炸会话。</p>
 *
 * <p>G1 E2E-2 实证(2026-10-21)：裸 implements AgentTool 的工具在框架权限闸
 * {@code ReActAgent$CallExecution.evaluateOne} 里走「非 ToolBase 实例直接 ALLOW」
 * 分支——写类业务工具(如 create_task)静默绕过确认卡, ProviderToolRegistry
 * 挂的 ASK 规则从未被消费。改继承 ToolBase 后读写语义由引擎消费:
 * 只读=checkPermissions 默认放行, 写类=落到 askRules/默认 ASK 走 HITL。</p>
 *
 * @author smartdock
 */
@Slf4j
public class BizToolAgentAdapter extends ToolBase {

    /** JSON 序列化出口(默认框架 JsonUtils; 单测可替换——JsonUtils 静态依赖 Spring 上下文)。
     *  volatile+public 是刻意保留的测试钩子(dspro P2-9): 生产代码禁写本字段;
     *  替换须发生在任何会话创建之前, 测试 @AfterAll 还原防污染同 JVM 其它用例。 */
    public static volatile java.util.function.Function<Object, String> serializer = JsonUtils::toJsonString;

    private final BizToolProvider provider;
    private final BizToolSpec spec;
    private final ToolIdentity identity;
    private final String threadId;
    /** 三批③：写操作审计挂钩（可空——null 时执行行为与无审计完全一致） */
    private final AssistantActionLedgerHook actionLedger;
    /** 平台转向（2026-12-14）：模块闸；null=仅测试/旧路径（永远放行） */
    private final ModuleGate moduleGate;

    /**
     * 旧 5 参构造：<b>仅测试 / 旧路径</b>——内部用「永远放行」的闸。
     * 生产注册链（{@link ProviderToolRegistry}）一律走带 {@link ModuleGate} 的构造器。
     */
    public BizToolAgentAdapter(BizToolProvider provider, BizToolSpec spec, ToolIdentity identity, String threadId,
                               AssistantActionLedgerHook actionLedger) {
        this(provider, spec, identity, threadId, actionLedger, null);
    }

    /** 生产构造器：执行前按 provider 的模块归属再判一次（覆盖在途会话 / HITL 恢复 / 已确认未执行） */
    public BizToolAgentAdapter(BizToolProvider provider, BizToolSpec spec, ToolIdentity identity, String threadId,
                               AssistantActionLedgerHook actionLedger, ModuleGate moduleGate) {
        // ToolBase 9 参序: (name, description, inputSchema, readOnly, concurrencySafe, mcp, mcpName, externalTool, stateInjected)
        // 三审回修：description 空兜底""（ToolBase 对三参 requireNonNull，provider 漏配会让工具静默消失）；
        // concurrencySafe=false=有意从框架裸 AgentTool 默认并行收紧为串行（写类+HITL 天然逐个）
        super(spec.getName(), spec.getDescription() == null ? "" : spec.getDescription(),
            JsonSchemaBuilder.build(spec), spec.isReadOnly(), false, false, null, false, false);
        this.provider = provider;
        this.spec = spec;
        this.identity = identity;
        this.threadId = threadId;
        this.actionLedger = actionLedger;
        this.moduleGate = moduleGate;
    }

    @Override
    public reactor.core.publisher.Mono<io.agentscope.core.permission.PermissionDecision> checkPermissions(
            java.util.Map<String, Object> input, io.agentscope.core.permission.PermissionContextState ctx) {
        // 三审回修（dspro P1-3）：ToolBase 默认 passthrough 完全依赖建侧写入的 allow 规则，
        // 而框架 loadOrCreateAgentStateForSlot 对已有会话直接复用持久化 state——重建 agent 后
        // 新规则进不了旧 state，只读工具会因缺 allow 规则落默认 ASK 误弹确认卡。改为声明式
        // 三态（与 MCP readOnlyHint 同哲学）：只读=显式放行；写类+空上下文=fail-safe 弹确认；
        // 其余 passthrough 交给 deny/ask/allow 规则裁决（规则仍可覆盖本判定）
        if (spec.isReadOnly()) {
            return Mono.just(io.agentscope.core.permission.PermissionDecision.allow(getName()));
        }
        if (ctx == null || ctx.isTrivial()) {
            return Mono.just(io.agentscope.core.permission.PermissionDecision.ask(getName()));
        }
        return Mono.just(io.agentscope.core.permission.PermissionDecision.passthrough(getName()));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> doExecute(param.getInput(), param.getEmitter()));
    }

    /**
     * 同步执行核心(单测直入; callAsync 只是 Mono 包装)。
     * 三批③：provider.execute 前后包写操作审计挂钩（open→EXECUTING；ok/异常→DONE/FAILED
     * 收口）；hook=null 或 open 失败（返回 null 行 id）时原行为不变。
     * 三批③终审回修：只读工具（spec.isReadOnly()）不落审计行——只读无放行语义
     * （auditScope 同口径：write 集只收非只读），且查询类工具每次 AI 调用都会执行，
     * 无条件落行会刷出大量「确认后执行」的假写操作记录污染审计页与 CSV。
     * 行 id=null 时 finishAudit 各收口点均为 no-op，finish 侧无需另判。
     */
    public ToolResultBlock doExecute(Map<String, Object> input) {
        return doExecute(input, null);
    }

    /**
     * 慢路真实计时进度（ckys3 解锁板 题1 案1，2026-11-12）：业务工具多为单次服务调用
     * （问数据 8s 封顶），没有可报的真实中间阶段——按零模拟数据铁律不编造「第 N 步」，
     * 只报真实经过时间：超 2s 未返回时每 2s 发一条「执行中·已用时 N 秒」，页面不再黑窗；
     * 2s 内完成不发（快工具零打扰）。帧经框架 emitter→ToolProgressEvent→
     * {@link AssistantToolProgressConverter} 出网；取消与异常全兜底，进度失败不影响执行。
     */
    public ToolResultBlock doExecute(Map<String, Object> input, io.agentscope.core.tool.ToolEmitter emitter) {
        // 平台转向（2026-12-14 · 计划 §3.4.3 第二层）：执行前再判一次模块状态。
        // 这是唯一覆盖「在途会话 / HITL 恢复后真正执行 / 已确认未执行 / 模型硬调」的落点：
        // 装配时模块还开着、执行前被关，provider.execute 一次都不调。
        String moduleKey = provider.moduleKey() == null ? "" : provider.moduleKey().trim();
        if (!moduleKey.isEmpty()) {
            // 自动化运行（threadId=auto-*）记录「这条自动化实际用过哪个业务模块」，运行结束时落库；
            // 被模块闸拒绝也要记：否则 AutomationModuleGuard 永远学不到它依赖该模块，关掉后照日程打模型
            ModuleToolUsage.record(threadId, moduleKey);
        }
        if (!moduleAllowed(moduleKey)) {
            log.warn("[MODULE_TOOL_DENY] tenant={} user={} tool={} module={}",
                identity.getTenantId(), identity.getUserId(), spec.getName(), moduleKey);
            return ToolResultBlock.error(getName(), "该功能所属模块已关闭（模块：" + moduleKey + "）");
        }
        Long auditRow = (actionLedger == null || spec.isReadOnly()) ? null
            : actionLedger.open(spec.getName(), argsJsonOf(input));
        // 三审席1 P2：节拍器启动收进 try——池拒绝（理论窗口）也走错误块，审计行不留 EXECUTING 悬挂
        java.util.concurrent.ScheduledFuture<?> progressTicker = null;
        try {
            progressTicker = startProgressTicker(emitter);
            // buildCall 一并收进 try(dspro P2-7): provider 配置缺陷(如 params=null)
            // 也走错误块, 不让 NPE 逃进 Reactor 错误通道炸会话
            BizToolCall call = buildCall(input);
            BizToolResult result = provider.execute(call);
            if (result == null) {
                finishAudit(auditRow, false, "provider returned null", null);
                return ToolResultBlock.error(getName(), "provider returned null");
            }
            if (result.isOk()) {
                Object data = result.getData() == null ? Map.of() : result.getData();
                finishAudit(auditRow, true,
                    result.getMessage() == null || result.getMessage().isBlank() ? "执行完成" : result.getMessage(),
                    AssistantActionLedgerHook.refIdOf(result.getData()));
                return ToolResultBlock.text(serializer.apply(data));
            }
            String failMsg = result.getMessage() == null ? "tool failed" : result.getMessage();
            finishAudit(auditRow, false, failMsg, null);
            return ToolResultBlock.error(getName(), failMsg);
        } catch (Exception e) {
            finishAudit(auditRow, false, "tool error: " + e.getMessage(), null);
            return ToolResultBlock.error(getName(), "tool error: " + e.getMessage());
        } finally {
            stopProgressTicker(progressTicker);
        }
    }

    /**
     * 进度节拍器（守护线程池，进程级共享；每工具执行期一个任务，finally 必取消）。
     * 三审席1 P2：池 1→2 线程——下游 SSE 是同步写，单个慢客户端阻塞 emit 时
     * 不拖住其它会话的节拍（单线程会全队停摆）；emit 抛 Error 时任务自止
     * （scheduleAtFixedRate 语义：抛出即后续全停，显式 return 等价且不吞 OOM 重抛栈）。
     */
    private static final java.util.concurrent.ScheduledExecutorService PROGRESS_TICKER =
        java.util.concurrent.Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "biz-tool-progress");
            t.setDaemon(true);
            return t;
        });

    /** 节拍自限：30 分钟仍未返回=工具已挂死，任务自取消（三审席1 P2——finally 永不到达时防引用链滞留） */
    private static final long TICKER_MAX_MS = 30 * 60 * 1000L;

    /** 首报 2s、随后每 2s 一条；emitter 为空不启动（生产路径框架恒注入 NoOp 非空——此守卫只服务单测直入/旧重载） */
    private static java.util.concurrent.ScheduledFuture<?> startProgressTicker(
            io.agentscope.core.tool.ToolEmitter emitter) {
        if (emitter == null) {
            return null;
        }
        final long startAt = System.currentTimeMillis();
        final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.ScheduledFuture<?>> self =
            new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.ScheduledFuture<?> future = PROGRESS_TICKER.scheduleAtFixedRate(() -> {
            try {
                if (System.currentTimeMillis() - startAt > TICKER_MAX_MS) {
                    java.util.concurrent.ScheduledFuture<?> f = self.get();
                    if (f != null) {
                        f.cancel(false);
                    }
                    return;
                }
                long elapsedSec = (System.currentTimeMillis() - startAt) / 1000L;
                emitter.emit(ToolResultBlock.text("执行中·已用时 " + elapsedSec + " 秒"));
            } catch (Exception ignored) {
                // 断连/回放后下游 sink 可能已关——进度帧失败绝不影响工具执行
            } catch (Throwable t) {
                // Error（OOM 等）：任务自止，不再调度——工具执行不受影响
                return;
            }
        }, 2, 2, java.util.concurrent.TimeUnit.SECONDS);
        self.set(future);
        return future;
    }

    private static void stopProgressTicker(java.util.concurrent.ScheduledFuture<?> ticker) {
        if (ticker != null) {
            ticker.cancel(false);
        }
    }

    /** 模块闸判定（空 key=核心恒放行；租户为空/状态读不出来=按关，fail-closed） */
    private boolean moduleAllowed(String moduleKey) {
        if (moduleKey.isEmpty() || moduleGate == null) {
            return true;
        }
        if (identity.getTenantId() == null || identity.getTenantId().isBlank()) {
            return false;
        }
        try {
            return moduleGate.isEnabled(identity.getTenantId(), moduleKey);
        } catch (Exception e) {
            log.warn("[Assistant] 模块状态读取失败，工具执行按关闭处理 tenant={} tool={} module={}: {}",
                identity.getTenantId(), spec.getName(), moduleKey, e.getMessage());
            return false;
        }
    }

    /** 审计收口薄封装（hook/行 id 任一为空=no-op） */
    private void finishAudit(Long auditRow, boolean ok, String summary, Long refId) {
        if (actionLedger != null) {
            actionLedger.finish(auditRow, ok, summary, refId);
        }
    }

    /** 审计用参数快照（schema 声明过滤后的干净入参）；序列化失败不阻断落行（args_json 可空） */
    private String argsJsonOf(Map<String, Object> input) {
        try {
            return serializer.apply(filterDeclaredArgs(input));
        } catch (Exception e) {
            return null;
        }
    }

    private BizToolCall buildCall(Map<String, Object> input) {
        BizToolCall call = new BizToolCall();
        call.setToolName(spec.getName());
        call.setArgs(filterDeclaredArgs(input));
        call.setTenantId(identity.getTenantId());
        call.setUserId(identity.getUserId());
        call.setRoleLevel(identity.getRoleLevel());
        call.setThreadId(threadId);
        Set<String> menuPermissions = identity.getLoginUser() == null ? null
            : identity.getLoginUser().getMenuPermission();
        call.setMenuPermissions(menuPermissions);
        call.setUsername(identity.getLoginUser() == null ? null : identity.getLoginUser().getUsername());
        return call;
    }

    /**
     * 只放行 schema 声明过的参数——模型幻觉塞多余键直接剔除, 业务侧拿到的永远是干净入参。
     */
    private Map<String, Object> filterDeclaredArgs(Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (input == null || spec.getParams() == null) {
            return out;
        }
        for (com.smartdock.assistant.spi.BizParamSpec p : spec.getParams()) {
            if (input.containsKey(p.getName())) {
                out.put(p.getName(), input.get(p.getName()));
            }
        }
        return out;
    }
}
