package com.smartdock.shared.module.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 建租户时不再跑业务模块的种子（平台转向 STEP 2「建租户不再跑业务钩子」；门禁 25）。
 *
 * <p>背景（主审活体实测，2026-12-14）：新建的租户五个模块全关，名下却已经有了 8 条风控规则——
 * 建租户的代码还在无条件跑风控的种子钩子。更糟的是那个钩子在「默认租户没有规则」时直接抛异常，
 * 整个建租户事务回滚：一个干净的新装（没有演示数据）里根本建不了租户。</p>
 *
 * <p>这是源码级守卫（与 ModuleEntryGuardTest 同一套做法）：建租户的服务里不能再出现业务钩子的调用，
 * 旧的「建租户时跑一遍」接口删掉不留第二条路，风控的种子改挂在「第一次打开风控」上。</p>
 *
 * @author smartdock
 */
@Tag("local")
class TenantCreationSkipsBusinessSeedsTest {

    private static final Path BACKEND = backendRoot();
    private static final String SYSTEM_SOURCES =
        "ruoyi-modules/ruoyi-system/src/main/java/org/dromara/system/service";

    @Test
    void 建租户的服务里不再调用业务模块的种子钩子() throws IOException {
        String code = stripComments(Files.readString(BACKEND.resolve(
            SYSTEM_SOURCES + "/impl/SysTenantServiceImpl.java")));

        assertThat(code)
            .as("建租户只跑核心初始化（TenantCoreProvisioners）；业务模块的种子等模块第一次打开再补")
            .doesNotContain("tenantProvisioningHandlers")
            .doesNotContain("TenantProvisioningHandler")
            .contains("tenantCoreProvisioners.runAll");
    }

    @Test
    void 旧的建租户种子接口已删除_不留第二条路() {
        assertThat(BACKEND.resolve(SYSTEM_SOURCES + "/TenantProvisioningHandler.java"))
            .as("接口留着就有人往建租户上挂业务种子")
            .doesNotExist();
    }

    @Test
    void 风控的默认规则改在第一次打开风控时补() throws IOException {
        String code = stripComments(Files.readString(BACKEND.resolve(
            "ruoyi-modules/ruoyi-risk/src/main/java/com/smartdock/risk/service/RiskTenantProvisioningHandler.java")));

        assertThat(code)
            .contains("implements ModuleProvisioningHandler")
            .contains("ModuleKeys.RISK");
    }

    private static String stripComments(String source) {
        return source.replaceAll("/\\*[\\s\\S]*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 ruoyi-modules/pom.xml）");
    }
}
