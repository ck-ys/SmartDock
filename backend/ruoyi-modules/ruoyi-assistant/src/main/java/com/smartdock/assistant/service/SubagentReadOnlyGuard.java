package com.smartdock.assistant.service;

import org.dromara.common.core.exception.ServiceException;

/**
 * 子会话只读边界守卫（20261218 子智能体 + 联网搜索，WP-G）。
 *
 * <p>子会话 threadId 固定为 {@code <parentThreadId>#sub:<runId>}（不写 assistant_conversation），
 * 子会话没有输入框、确认、审批、写文件等交互入口。现有面向父会话的写 / 停止 / 确认 / 执行
 * 端点若被传入子会话 threadId，必须按 403 拒绝，不能静默返回成功或伪造 200；读端点
 * （列表 / 内容 / 状态）不调用本守卫。</p>
 *
 * <p>纯静态工具：调用方显式传「生效租户」（动态租户优先，别在控制器里重新猜请求线程的旧登录
 * 快照）；租户只用于可选的运行表兜底查询，不依赖请求 ThreadLocal。</p>
 */
public final class SubagentReadOnlyGuard {

    /** 子会话 threadId 固定标记：{@code <parentThreadId>#sub:<runId>} */
    public static final String SUB_THREAD_MARKER = "#sub:";

    /** 只读边界拒绝文案（前端可直接展示） */
    public static final String READONLY_MESSAGE = "子会话只读，请在父会话操作";

    /** 拒绝业务码（全局异常处理器按 R.fail(403) 回出） */
    public static final int FORBIDDEN_CODE = 403;

    /**
     * 运行表存在性查询接入点（可选）。
     *
     * <p>WP-A 的 {@code AssistantSubagentRunMapper} 落盘后由主代理注册：
     * {@code SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> runMapper.exists(tenantId, runId))}。
     * 未注册时仅靠 {@code #sub:} 标记拦截全部子会话标识；注册后额外按
     * {@code tenant_id + subagent_run_id} 兜底，防止不带标记的裸 runId 当 threadId 传入。</p>
     */
    @FunctionalInterface
    public interface RunIdLookup {
        boolean exists(String tenantId, String runId);
    }

    private static volatile RunIdLookup runIdLookup;

    private SubagentReadOnlyGuard() {
    }

    /** 可写入口守卫：语义与 {@link #assertNotSubagentThread(String, String)} 相同 */
    public static void assertWritable(String tenantId, String threadId) {
        assertNotSubagentThread(tenantId, threadId);
    }

    /** 子会话 threadId 一律 403；空/null 放行（读接口不应调用本方法） */
    public static void assertNotSubagentThread(String tenantId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        if (isSubagentThread(threadId)) {
            throw forbidden();
        }
        RunIdLookup lookup = runIdLookup;
        if (lookup == null || tenantId == null || tenantId.isBlank()) {
            return;
        }
        String runId = subRunId(threadId);
        String candidate = runId != null ? runId : threadId;
        if (lookup.exists(tenantId, candidate)) {
            throw forbidden();
        }
    }

    /** 标记判定（纯函数）：threadId 含 {@code #sub:} 即子会话；空值=false */
    public static boolean isSubagentThread(String threadId) {
        return threadId != null && threadId.contains(SUB_THREAD_MARKER);
    }

    /** 取子会话 runId（纯函数）：{@code <parent>#sub:<runId>} 的后半段；无标记或空尾返回 null */
    public static String subRunId(String threadId) {
        if (threadId == null) {
            return null;
        }
        int idx = threadId.indexOf(SUB_THREAD_MARKER);
        if (idx < 0) {
            return null;
        }
        String runId = threadId.substring(idx + SUB_THREAD_MARKER.length());
        return runId.isBlank() ? null : runId;
    }

    /** 注册 / 清除可选运行表兜底查询（传 null 清除；主代理集成时注册，单测也可替换） */
    public static void configureRunIdLookup(RunIdLookup lookup) {
        runIdLookup = lookup;
    }

    private static ServiceException forbidden() {
        return new ServiceException(READONLY_MESSAGE, FORBIDDEN_CODE);
    }
}
