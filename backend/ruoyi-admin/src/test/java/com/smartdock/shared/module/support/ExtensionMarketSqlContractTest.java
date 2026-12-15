package com.smartdock.shared.module.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 扩展市场 SQL 契约守卫（平台转向 B6，2026-12-14）。
 *
 * <p>钉住两条：①「来源 / 目录」两张平台级表必须在 {@code tenant.excludes} 里——漏了的话
 * 租户插件会给查询加 tenant_id 条件，而这两张表根本没有这列，市场目录在第一个带租户上下文的
 * 请求上直接 SQL 报错（列不存在）；②三张表的建表语句在基线 01 与迁移两处都有——新装的库
 * 和升级上来的库要长得一样。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketSqlContractTest {

    private static final List<String> PLATFORM_TABLES = List.of("sys_extension_source", "sys_extension");
    private static final List<String> ALL_TABLES =
        List.of("sys_extension_source", "sys_extension", "sys_extension_install");

    @Test
    void 来源与目录两张平台级表必须在tenantExcludes里() throws IOException {
        List<String> excludes = tenantExcludes(readApplicationYml());
        for (String table : PLATFORM_TABLES) {
            assertTrue(excludes.contains(table),
                "tenant.excludes 缺 " + table + "——租户插件会按 tenant_id 过滤这张平台级表，"
                    + "带租户上下文的目录请求会报「列不存在」");
        }
        // 安装态表是租户级的，反向口径：不许进 excludes（进了一丢 tenant_id 就没租户隔离了）
        assertTrue(!excludes.contains("sys_extension_install"),
            "sys_extension_install 是租户级表，走租户插件，不能加进 tenant.excludes");
    }

    @Test
    void 三张表的建表语句_基线与迁移两处都有() throws IOException {
        String baseline = read("backend/script/sql/baseline/01_schema.sql");
        String migration = read("backend/script/sql/migration/2026-12-14_extension_market.sql");
        for (String table : ALL_TABLES) {
            assertTrue(baseline.contains("CREATE TABLE public." + table + " ("),
                "baseline 01 缺 " + table + " 的建表语句（新装库会缺表）");
            assertTrue(migration.toUpperCase().contains("CREATE TABLE IF NOT EXISTS PUBLIC." + table + " (")
                    || migration.contains("CREATE TABLE IF NOT EXISTS public." + table + " ("),
                "迁移缺 " + table + " 的建表语句（存量库升不上来）");
        }
    }

    private static List<String> tenantExcludes(String yml) {
        List<String> out = new java.util.ArrayList<>();
        boolean inTenant = false;
        boolean inExcludes = false;
        for (String line : yml.split("\r\n|\n")) {
            if (line.equals("tenant:")) {
                inTenant = true;
                continue;
            }
            if (!inTenant) {
                continue;
            }
            if (line.startsWith(" ") || line.startsWith("\t") || line.isBlank()) {
                String trimmed = line.trim();
                if (trimmed.equals("excludes:")) {
                    inExcludes = true;
                } else if (inExcludes && trimmed.startsWith("- ")) {
                    out.add(trimmed.substring(2).trim());
                }
                continue;
            }
            break; // 顶层配置键缩进为零 = tenant: 节结束
        }
        assertTrue(out.contains("sys_menu"), "解析结果不对：连框架自带的 sys_menu 都没读到（yml 结构变了？）");
        return out;
    }

    private static String readApplicationYml() throws IOException {
        return read("backend/ruoyi-admin/src/main/resources/application.yml");
    }

    private static String read(String relative) throws IOException {
        Path file = repoRoot().resolve(relative);
        assertTrue(Files.isRegularFile(file), "找不到 " + file);
        return Files.readString(file, StandardCharsets.UTF_8);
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
