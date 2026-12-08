package com.smartdock.assistant.engine.runtime;

/**
 * 「运行脚本」此刻能不能放出来（写文件总板 v1.2 Q2-2 / Q4-1 / Q5-1，2026-12-06）。
 *
 * <p>判据只有两条同时成立：管理员打开过开关，且最近一次体检 / 用前探活是通的。
 * 任一不成立＝不注册 {@code execute} 工具（助手明说「这项需要运行环境，找管理员开」，
 * 绝不悄悄改成不隔离地跑）。</p>
 *
 * <p>进程内静态暂存，由 {@code AssistantRuntimeService} 在启动、开关、复检、探活失败时更新；
 * {@code ToolRegistry} 建规则时读它。</p>
 */
public final class AssistantRuntimeGate {

    private static volatile boolean ready;

    private AssistantRuntimeGate() {
    }

    public static void set(boolean value) {
        ready = value;
    }

    public static boolean ready() {
        return ready;
    }
}
