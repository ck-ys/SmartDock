package com.smartdock.assistant.engine.runtime;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 写盘看门狗的上限怎么从配置来（{@code assistant.runtime.script-disk-limit-mb}，W3b 附录 A.2 ④）。
 *
 * <p>这条配置的原则：写错了也必须落在一个安全的上限上，不能变成「不限」——看门狗把 ≤0 当「不启用」。
 * 主审审 W3b（2026-12-08）：原来的「MB 数 × 1024 × 1024」没防溢出，配一个大到离谱的数会绕成别的值
 * （可能是负数＝不限），这条以前没有任何测试钉着。</p>
 */
@Tag("local")
class RuntimeConfigDiskLimitTest {

    private static final long MB = 1024L * 1024;
    private static final long DEFAULT = 1024L * MB;

    @Test
    void aValidNumberBecomesBytes() {
        assertEquals(512L * MB, RuntimeConfig.diskLimitBytes("512"));
        assertEquals(DEFAULT, RuntimeConfig.diskLimitBytes("1024"), "缺省值本身");
        assertEquals(DEFAULT, RuntimeConfig.diskLimitBytes(" 1024 "), "两头空格不要紧");
        assertEquals(1L * MB, RuntimeConfig.diskLimitBytes("1"));
    }

    @Test
    void zeroNegativeOrGarbageFallBackToTheDefault() {
        for (String bad : List.of("", "0", "-5", "abc", "1.5", "1MB")) {
            assertEquals(DEFAULT, RuntimeConfig.diskLimitBytes(bad), "配置写错了回缺省，不能变成不限：" + bad);
        }
        assertEquals(DEFAULT, RuntimeConfig.diskLimitBytes(null), "没配＝缺省");
    }

    /** 大到乘不下的数：乘法会绕成负数或乱码（看门狗把 ≤0 当「不限」）——回缺省，不回一个算错的数 */
    @Test
    void aNumberTooBigToMultiplyFallsBackToTheDefaultInsteadOfWrapping() {
        for (String huge : List.of("99999999999999999", String.valueOf(Long.MAX_VALUE), "9223372036854775807")) {
            assertEquals(DEFAULT, RuntimeConfig.diskLimitBytes(huge), "溢出要回缺省，不能绕成别的数：" + huge);
        }
    }

    /** 还乘得下的数照算（1 TB ＝ 1048576 MB），别把正常的大数也打了回票 */
    @Test
    void aLargeButRepresentableNumberIsStillHonoured() {
        assertEquals(1048576L * MB, RuntimeConfig.diskLimitBytes("1048576"));
    }
}
