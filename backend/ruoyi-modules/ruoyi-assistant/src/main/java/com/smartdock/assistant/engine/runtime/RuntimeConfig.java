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
 * <p>路线（运行环境与工具链板 R2-1，2026-12-08）：{@code broker-url} 与 {@code broker-token}
 * 两个都非空＝broker 路线（体检和跑脚本都请运行代理代跑，后端不装 docker、不接控制通道）；
 * 否则＝本地路线（后端自己敲 docker 命令，行为同以前）。令牌只进鉴权头，永不进日志。</p>
 */
@Component
public class RuntimeConfig {

    /** 写盘看门狗上限的缺省（MB）：裁定 4 拍板的 1 GB */
    private static final long DEFAULT_DISK_LIMIT_MB = 1024L;

    private static volatile String dockerBin = "docker";
    private static volatile String brokerUrl = "";
    private static volatile String brokerToken = "";
    /** 写盘看门狗的上限（字节）。缺省 1024 MB（裁定 4：一次跑飞的脚本最长 600 秒，不能让它把盘写满） */
    private static volatile long scriptDiskLimitBytes = DEFAULT_DISK_LIMIT_MB * 1024L * 1024L;

    @Value("${assistant.runtime.docker-bin:docker}")
    private String configured;

    @Value("${assistant.runtime.broker-url:}")
    private String configuredBrokerUrl;

    @Value("${assistant.runtime.broker-token:}")
    private String configuredBrokerToken;

    @Value("${assistant.runtime.script-disk-limit-mb:1024}")
    private String configuredDiskLimitMb;

    @PostConstruct
    void publish() {
        String v = configured == null ? "" : configured.trim();
        dockerBin = v.isEmpty() ? "docker" : v;
        brokerUrl = normalized(configuredBrokerUrl);
        brokerToken = normalized(configuredBrokerToken);
        scriptDiskLimitBytes = diskLimitBytes(configuredDiskLimitMb);
    }

    public static String dockerBin() {
        return dockerBin;
    }

    /** broker 地址（yml: assistant.runtime.broker-url）；空串＝没配 */
    public static String brokerUrl() {
        return brokerUrl;
    }

    /** broker 令牌（yml: assistant.runtime.broker-token）；空串＝没配。只进鉴权头，永不进日志 */
    public static String brokerToken() {
        return brokerToken;
    }

    /** 两个都非空＝broker 路线（施工计划 3.1 节）；否则本地路线（今天的行为） */
    public static boolean brokerConfigured() {
        return !brokerUrl.isEmpty() && !brokerToken.isEmpty();
    }

    /** 单测旋钮：直接改静态值（Spring 场景由 publish() 覆盖） */
    public static void publishForTest(String url, String token) {
        brokerUrl = normalized(url);
        brokerToken = normalized(token);
    }

    /** 写盘看门狗的上限（字节；yml: assistant.runtime.script-disk-limit-mb，W3b 附录 A.2 ④） */
    public static long scriptDiskLimitBytes() {
        return scriptDiskLimitBytes;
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

    private static String normalized(String v) {
        return v == null ? "" : v.trim();
    }
}
