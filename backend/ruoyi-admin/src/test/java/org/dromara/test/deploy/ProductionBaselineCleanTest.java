package org.dromara.test.deploy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生产基线清洁（平台转向 B5 §4，2026-12-14）。
 *
 * <p>病根：生产基线 {@code 03_identity.sql} 预置了 admin + user001~user003 四个同口令演示账号，
 * 空库装完就有一个「出厂口令的超管」——这是公开安装包，等于把默认钥匙发给所有人。
 * 现在基线只留租户 / 部门 / 角色 / OSS 占位 / 钱包；账号改由首启页（{@code SMARTDOCK_BOOTSTRAP_TOKEN}）
 * 创建；演示账号与它们的角色绑定搬进可选文件 {@code 05_demo_data.optional.sql}，默认不加载。</p>
 *
 * <p>钉两件事：</p>
 * <ul>
 *   <li>权威基线 {@code backend/script/sql/baseline/} 与部署包 {@code deploy/sql/initdb/} 的
 *       01~04 里不许出现 {@code INSERT INTO sys_user} / {@code INSERT INTO sys_user_role}，
 *       也不许出现演示账号的出厂 BCrypt 哈希；</li>
 *   <li>{@code 05_demo_data.optional.sql} 仍保留这四个演示账号与出厂哈希（演示种子脚本依赖它们）；
 *       {@code sys_deployment} 种子不再预置 owner。</li>
 * </ul>
 *
 * <p>变异验证（2026-12-14）：把 {@code 03_identity.sql} 的用户段暂时放回去 → 本类变红；
 * 把 {@code 02_reference.sql} 的 owner_user_id 改回 1 →「部署形态种子不预置owner」变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ProductionBaselineCleanTest {

    /** 这批文件在权威基线与部署包里各一份（01~04）；05 是可选演示数据，允许有账号。 */
    private static final List<String> PRODUCTION_FILES = List.of(
        "01_schema.sql", "02_reference.sql", "03_identity.sql", "04_role_menu.sql");

    private static final List<String> SQL_DIRS = List.of(
        "backend/script/sql/baseline", "deploy/sql/initdb");

    /** 四个演示账号共用的出厂 BCrypt 哈希（只存哈希，测试里也不写明文口令）。 */
    private static final String DEMO_PASSWORD_HASH =
        "$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O";

    private static final Pattern INSERT_USER = Pattern.compile(
        "(?i)\\bINSERT\\s+INTO\\s+(?:public\\.)?sys_user\\s*\\(");

    private static final Pattern INSERT_USER_ROLE = Pattern.compile(
        "(?i)\\bINSERT\\s+INTO\\s+(?:public\\.)?sys_user_role\\b");

    @Test
    void 生产基线01到04不预置任何账号与用户角色绑定() throws IOException {
        Path repo = repoRoot();
        List<String> hits = new ArrayList<>();
        for (String dir : SQL_DIRS) {
            for (String name : PRODUCTION_FILES) {
                Path file = repo.resolve(dir).resolve(name);
                String sql = Files.readString(file, StandardCharsets.UTF_8);
                if (INSERT_USER.matcher(sql).find()) {
                    hits.add(dir + "/" + name + " 里有 INSERT INTO sys_user（账号只许出现在 05 演示文件）");
                }
                if (INSERT_USER_ROLE.matcher(sql).find()) {
                    hits.add(dir + "/" + name + " 里有 INSERT INTO sys_user_role（角色绑定只许出现在 05 演示文件）");
                }
                if (sql.contains(DEMO_PASSWORD_HASH)) {
                    hits.add(dir + "/" + name + " 里有演示账号的出厂 BCrypt 哈希");
                }
            }
        }
        assertTrue(hits.isEmpty(),
            "生产基线不预置账号（演示账号与出厂哈希只许在 05_demo_data.optional.sql）：\n  "
                + String.join("\n  ", hits));
    }

    @Test
    void 演示文件仍保留四个演示账号与出厂哈希() throws IOException {
        String sql = Files.readString(
            repoRoot().resolve("backend/script/sql/baseline/05_demo_data.optional.sql"), StandardCharsets.UTF_8);
        assertTrue(INSERT_USER.matcher(sql).find(), "05 里应该有演示账号：演示种子脚本依赖 admin / user001~user003");
        assertTrue(INSERT_USER_ROLE.matcher(sql).find(), "05 里应该有演示账号的角色绑定");
        assertTrue(sql.contains(DEMO_PASSWORD_HASH), "05 里应该保留出厂哈希（DefaultPasswordDetector 靠它认默认密码）");
    }

    @Test
    void 部署形态种子不预置owner() throws IOException {
        String sql = Files.readString(
            repoRoot().resolve("backend/script/sql/baseline/02_reference.sql"), StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("(?i)VALUES\\s*\\(\\s*1\\s*,\\s*'solo'\\s*,\\s*NULL\\s*,")
                .matcher(sql).find(),
            "空库首启时还没有 owner：sys_deployment 种子的 owner_user_id 必须是 NULL（不是 1）");
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 backend/script/sql/baseline 和 deploy/sql/initdb）");
    }
}
