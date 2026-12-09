package com.smartdock.assistant.engine.runtime;

import java.util.function.Supplier;

/**
 * 沙箱执行者的进程内静态桥（照 {@link AssistantRuntimeProbeHolder} 的写法；旧的运行代理删掉后的替代，
 * 运行环境与工具链板 R16-2 / R13，2026-12-09）。
 *
 * <p>「跑脚本」工具在 engine 层，客户端由 service 层装配（没配沙箱服务 ＝ null）；为了不给
 * {@code ToolDeps} 加字段，这里挂一个静态桥：{@code AssistantRuntimeService} 启动时把「怎么取客户端」
 * 绑上来，工具层用 {@link #get()} 取。</p>
 *
 * <p>没绑（单测 / 服务没起来 / 没配沙箱服务）＝ {@link #get()} 回 null——调用方按「没配」处理，
 * 走自己的本地路线，绝不悄悄当它可用。</p>
 *
 * <p><b>绑「每次现取」而不是快照</b>：Spring 不保证 {@code RuntimeConfig}（@Value 发布到静态字段）
 * 先于 {@code AssistantRuntimeService} 初始化；快照可能绑成 null，之后整个进程静默走本地路线
 * （2026-12-09 STEP 2 真机验收抓到的真缺陷，原来那座静态桥同因）。</p>
 */
public final class AssistantRuntimeSandboxHolder {

    private static final Supplier<SandboxRunner> NONE = () -> null;

    private static volatile Supplier<SandboxRunner> supplier = NONE;

    private AssistantRuntimeSandboxHolder() {
    }

    /** 绑定一个现成的客户端（传 null＝解绑，按「没配沙箱服务」处理） */
    public static void bind(SandboxRunner bound) {
        supplier = bound == null ? NONE : () -> bound;
    }

    /** 绑一个「每次现取」的来源（生产路径用这个）：不受 bean 初始化顺序影响。传 null＝解绑。 */
    public static void bindSupplier(Supplier<SandboxRunner> source) {
        supplier = source == null ? NONE : source;
    }

    /** 没配沙箱服务（没绑）＝ null；调用方据此走自己的路，不许当它可用 */
    public static SandboxRunner get() {
        return supplier.get();
    }
}
