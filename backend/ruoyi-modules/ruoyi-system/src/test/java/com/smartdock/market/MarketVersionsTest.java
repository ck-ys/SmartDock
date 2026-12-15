package com.smartdock.market;

import com.smartdock.market.support.MarketVersions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MarketVersionsTest（平台转向 B6）：semver 比较、兼容判定、人话原因。
 *
 * <p>钉住三条易错点：①「1.12.0 &gt; 1.9.9」要按数字逐段比，字符串比会得出反结果；
 * ②缺段补 0（1.0 与 1.0.0 相等）；③坏版本号不抛异常，按 0.0.0 处理——清单写坏版本
 * 不能把目录页搞挂。</p>
 *
 * @author smartdock
 */
@Tag("local")
class MarketVersionsTest {

    @Test
    void 数字逐段比_1120大于199() {
        assertTrue(MarketVersions.compare("1.12.0", "1.9.9") > 0, "字符串比会把 1.9.9 排在 1.12.0 前面");
        assertTrue(MarketVersions.compare("1.9.9", "1.12.0") < 0);
        assertEquals(0, MarketVersions.compare("1.0", "1.0.0"), "缺段补 0");
        assertEquals(0, MarketVersions.compare("1.12.0", "1.12.0"));
        assertTrue(MarketVersions.compare("2.0.0", "1.99.99") > 0, "major 段赢过一切低位段");
        assertTrue(MarketVersions.compare("1.12.1", "1.12.0") > 0, "patch 段分胜负");
    }

    @Test
    void 坏版本号按000处理_不抛异常() {
        assertEquals(0, MarketVersions.compare("abc", "xyz"), "两边都解析不出 = 相等");
        assertTrue(MarketVersions.compare("", "1.0.0") < 0, "空版本 < 一切真版本");
        assertEquals(0, MarketVersions.compare(null, null));
        assertTrue(MarketVersions.compare("1.2.3-beta", "1.2.3") == 0, "后缀段忽略，取数字前缀");
        assertTrue(MarketVersions.compare("v1.2.0", "1.2.0") == 0, "容忍 v 前缀");
    }

    @Test
    void 兼容判定_当前版本大于等于最低版本() {
        assertTrue(MarketVersions.isCompatible("1.12.0", null), "不限最低版本 = 兼容");
        assertTrue(MarketVersions.isCompatible("1.12.0", ""));
        assertTrue(MarketVersions.isCompatible("1.12.0", "1.12.0"), "相等 = 兼容");
        assertTrue(MarketVersions.isCompatible("1.13.0", "1.12.0"));
        assertFalse(MarketVersions.isCompatible("1.12.0", "1.13.0"));
        assertFalse(MarketVersions.isCompatible("0.9.0", "1.0.0"));
    }

    @Test
    void 不兼容时给人话原因_兼容时给空() {
        assertNull(MarketVersions.incompatibleReason("1.12.0", "1.12.0"));
        assertNull(MarketVersions.incompatibleReason("1.12.0", null));
        String reason = MarketVersions.incompatibleReason("1.12.0", "1.13.0");
        assertTrue(reason != null && reason.contains("1.13.0") && reason.contains("1.12.0"),
            "人话原因要同时说清「需要什么」和「当前是什么」：" + reason);
    }
}
