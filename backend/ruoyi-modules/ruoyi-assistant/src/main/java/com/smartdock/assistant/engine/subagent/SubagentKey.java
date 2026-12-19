package com.smartdock.assistant.engine.subagent;

/**
 * 子智能体标识与计费场景后缀（执行计划 §5.1 / §4.6，2026-12-19）。
 *
 * <p>为什么集中在这里：childKey 是读后写账本、工具守卫、RuntimeContext 与计费装饰器的公共键，
 * 场景后缀进 {@code ai_usage_detail.scene varchar(64)}，超长会被数据库截断/报错；把计算与预算
 * 校验放纯函数里，单测可直接钉住。</p>
 */
public final class SubagentKey {

    /** 子体会话键分隔符（WP-C 的 WebSearchTools 也按 {@code #sub:} 剥回父 thread） */
    public static final String SUB_SEPARATOR = "#sub:";
    private static final String SCENE_PREFIX = "|subagent:";
    private static final int SCENE_MAX = 64;

    private SubagentKey() {
    }

    /**
     * 子体会话/线程标识：固定 {@code parentThreadId + "#sub:" + runId}（不插 assistant_conversation，
     * 避免子体被会话列表当成用户新建会话）。
     */
    public static String childKey(String parentThreadId, String runId) {
        if (parentThreadId == null || parentThreadId.isBlank()) {
            throw new IllegalArgumentException("父会话标识不能为空");
        }
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("子体运行标识不能为空");
        }
        return parentThreadId.trim() + SUB_SEPARATOR + runId.trim();
    }

    /** 计费场景后缀：只取 runId 后 8 位，绝不拼完整 19/32 位 id（scene 列 varchar(64)） */
    public static String sceneTag(String runId) {
        String id = runId == null ? "" : runId.trim();
        String tail = id.length() <= 8 ? id : id.substring(id.length() - 8);
        return SCENE_PREFIX + tail;
    }

    /**
     * 按 {@code BillingModelDecorator} 的场景拼法预演最终 scene，用于长度预算断言。
     * 实际 seq 从 1 开始按模型调用次数递增（单子体一般 &lt; 1000）。
     */
    public static String billingScene(long seq, String runId, String threadKey, boolean estimated) {
        return "assist:chat:seq" + seq + sceneTag(runId)
            + (threadKey != null && threadKey.length() >= 8
                ? ":th" + threadKey.substring(threadKey.length() - 8) : "")
            + (estimated ? "|est" : "");
    }

    /**
     * 构造子体模型装饰器前的硬断言：按 6 位序号（单子体最多几十轮模型调用，6 位足够宽）与估算标记
     * 预演 scene 长度，超过 varchar(64) 直接抛错，避免落账时才被数据库截断。
     */
    public static void requireSceneBudget(String runId, String childKey) {
        String worst = billingScene(999_999L, runId, childKey, true);
        if (worst.length() > SCENE_MAX) {
            throw new IllegalArgumentException("子体计费 scene 超过 varchar(" + SCENE_MAX + ")：" + worst.length());
        }
    }
}
