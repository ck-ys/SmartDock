package com.smartdock.common.ip;

import org.dromara.common.core.utils.ip.AddressUtils;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q4.28（2026-12-29 缺陷审计）：内网地址显示「局域网地址」；UA 解析出的系统名转可读名。
 */
@Tag("local")
class AddressUtilsTest {

    @Test
    void innerIpIsShownAsLanAddress() {
        assertThat(AddressUtils.getRealAddressByIP("127.0.0.1")).isEqualTo("局域网地址");
        assertThat(AddressUtils.getRealAddressByIP("192.168.1.5")).isEqualTo("局域网地址");
        assertThat(AddressUtils.getRealAddressByIP("10.0.0.8")).isEqualTo("局域网地址");
        assertThat(AddressUtils.getRealAddressByIP("::1")).isEqualTo("局域网地址");
        assertThat(AddressUtils.LOCAL_ADDRESS).isEqualTo("局域网地址");
    }

    @Test
    void invalidIpStillUnknown() {
        assertThat(AddressUtils.getRealAddressByIP("not-an-ip")).isEqualTo(AddressUtils.UNKNOWN_IP);
        assertThat(AddressUtils.getRealAddressByIP(null)).isEqualTo(AddressUtils.UNKNOWN_IP);
    }
}
