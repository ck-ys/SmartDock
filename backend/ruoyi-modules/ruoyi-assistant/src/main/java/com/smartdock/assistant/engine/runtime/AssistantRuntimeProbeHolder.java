package com.smartdock.assistant.engine.runtime;

import java.util.function.Supplier;

/**
 * 「用前探活」的进程内入口（写文件总板 v1.2 Q5-1，2026-12-06）。
 *
 * <p>工具类在 engine 层，运行环境的开关与落库在 service 层；为了不给 {@code ToolDeps}
 * 加第 12 个字段（每个构造点都要跟着改），这里挂一个静态桥：{@code AssistantRuntimeService}
 * 启动时把 {@link AssistantRuntimeService#probeForUse()} 绑上来，工具执行前调 {@link #probe()}。</p>
 *
 * <p>没绑（单测 / 服务没起来）= 按「管理员没有打开」处理——这一趟不跑，绝不悄悄改成不隔离地跑。</p>
 */
public final class AssistantRuntimeProbeHolder {

    /** 没绑时的答案：与 service 的「没打开」同口径 */
    private static final Supplier<RuntimeProbe.Step> NOT_BOUND =
        () -> new RuntimeProbe.Step(false, "管理员没有打开运行环境");

    private static volatile Supplier<RuntimeProbe.Step> supplier = NOT_BOUND;

    private AssistantRuntimeProbeHolder() {
    }

    public static void bind(Supplier<RuntimeProbe.Step> probe) {
        supplier = probe == null ? NOT_BOUND : probe;
    }

    public static RuntimeProbe.Step probe() {
        Supplier<RuntimeProbe.Step> s = supplier;
        try {
            return s.get();
        } catch (RuntimeException e) {
            return new RuntimeProbe.Step(false, "运行环境探活失败：" + e.getMessage());
        }
    }
}
