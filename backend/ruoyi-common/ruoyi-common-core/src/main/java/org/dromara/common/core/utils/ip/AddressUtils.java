package org.dromara.common.core.utils.ip;

import cn.hutool.http.HtmlUtil;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.NetUtils;
import org.dromara.common.core.utils.StringUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 获取地址类
 *
 * @author Lion Li
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AddressUtils {

    // 未知IP
    public static final String UNKNOWN_IP = "XX XX";
    // 局域网地址
    public static final String LOCAL_ADDRESS = "局域网地址";
    private static final String UNKNOWN_OS = "未知";
    /** UA 解析里桌面与服务器共用的系统名，如「Windows 10 or Windows Server 2016」 */
    private static final Pattern WINDOWS_OR_SERVER =
        Pattern.compile("^(.+?)\\s+or\\s+Windows Server\\s+(.+)$", Pattern.CASE_INSENSITIVE);

    public static String getRealAddressByIP(String ip) {
        // 处理空串并过滤HTML标签
        ip = HtmlUtil.cleanHtmlTag(StringUtils.blankToDefault(ip,""));
        // 判断是否为IPv4
        boolean isIPv4 = NetUtils.isIPv4(ip);
        // 判断是否为IPv6
        boolean isIPv6 = NetUtils.isIPv6(ip);
        // 如果不是IPv4或IPv6，则返回未知IP
        if (!isIPv4 && !isIPv6) {
            return UNKNOWN_IP;
        }
        // 内网不查询
        if ((isIPv4 && NetUtils.isInnerIP(ip)) || (isIPv6 && NetUtils.isInnerIPv6(ip))) {
            return LOCAL_ADDRESS;
        }
        // Tips：Ip2Region 提供了精简的IPv6地址库，精简的IPv6地址库并不能完全支持IPv6地址的查询，且准确度上可能会存在问题，如需要准确的IPv6地址查询，建议自行实现
        return RegionUtils.getRegion(ip);
    }

    /**
     * 把 UA 解析出的系统名归一成可读名（Q4.28）：
     * 「Windows 10 or Windows Server 2016」→「Windows 10 / Server 2016」；OSX / Mac OS X → macOS；
     * 空或 Unknown → 未知。
     */
    public static String readableOsName(String rawOs) {
        if (rawOs == null) {
            return UNKNOWN_OS;
        }
        String raw = rawOs.trim();
        if (raw.isEmpty() || "unknown".equalsIgnoreCase(raw)) {
            return UNKNOWN_OS;
        }
        if ("OSX".equalsIgnoreCase(raw) || raw.regionMatches(true, 0, "Mac OS X", 0, 8)) {
            return "macOS";
        }
        Matcher matcher = WINDOWS_OR_SERVER.matcher(raw);
        if (matcher.matches()) {
            return matcher.group(1).trim() + " / Server " + matcher.group(2).trim();
        }
        return raw;
    }

}
