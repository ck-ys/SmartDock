package com.smartdock.assistant.engine.runtime;

/**
 * broker 客户端的进程内静态桥（照 {@link AssistantRuntimeProbeHolder} 的写法，运行环境与工具链板 R2-1，2026-12-08）。
 *
 * <p>「跑脚本」工具在 engine 层，客户端由 service 层装配（没配 broker ＝ null）；为了不给
 * {@code ToolDeps} 加第 13 个字段（每个构造点都要跟着改），这里挂一个静态桥：
 * {@code AssistantRuntimeService} 启动时把工厂建的客户端绑上来，工具层用 {@link #get()} 取。</p>
 *
 * <p>没绑（单测 / 服务没起来 / 没配 broker）＝ {@link #get()} 回 null——调用方按「没配 broker」
 * 处理，走自己的本地路线，绝不悄悄当它可用。</p>
 */
public final class AssistantRuntimeBrokerHolder {

    private static volatile RuntimeBrokerClient client;

    private AssistantRuntimeBrokerHolder() {
    }

    /** 绑定（传 null＝解绑，按「没配 broker」处理） */
    public static void bind(RuntimeBrokerClient bound) {
        client = bound;
    }

    /** 没配 broker（没绑）＝ null；调用方据此走自己的路，不许当它可用 */
    public static RuntimeBrokerClient get() {
        return client;
    }
}
