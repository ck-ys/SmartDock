package com.smartdock.assistant.engine.runtime;

import com.smartdock.assistant.engine.runtime.RuntimeProbe;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * 跑脚本的沙箱执行者（运行环境与工具链板 R16-2 / R13，2026-12-09）。
 *
 * <p>旧的运行代理删掉之后，后端不再自己起容器，也不再有这个中间进程：
 * 体检和跑脚本都通过这个接口交给 OpenSandbox 的 server。生产实现是
 * {@link OpenSandboxClient}（官方 Java SDK）；单测用脚本化替身，不连网、不起容器。</p>
 *
 * <p>核心只留五件事：探活、体检、跑、杀、清场；设置页试跑 / 活跃沙箱数 / 最近沙箱 id 用默认方法提供
 * （不支持的替身不用改签名）。路径换算、镜像 digest 校验、输出截断、并发槽位这些规则不在这里——它们
 * 要么在 {@link OpenSandboxClient} 里（路径 / 镜像），要么在
 * {@link com.smartdock.assistant.engine.tools.RuntimeExecTool} 里（截断 / 槽位）。</p>
 */
public interface SandboxRunner {

    /** 服务端探活的结果：ready=false 时 detail 是给人看的原因 */
    record Ping(boolean ready, String detail, String image, String hostWorkspace) {
    }

    /** 缺件卡的一行：key 稳定标识、label 给人看、impact 说「缺了会怎样」 */
    record Missing(String key, String label, String impact) {
    }

    /** 在测试沙箱里量到的六道墙：身份、网卡、内存上限、进程数上限、能力位、根目录是否只读（null＝没量到） */
    record Facts(String uid, List<String> net, Long memoryMaxBytes, Integer pidsMax, String capEff,
                 Boolean rootReadOnly) {
    }

    /** 体检小房间那一趟的结果：目录进得去出得来、退出码、量到的墙、宿主机路径、缺件 */
    record Probe(boolean mountOk, Integer exitCode, Facts facts, String mappedDir, String stdout,
                 String stderr, long durationMs, List<Missing> missing, List<String> readyTools) {
    }

    /** 跑脚本那一趟的结果 */
    record Run(boolean ok, Integer exitCode, boolean timedOut, boolean oomSuspected, String stdout,
               String stderr, long durationMs) {
    }

    /** 设置页试跑（约 5 秒固定脚本）的结果；峰值指标来自运行期间采样，失败也尽量带回已有采样 */
    record TrialOutcome(boolean ok, Integer exitCode, boolean timedOut, long durationMs,
                        Float peakCpuPercent, Float peakMemoryUsedInMiB,
                        Long diskUsedBytes, Integer diskLimitMiB,
                        boolean destroyed, String error) {
    }

    /** 沙箱路线报错：code 是稳定错误码，httpStatus 是服务端状态（没有＝0），消息永不含钥匙 */
    final class SandboxRunException extends IOException {

        private final String code;
        private final int httpStatus;

        public SandboxRunException(String code, int httpStatus, String message) {
            super(message);
            this.code = code == null || code.isBlank() ? "SANDBOX_ERROR" : code;
            this.httpStatus = httpStatus;
        }

        public String code() {
            return code;
        }

        public int httpStatus() {
            return httpStatus;
        }
    }

    /** 地址 + 钥匙都配了才算这条路线（否则退回本地 docker 路线，开发机行为不变） */
    boolean configured();

    /** 体检第一步：连得上 server 吗、钥匙认不认（5 秒级） */
    Ping ping(Duration timeout);

    /** 用前探活：3 秒内给结论（只看 server，不建房） */
    Ping pingQuick(Duration timeout);

    /** 体检第三/二步：建一个测试沙箱，量六道墙、验文件进出、跑工具自检，用完即删 */
    Probe probe(Path localDir, String jobId, Duration timeout) throws SandboxRunException;

    /**
     * 跑一个任务。{@code listener} 收实时输出（为空＝只收回包里的开头一段）；
     * {@code timeoutSeconds} 由服务端强杀，调用方不用自己计时。
     */
    Run run(Path localDir, String jobId, String command, int timeoutSeconds,
            StreamingCommandRunner.OutputListener listener) throws SandboxRunException, InterruptedException;

    /**
     * 按任务号杀沙箱（尽力而为：找不到就找带这个任务号标签的）。
     * 返回这次杀成功没有——调用方的收场文案按它写，不再「失败了也写已强拆」（Q1-1·24，2026-12-10）。
     * 没有找到任何沙箱＝没有东西可杀，也按成功算（不会留下孤儿）。
     */
    boolean kill(String jobId, Duration timeout);

    /** 清掉带我们标签、起了超过 maxAge 的沙箱；返回杀掉的个数 */
    int sweepOrphans(Duration maxAge);

    /** Q17：单台运行中沙箱的实时采样（SDK 指标 + 工作区磁盘采样；失败时 error 非空） */
    record LiveMetric(String jobId, String sandboxId, String kind,
                      Float cpuCount, Float cpuUsedPercentage,
                      Float memoryTotalInMiB, Float memoryUsedInMiB,
                      Long timestamp,
                      Long diskUsedBytes, Integer diskLimitMiB, String error) {
    }

    /**
     * Q17：当前运行中的沙箱实时指标（只读、不落库）。默认空列表＝不支持/未配置，
     * OpenSandboxClient 覆盖为调用 SDK {@code Sandbox.getMetrics()} + 磁盘采样。
     */
    default List<LiveMetric> liveMetrics(Duration timeout) {
        return List.of();
    }

    /**
     * 设置页试跑（不落库、用完即销毁）。默认不支持；OpenSandboxClient 覆盖为真实建沙箱并采样。
     */
    default TrialOutcome trial(Path localDir, String trialId, String script, int timeoutSeconds)
        throws SandboxRunException, InterruptedException {
        throw new SandboxRunException("UNSUPPORTED", 0, "当前沙箱执行方式不支持试跑");
    }

    /** 当前进程登记在案的运行中沙箱数量（含试跑）；默认 0＝不支持/没有 */
    default int activeCount() {
        return 0;
    }

    /** 最近一次 run 的沙箱 id（按 jobId 查，供结构化日志使用）；默认 null */
    default String lastSandboxId(String jobId) {
        return null;
    }
}
