package com.smartdock.assistant.engine.runtime;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 运行环境的命令行口径与路线判定（{@code assistant.runtime.*}）。
 *
 * <p>体检器和跑脚本工具必须用同一个 docker 命令：{@link RuntimeProbeFactory} 启动时把 yml 里的值
 * 发布到这里，工具类在 engine 层直接读，不新增 {@code ToolDeps} 字段（record 每加一个字段，
 * 所有构造点都要跟着改）。单测 / 非 Spring 场景默认 {@code docker}。</p>
 *
 * <p>路线（运行环境与工具链板 R16-2 / R13，2026-12-09）：{@code sandbox-url} 与
 * {@code sandbox-api-key} 两个都非空＝沙箱路线（体检和跑脚本都交给 OpenSandbox 的 server，
 * 后端不装 docker、不接控制通道）；否则＝本地路线（后端自己敲 docker 命令，开发机行为同以前）。
 * 钥匙只进 SDK 的鉴权头，永不进日志。</p>
 */
@Component
public class RuntimeConfig {

    /** 写盘看门狗上限的缺省（MB）：裁定 4 拍板的 1 GB */
    private static final long DEFAULT_DISK_LIMIT_MB = 1024L;
    /** 前台等多久转后台（秒）：板 v2.3 3B 决定①「前台 120 秒转后台，不杀」 */
    private static final int DEFAULT_FOREGROUND_SECONDS = 120;
    /** 连续多久零输出提示「疑似卡住」（秒）：板 v2.3 3B 决定②「300 秒只提示、不自动杀」 */
    private static final int DEFAULT_IDLE_WARN_SECONDS = 300;

    private static volatile String dockerBin = "docker";
    private static volatile String sandboxUrl = "";
    private static volatile String sandboxApiKey = "";
    private static volatile String sandboxImage = "";
    private static volatile String sandboxHostWorkspace = "";
    /** 写盘看门狗的上限（字节）。缺省 1024 MB（裁定 4：一次跑飞的脚本最长 4 小时，不能让它把盘写满） */
    private static volatile long scriptDiskLimitBytes = DEFAULT_DISK_LIMIT_MB * 1024L * 1024L;
    private static volatile int foregroundSeconds = DEFAULT_FOREGROUND_SECONDS;
    private static volatile int idleWarnSeconds = DEFAULT_IDLE_WARN_SECONDS;

    @Value("${assistant.runtime.docker-bin:docker}")
    private String configured;

    @Value("${assistant.runtime.sandbox-url:}")
    private String configuredSandboxUrl;

    @Value("${assistant.runtime.sandbox-api-key:}")
    private String configuredSandboxApiKey;

    @Value("${assistant.runtime.sandbox-image:}")
    private String configuredSandboxImage;

    @Value("${assistant.runtime.sandbox-host-workspace:}")
    private String configuredSandboxHostWorkspace;

    @Value("${assistant.runtime.script-disk-limit-mb:1024}")
    private String configuredDiskLimitMb;

    @Value("${assistant.runtime.foreground-seconds:120}")
    private String configuredForegroundSeconds;

    @Value("${assistant.runtime.idle-warn-seconds:300}")
    private String configuredIdleWarnSeconds;

    @PostConstruct
    void publish() {
        String v = configured == null ? "" : configured.trim();
        dockerBin = v.isEmpty() ? "docker" : v;
        sandboxUrl = normalized(configuredSandboxUrl);
        sandboxApiKey = normalized(configuredSandboxApiKey);
        sandboxImage = normalized(configuredSandboxImage);
        sandboxHostWorkspace = normalized(configuredSandboxHostWorkspace);
        scriptDiskLimitBytes = diskLimitBytes(configuredDiskLimitMb);
        foregroundSeconds = seconds(configuredForegroundSeconds, DEFAULT_FOREGROUND_SECONDS);
        idleWarnSeconds = seconds(configuredIdleWarnSeconds, DEFAULT_IDLE_WARN_SECONDS);
    }

    public static String dockerBin() {
        return dockerBin;
    }

    /** 沙箱服务地址（yml: assistant.runtime.sandbox-url）；空串＝没配 */
    public static String sandboxUrl() {
        return sandboxUrl;
    }

    /** 沙箱服务钥匙（yml: assistant.runtime.sandbox-api-key）；空串＝没配。只进鉴权头，永不进日志 */
    public static String sandboxApiKey() {
        return sandboxApiKey;
    }

    /** 固定镜像（yml: assistant.runtime.sandbox-image）；必须是 digest 形状（见 OpenSandboxClient#pinned） */
    public static String sandboxImage() {
        return sandboxImage;
    }

    /** 会话文件夹根目录在宿主机上的路径（yml: assistant.runtime.sandbox-host-workspace） */
    public static String sandboxHostWorkspace() {
        return sandboxHostWorkspace;
    }

    /** 地址与钥匙都非空＝沙箱路线；否则本地路线（开发机行为） */
    public static boolean sandboxConfigured() {
        return !sandboxUrl.isEmpty() && !sandboxApiKey.isEmpty();
    }

    /** 单测旋钮：直接改静态值（Spring 场景由 publish() 覆盖）；只动地址与钥匙 */
    public static void publishSandboxForTest(String url, String key) {
        sandboxUrl = normalized(url);
        sandboxApiKey = normalized(key);
    }

    /** 单测旋钮：连固定镜像与宿主目录一起摆好 */
    public static void publishSandboxForTest(String url, String key, String image, String hostWorkspace) {
        publishSandboxForTest(url, key);
        sandboxImage = normalized(image);
        sandboxHostWorkspace = normalized(hostWorkspace);
    }

    /** 写盘看门狗的上限（字节；yml: assistant.runtime.script-disk-limit-mb，W3b 附录 A.2 ④） */
    public static long scriptDiskLimitBytes() {
        return scriptDiskLimitBytes;
    }

    /** 前台等多久转后台（秒；yml: assistant.runtime.foreground-seconds，缺省 120） */
    public static int foregroundSeconds() {
        return foregroundSeconds;
    }

    /** 连续零输出多久提示「疑似卡住」（秒；yml: assistant.runtime.idle-warn-seconds，缺省 300） */
    public static int idleWarnSeconds() {
        return idleWarnSeconds;
    }

    /** 单测旋钮：把前台等待缩到几秒，免得每条后台用例都白等两分钟；收尾要放回缺省 */
    public static void publishForegroundForTest(int seconds) {
        foregroundSeconds = seconds <= 0 ? DEFAULT_FOREGROUND_SECONDS : seconds;
    }

    /** 单测旋钮：空闲提示线（同上） */
    public static void publishIdleWarnForTest(int seconds) {
        idleWarnSeconds = seconds <= 0 ? DEFAULT_IDLE_WARN_SECONDS : seconds;
    }

    /** 单测旋钮：直接改上限（Spring 场景由 publish() 覆盖）；用完要在测试收尾放回缺省，别把别的测试带歪 */
    public static void publishDiskLimitForTest(long bytes) {
        scriptDiskLimitBytes = bytes;
    }

    /**
     * 「MB 数 → 字节」：≤0 或不是数字都回缺省 1024 MB；大到乘不下的数也回缺省——乘法溢出会绕成别的值
     *（可能是负数，看门狗把 ≤0 当「不限」）。配置写错了也必须有一个安全的上限，不能变成不限
     */
    static long diskLimitBytes(String rawMb) {
        try {
            long mb = Long.parseLong(rawMb == null ? "" : rawMb.trim());
            return mb > 0 ? Math.multiplyExact(mb, 1024L * 1024L) : DEFAULT_DISK_LIMIT_MB * 1024L * 1024L;
        } catch (NumberFormatException | ArithmeticException e) {
            return DEFAULT_DISK_LIMIT_MB * 1024L * 1024L;
        }
    }

    /** 「秒数 → int」：不是数字、≤0 回缺省；上限按硬上限 4 小时卡住（再大也没有意义） */
    static int seconds(String raw, int fallback) {
        try {
            int v = Integer.parseInt(raw == null ? "" : raw.trim());
            return v > 0 ? Math.min(v, 14_400) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String normalized(String v) {
        return v == null ? "" : v.trim();
    }
}
