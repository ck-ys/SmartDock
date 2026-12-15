package com.smartdock.shared.ui;

import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.domain.vo.UserInfoVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 色板偏好只随「当前登录人信息」下发，不进管理侧通用用户 VO（多审回修 2026-12-14）。
 *
 * <p>{@link SysUserVo} 会出现在用户列表 / 角色授权 / 部门成员等管理接口里，租户管理员能读到
 * 同租户他人的 UI 偏好；本人偏好改由 {@link UserInfoVo#getThemePalette()} 携带。
 * 这里用反射 + 源码读取钉住「字段在不在该在的 VO 里」与 getInfo 的接线，不起 Spring。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ThemePaletteExposureTest {

    @Test
    void 通用用户VO不再携带色板偏好() {
        assertThrows(NoSuchFieldException.class, () -> SysUserVo.class.getDeclaredField("themePalette"),
            "SysUserVo 随用户列表 / 角色授权下发，不该带他人 UI 偏好");
    }

    @Test
    void 当前登录人信息带本人色板偏好() throws NoSuchFieldException {
        assertEquals(String.class, UserInfoVo.class.getDeclaredField("themePalette").getType(),
            "本人偏好要随 getInfo 的顶层 themePalette 下发，前端 userStore 从这里读");
    }

    @Test
    void getInfo把本人色板偏好填进登录人信息() throws IOException {
        String source = Files.readString(repoRoot().resolve(
            "backend/ruoyi-modules/ruoyi-system/src/main/java/org/dromara/system/controller/system/SysUserController.java"),
            StandardCharsets.UTF_8);
        // 允许外面包 DataPermissionHelper.ignore(...)，只要这条语句读的是本人（loginUser.getUserId）
        assertTrue(Pattern.compile("userInfoVo\\.setThemePalette\\([^;]*selectUserThemePalette\\(loginUser\\.getUserId\\(\\)\\)[^;]*;")
                .matcher(source).find(),
            "getInfo 要从服务层读本人色板并填进 UserInfoVo");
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
