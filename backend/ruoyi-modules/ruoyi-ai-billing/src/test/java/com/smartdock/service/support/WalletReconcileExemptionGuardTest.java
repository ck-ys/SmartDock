package com.smartdock.service.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 商业化 P0-2：对账④/⑤不得把任意 walletDeducted:false 整类豁免——
 * 免扣白名单只认真实业务原因（非本币 / 余额不足 / 兜底关 / 积分已扣）；
 * 冻结、停用、DB 失败等没有合法免扣标记的行必须继续计入异常。
 */
@Tag("local")
class WalletReconcileExemptionGuardTest {

    private static String mapperXml() throws Exception {
        try (InputStream in = WalletReconcileExemptionGuardTest.class.getClassLoader()
            .getResourceAsStream("mapper/smartdock/WalletReconcileMapper.xml")) {
            assertThat(in).as("WalletReconcileMapper.xml 必须在 classpath 上").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String section(String xml, String selectId) {
        int start = xml.indexOf("id=\"" + selectId + "\"");
        assertThat(start).as("找不到 select " + selectId).isGreaterThan(0);
        int end = xml.indexOf("</select>", start);
        return xml.substring(start, end);
    }

    @Test
    void 检查四_不得整类排除walletDeducted_false_只认白名单原因() throws Exception {
        String section = section(mapperXml(), "selectAssistantUsageLedgerDiff");

        assertThat(section)
            .as("不能再用一句 NOT LIKE walletDeducted:false 把所有失败都当有意免扣")
            .doesNotContain("COALESCE(u.pricing_snapshot, '') NOT LIKE &apos;%\"walletDeducted\":false%&apos;");
        assertThat(section)
            .as("检查④的免扣白名单必须逐项枚举真实业务原因（currency / insufficient / fallback_off / credits）")
            .contains("\"reason\":\"currency:%")
            .contains("\"reason\":\"insufficient\"")
            .contains("\"reason\":\"fallback_off\"")
            .contains("\"reason\":\"credits\"");
    }

    @Test
    void 检查五_免扣豁免只认insufficient与fallback_off() throws Exception {
        String section = section(mapperXml(), "selectCoverageMissing");

        assertThat(section)
            .contains("\"reason\":\"insufficient\"")
            .contains("\"reason\":\"fallback_off\"")
            .doesNotContain("\"reason\":\"currency:");
    }
}
