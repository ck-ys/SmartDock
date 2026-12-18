package com.smartdock.assistant.engine.runtime;

import java.util.Map;

/**
 * Q17（2026-12-16 拍板）：平台级沙箱资源参数进程内快照。
 *
 * <p>默认 1 核 CPU / 512 MiB 内存 / 1024 MiB 写盘看门狗软上限；数据库里保存一份
 * （assistant_sandbox_config 全局 000000 行），启动后与每次保存/读取时发布到这里。
 * OpenSandboxClient 新建沙箱时读 {@link #resources()}，不再写死 Map.of("cpu","1","memory","512Mi")；
 * 磁盘上限发布给 {@link RuntimeConfig#scriptDiskLimitBytes()}，由 ScriptDiskWatchdog 作为
 * <b>软上限·非硬配额</b>执行（Docker 后端可能忽略 resource 限制，issue #2632）。</p>
 */
public final class SandboxResourceConfig {

    public static final int DEFAULT_CPU = 1;
    public static final int DEFAULT_MEMORY_MIB = 512;
    public static final int DEFAULT_DISK_WATCHDOG_MIB = 1024;
    public static final int MIN_CPU = 1;
    public static final int MAX_CPU = 64;
    public static final int MIN_MEMORY_MIB = 128;
    public static final int MAX_MEMORY_MIB = 65536;
    public static final int MIN_DISK_WATCHDOG_MIB = 128;
    public static final int MAX_DISK_WATCHDOG_MIB = 1048576;

    private static volatile int cpu = DEFAULT_CPU;
    private static volatile int memoryMiB = DEFAULT_MEMORY_MIB;
    private static volatile int diskWatchdogMiB = DEFAULT_DISK_WATCHDOG_MIB;

    private SandboxResourceConfig() {
    }

    /** 建沙箱下发的 OpenSandbox resource 映射：cpu 为核数、memory 带 Mi 后缀 */
    public static Map<String, String> resources() {
        return Map.of("cpu", String.valueOf(cpu), "memory", memoryMiB + "Mi");
    }

    public static int cpu() {
        return cpu;
    }

    public static int memoryMiB() {
        return memoryMiB;
    }

    public static int diskWatchdogMiB() {
        return diskWatchdogMiB;
    }

    /** 磁盘看门狗软上限（字节） */
    public static long diskLimitBytes() {
        return diskWatchdogMiB * 1024L * 1024L;
    }

    /** 发布生效值（保存配置/启动加载/读取配置时调用）；同时同步 RuntimeConfig 的看门狗上限。 */
    public static void apply(int nextCpu, int nextMemoryMiB, int nextDiskWatchdogMiB) {
        if (nextCpu < MIN_CPU || nextCpu > MAX_CPU
            || nextMemoryMiB < MIN_MEMORY_MIB || nextMemoryMiB > MAX_MEMORY_MIB
            || nextDiskWatchdogMiB < MIN_DISK_WATCHDOG_MIB || nextDiskWatchdogMiB > MAX_DISK_WATCHDOG_MIB) {
            applyDefaults();
            return;
        }
        cpu = nextCpu;
        memoryMiB = nextMemoryMiB;
        diskWatchdogMiB = nextDiskWatchdogMiB;
        RuntimeConfig.publishDiskLimitBytes(diskLimitBytes());
    }

    public static void applyDefaults() {
        applyRaw(DEFAULT_CPU, DEFAULT_MEMORY_MIB, DEFAULT_DISK_WATCHDOG_MIB);
    }

    private static void applyRaw(int nextCpu, int nextMemoryMiB, int nextDiskWatchdogMiB) {
        cpu = nextCpu;
        memoryMiB = nextMemoryMiB;
        diskWatchdogMiB = nextDiskWatchdogMiB;
        RuntimeConfig.publishDiskLimitBytes(diskLimitBytes());
    }
}
