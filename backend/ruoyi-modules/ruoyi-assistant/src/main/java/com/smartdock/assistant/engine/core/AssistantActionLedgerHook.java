package com.smartdock.assistant.engine.core;

import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.service.AssistantActionService;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 写操作审计挂钩（三批③，2026-11-01）：工具执行前后向动作账本落行/收口——
 * 放行执行走完 EXECUTING→DONE/FAILED 全生命周期，release_mode 按
 * {@link AssistantReleaseMode#resolve} 建时快照判定。
 *
 * <p><b>非中间件——工具层挂钩</b>：账本行的粒度是「一次工具执行」而非「一次 run」，
 * 挂在 BizToolAgentAdapter/MemoryTools 执行体前后，天然与实际执行对齐（含平台
 * 放行的 save_memory）。hook 内含 {@link ProviderToolRegistry.AuditScope}，
 * 构造时快照档位（levelAtBuild）与放行集，无需另接集合。</p>
 *
 * <p><b>放行集只有业务工具，内置工具要另记一笔</b>（glm54 P1-2，2026-12-06）：{@code AuditScope}
 * 只收业务工具（BizToolProvider）的放行名，内置的写 / 改文件不在里面。第四档「自动改文件」下
 * 它们是真自动执行——{@link ToolRegistry#registerAll} 建放行规则时顺手调
 * {@link #markAutoAllowedAtBuild} 登记，这里落账时与放行集一起看；不补这一笔，自动改的文件
 * 会在审计页记成「确认后执行」，用户根本没确认过。</p>
 *
 * <p><b>失败不连坐</b>：账本写入/收口失败只 warn 不炸工具执行（对齐 enricher
 * 拒绝留痕的口径）——代价是极端故障下漏行，日志留痕可查。</p>
 *
 * <p>幂等键 {@code assistant:{tenant}:{runRef}:{tool}:{seq}}（seq=hook 实例自增计数器，
 * 同一 run 内多笔写操作不撞键）；runId 线程换乘时降级 UUID
 * （{@link AssistantRunContext} javadoc 登记的既有限制——审计四维不含 runId，不受影响）。</p>
 */
@Slf4j
public class AssistantActionLedgerHook {

    /** 幂等键列宽（与 recordRejected 同口径：超长截断防插入报错被吞成 warn=审计静默丢失） */
    static final int KEY_MAX = 128;

    /**
     * 账本写入口（纯单测造假点——生产由 {@link #AssistantActionLedgerHook(AssistantActionService,
     * String, Long, String, ProviderToolRegistry.AuditScope)} 用 AssistantActionService 直连）。
     */
    public interface Port {

        /** 落行（EXECUTING 起步）返回行 id */
        Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                  String argsJson, String idempotencyKey, String releaseMode);

        /** 收口（ok=DONE / 非 ok=FAILED；refId 非空时结果摘要钉「（记录 #id）」尾段） */
        void finish(Long rowId, boolean ok, String summary, Long refId);
    }

    private final Port port;
    private final String tenantId;
    private final Long userId;
    private final String threadId;
    private final ProviderToolRegistry.AuditScope scope;
    /** 建 agent 时的自主权档位快照——与 scope 同刻取值，auto/once 分流不读执行时现值 */
    private final String levelAtBuild;
    /**
     * 建 agent 时按档位直接放行的内置工具名（{@link #markAutoAllowedAtBuild} 登记）。
     * 并发集：登记在建 agent 的线程，读取在工具执行线程。
     */
    private final Set<String> builtinAutoAllowed = ConcurrentHashMap.newKeySet();
    /** 同一 hook（=同一会话 agent）内的动作序，幂等键去重用 */
    private final AtomicLong seq = new AtomicLong();

    public AssistantActionLedgerHook(AssistantActionService actionService, String tenantId, Long userId,
                                     String threadId, ProviderToolRegistry.AuditScope scope) {
        this(actionService, tenantId, userId, threadId, scope,
            AssistantActionService.Trace.sameTenant(tenantId, null));
    }

    /**
     * Q22-1⑤：带跨租户留痕的构造入口。tenantId 传被操作目标租户，trace 传真实操作人/登录租户/
     * 平台管理员标记；旧 5 参构造按同租户补齐（行为不变）。
     */
    public AssistantActionLedgerHook(AssistantActionService actionService, String tenantId, Long userId,
                                     String threadId, ProviderToolRegistry.AuditScope scope,
                                     AssistantActionService.Trace trace) {
        this(new ServicePort(actionService, trace), tenantId, userId, threadId, scope);
    }

    public AssistantActionLedgerHook(Port port, String tenantId, Long userId, String threadId,
                                     ProviderToolRegistry.AuditScope scope) {
        this.port = port;
        this.tenantId = tenantId;
        this.userId = userId;
        this.threadId = threadId;
        this.scope = scope;
        this.levelAtBuild = AssistantAutonomyHolder.level(threadId);
    }

    /**
     * 建 agent 时登记「这个内置工具是按档位直接放行的」——{@link ToolRegistry#registerAll} 建放行规则时调用。
     * 与 scope / levelAtBuild 同属建时快照：这个 hook 只服务这一次装配，换档位会建新 hook，不会带着旧登记。
     */
    public void markAutoAllowedAtBuild(String toolName) {
        if (toolName != null && !toolName.isBlank()) {
            builtinAutoAllowed.add(toolName);
        }
    }

    /**
     * 执行前落行（EXECUTING）。返回行 id 供 {@link #finish} 收口；任何异常只 warn 返回
     * null——审计失败绝不炸工具执行（null 行 id 时 finish 为 no-op，工具行为与无 hook 一致）。
     */
    public Long open(String toolName, String argsJson) {
        try {
            // 第二参只来自建时快照（scope.autonomyAllowed ＋ 登记过的内置自动放行工具），不得用
            // writeTools.contains——否则 always 档经确认卡放行的执行会全被误记成 auto/once
            boolean autoAtBuild = (scope != null && scope.autonomyAllowed().contains(toolName))
                || builtinAutoAllowed.contains(toolName);
            String releaseMode = AssistantReleaseMode.resolve(toolName, autoAtBuild, levelAtBuild);
            String runRef = AssistantRunContext.currentRunId();
            if (runRef == null || runRef.isBlank()) {
                runRef = UUID.randomUUID().toString();
            }
            long n = seq.incrementAndGet();
            return port.open(tenantId, userId, runRef, threadId, toolName, argsJson,
                buildKey(tenantId, runRef, toolName, n), releaseMode);
        } catch (Throwable t) {
            // 连 Error 一起收口（沙箱欠账清点板 Q1-1·15，2026-12-10）：内存溢出这类错误不是 Exception，
            // 原来会从这里逃出去——工具执行线程拿不到行号，账本也就没有「失败」这一笔可写。
            // 这里只记日志、返回 null（finish 对 null 是 no-op），工具行为与无账本时一致。
            log.warn("[AssistantActionAudit] 账本落行失败（不炸工具执行）tool={}: {}", toolName, t.toString());
            return null;
        }
    }

    /** 执行后收口（DONE/FAILED）；rowId=null（未落行/落行失败）时 no-op */
    public void finish(Long rowId, boolean ok, String summary, Long refId) {
        if (rowId == null) {
            return;
        }
        try {
            port.finish(rowId, ok, summary, refId);
        } catch (Throwable t) {
            // 同 open：收口时抛 Error 也要咽下去，否则这一笔停在 EXECUTING 而调用方已经拿到失败回话。
            log.warn("[AssistantActionAudit] 账本收口失败 rowId={}: {}", rowId, t.toString());
        }
    }

    /** 幂等键拼接（纯函数）：超 128 截断（对齐 recordRejected :89-90 口径）。
     *  public=跨模块单测锚点（ruoyi-admin 的 AssistantActionAuditTest 直调） */
    public static String buildKey(String tenantId, String runRef, String toolName, long seqNo) {
        String key = "assistant:" + tenantId + ":" + runRef + ":" + toolName + ":" + seqNo;
        return key.length() > KEY_MAX ? key.substring(0, KEY_MAX) : key;
    }

    /**
     * 从工具结果 data 取回执锚点（纯函数）：读 "taskId" 数字（create_task 落任务行 id，
     * 供④撤回直读）。垃圾值/缺键→null（不猜）。public=跨模块单测锚点（同 buildKey）。
     */
    public static Long refIdOf(Object data) {
        if (!(data instanceof Map<?, ?> map)) {
            return null;
        }
        Object v = map.get("taskId");
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }

    /**
     * 从文件工具结果取回执锚点（纯函数）：path ＋ version → {@code compare.md#v3}。
     * 写文件三件没有 taskId 可钉（{@link #refIdOf} 只认任务行 id），审计摘要用这个字符串尾巴
     * 指回「哪个文件的第几版」。缺键/坏值/版本非正→null（不猜）。public=跨模块单测锚点。
     */
    public static String fileRefOf(Object data) {
        if (!(data instanceof Map<?, ?> map)) {
            return null;
        }
        Object p = map.get("path");
        Object v = map.get("version");
        if (!(p instanceof CharSequence path) || path.toString().isBlank()) {
            return null;
        }
        long version;
        if (v instanceof Number n) {
            version = n.longValue();
        } else if (v instanceof CharSequence s && !s.toString().isBlank()) {
            try {
                version = Long.parseLong(s.toString().trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        } else {
            return null;
        }
        return version > 0 ? path.toString().trim() + "#v" + version : null;
    }

    /** AssistantActionService → Port 适配 */
    private record ServicePort(AssistantActionService service,
                               AssistantActionService.Trace trace) implements Port {

        @Override
        public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                         String argsJson, String idempotencyKey, String releaseMode) {
            AssistantActionService.OpenResult r = service.openExecution(
                tenantId, userId, runId, threadId, toolName, argsJson, idempotencyKey, releaseMode, trace);
            return r == null || r.row() == null ? null : r.row().getId();
        }

        @Override
        public void finish(Long rowId, boolean ok, String summary, Long refId) {
            if (ok) {
                service.markDone(rowId, summary, refId);
            } else {
                service.markFailed(rowId, summary, refId);
            }
        }
    }
}
