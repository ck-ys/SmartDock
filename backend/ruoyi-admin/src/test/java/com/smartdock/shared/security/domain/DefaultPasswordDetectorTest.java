package com.smartdock.shared.security.domain;

import cn.hutool.crypto.digest.BCrypt;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出厂默认密码检测（B5 §2.5）：只认「与出厂演示账号同一个 BCrypt 哈希」，不存也不比明文。
 *
 * <p>老库升级不删账号，也不自动停用：密码哈希还是出厂值 → 登录后软提示改密；
 * 改过密码哈希就变了，提示自然消失。</p>
 *
 * @author smartdock
 */
@Tag("local")
class DefaultPasswordDetectorTest {

    private final DefaultPasswordDetector detector = new DefaultPasswordDetector();

    @Test
    void 出厂哈希返回true() {
        assertTrue(detector.isDefault(DefaultPasswordDetector.FACTORY_PASSWORD_HASH));
    }

    @Test
    void 别的哈希返回false() {
        assertFalse(detector.isDefault(BCrypt.hashpw("another-password-42")));
    }

    @Test
    void 空值不认作默认密码() {
        assertFalse(detector.isDefault(null));
        assertFalse(detector.isDefault(""));
        assertFalse(detector.isDefault("   "));
    }

    @Test
    void 出厂哈希与演示文件里的一致() throws IOException {
        String demo = Files.readString(
            repoRoot().resolve("backend/script/sql/baseline/05_demo_data.optional.sql"), StandardCharsets.UTF_8);
        assertTrue(demo.contains(DefaultPasswordDetector.FACTORY_PASSWORD_HASH),
            "DefaultPasswordDetector 的出厂哈希必须和 05_demo_data.optional.sql 里演示账号用的哈希一致，否则提示永远不出现");
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 backend/script/sql/baseline）");
    }
}
