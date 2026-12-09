package com.smartdock.assistant.engine.runtime;

/**
 * 运行环境体检器的统一接口（运行环境与工具链板 R2-1，2026-12-08）。
 *
 * <p>本地路线的实现是 {@link RuntimeProbe}（后端自己敲 docker 命令）；沙箱路线的实现是
 * {@link SandboxRuntimeProbe}（体检交给 OpenSandbox 的 server）。开关、重新检测、每天复检、用前探活、闸自愈
 * 五个口都只认这个接口——配没配沙箱服务决定工厂给哪一个，上层不自己判。</p>
 */
public interface RuntimeChecker {

    /** 三步全跑（打开开关 / 重新检测 / 每天复检 / 自愈复检用） */
    RuntimeProbe.Outcome fullCheck();

    /** 用前探活：只探「这条路现在通不通」（3 秒档，免得一次探活把一轮对话拖住） */
    RuntimeProbe.Step probeBeforeUse();
}
