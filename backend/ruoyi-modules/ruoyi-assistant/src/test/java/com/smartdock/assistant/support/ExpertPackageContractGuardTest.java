package com.smartdock.assistant.support;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.controller.AssistantExpertPackageController;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.ExpertPackageImportService;
import com.smartdock.assistant.service.ExpertPackageService;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家包接口 / SQL / 安全边界静态契约守卫（二期之三 WP2）：
 * 既有权限串、显式租户谓词、JSONB 强转、不写 mcp_server、不执行包内脚本、不改已发布快照列、
 * 写路径事务 rollbackFor、控制器不注入 Mapper。
 */
@Tag("local")
class ExpertPackageContractGuardTest {

    private static final Pattern WRITE_MCP = Pattern.compile(
        "(?i)\\b(insert\\s+into|update|delete\\s+from)\\s+[\\w.]*mcp_server\\b|McpServerMapper");
    private static final Pattern EXEC = Pattern.compile(
        "ProcessBuilder|Runtime\\.getRuntime\\(\\)\\.exec|ScriptEngine|SpelExpressionParser");

    @Test
    void 迁移与契约_新Mapper全部显式租户条件与JSONB强转且不写mcp表() {
        Map<String, String> pkg = sqlByMethod(AssistantExpertPackageMapper.class);
        assertTenant(pkg.get("selectByTenant"), "selectByTenant");
        assertTenant(pkg.get("selectByTenantAndPackage"), "selectByTenantAndPackage");
        assertTenant(pkg.get("updateCurrent"), "updateCurrent");
        assertTenant(pkg.get("deleteByTenant"), "deleteByTenant");
        assertThat(pkg.get("insertPackage")).contains("tenant_id")
            .contains("manifest_json").contains("::jsonb");
        assertThat(pkg.get("updateCurrent")).contains("manifest_json = #{manifestJson}::jsonb")
            .contains("display_name = #{displayName}")
            .contains("description = #{description}");
        assertThat(pkg.get("updateCurrent")).contains("AND content_hash = #{expectedContentHash}");

        Map<String, String> ver = sqlByMethod(AssistantExpertPackageVersionMapper.class);
        assertTenant(ver.get("selectByPackage"), "selectByPackage");
        assertTenant(ver.get("selectByHash"), "selectByHash");
        assertTenant(ver.get("selectByIdAndPackage"), "selectByIdAndPackage");
        assertTenant(ver.get("deleteByTenant"), "deleteByTenant");
        assertThat(ver.get("insertVersion")).contains("tenant_id")
            .contains("#{v.manifestJson}::jsonb")
            .contains("#{v.filesJson}::jsonb")
            .contains("#{v.scanJson}::jsonb");
        assertThat(ver.get("updateFilesJson")).contains("tenant_id = #{tenantId}")
            .contains("package_id = #{packageId}")
            .contains("files_json = #{filesJson}::jsonb")
            .doesNotContain("content_hash").doesNotContain("version =");

        Map<String, String> imp = sqlByMethod(AssistantExpertPackageImportMapper.class);
        assertTenant(imp.get("selectRecentByTenant"), "selectRecentByTenant");
        assertTenant(imp.get("deleteByTenant"), "deleteByTenant");
        assertThat(imp.get("insertImport")).contains("tenant_id")
            .contains("findings_json").contains("::jsonb")
            .doesNotContain("mcp_server");

        for (Map.Entry<String, String> e : allSql().entrySet()) {
            assertThat(WRITE_MCP.matcher(e.getValue()).find())
                .as("SQL %s 不得写 mcp_server", e.getKey()).isFalse();
        }
    }

    @Test
    void 专家包Mapper_草稿行SQL保留已发布快照只改包归属行() {
        Map<String, String> def = sqlByMethod(AssistantSubagentDefMapper.class);
        String insert = def.get("insertPackageExpert");
        assertThat(insert).contains("tenant_id", "package_id", "package_version")
            .contains("publish_status", "source_kind", "builtin").contains("'0'");
        String update = def.get("updatePackageExpert");
        assertThat(update).contains("tenant_id = #{d.tenantId}")
            .contains("package_id = #{d.packageId}")
            .contains("publish_status = #{d.publishStatus}")
            .doesNotContain("published_snapshot")
            .doesNotContain("snapshot_sha256")
            .doesNotContain("published_at")
            .doesNotContain("version = #{d.version}");
        String versionOnly = def.get("updatePackageExpertVersion");
        assertThat(versionOnly).contains("package_version = #{packageVersion,jdbcType=VARCHAR}")
            .contains("tenant_id = #{tenantId}")
            .contains("package_id = #{packageId}")
            .doesNotContain("publish_status =")
            .doesNotContain("published_snapshot")
            .doesNotContain("name =")
            .doesNotContain("system_prompt");
        String softDelete = def.get("softDeletePackageExpert");
        assertThat(softDelete).contains("tenant_id = #{tenantId}")
            .contains("package_id = #{packageId}")
            .contains("publish_status IN ('draft','rejected')")
            .contains("del_flag = '1'");
        String select = def.get("selectPackageExperts");
        assertThat(select).contains("tenant_id = #{tenantId}")
            .contains("package_id = #{packageId}")
            .contains("del_flag = '0'");
    }

    @Test
    void 控制器只用既有权限串_不注入Mapper_写接口无Map出参() {
        assertThat(AssistantExpertPackageController.class.getDeclaredFields())
            .noneMatch(f -> f.getType().getSimpleName().endsWith("Mapper"));
        List<String> permissions = new ArrayList<>();
        for (Method method : AssistantExpertPackageController.class.getDeclaredMethods()) {
            SaCheckPermission perm = method.getAnnotation(SaCheckPermission.class);
            if (perm != null) {
                for (String value : perm.value()) {
                    permissions.add(value);
                    assertThat(value).matches("[a-zA-Z0-9-]+(:[a-zA-Z0-9*!-]+){2,}");
                    assertThat(value).isIn("smartdock:assistant:use",
                        "smartdock:assistant:skill:edit");
                }
            }
            assertThat(method.getGenericReturnType().getTypeName())
                .as("控制器方法 %s 出参不得为 Map", method.getName())
                .doesNotContain("java.util.Map");
        }
        assertThat(permissions).containsExactlyInAnyOrder(
            "smartdock:assistant:use", "smartdock:assistant:use",
            "smartdock:assistant:skill:edit", "smartdock:assistant:skill:edit",
            "smartdock:assistant:skill:edit", "smartdock:assistant:skill:edit",
            "smartdock:assistant:skill:edit", "smartdock:assistant:skill:edit",
            "smartdock:assistant:skill:edit");
    }

    @Test
    void 包级启停已彻底撤除_控制器无toggle且无ToggleBo且SQL无enabled列() throws Exception {
        // 1) 控制器不得再暴露 /toggle
        for (Method method : AssistantExpertPackageController.class.getDeclaredMethods()) {
            PostMapping post = method.getAnnotation(PostMapping.class);
            if (post != null) {
                assertThat(List.of(post.value()))
                    .as("控制器方法 %s 不得再映射 /toggle", method.getName())
                    .doesNotContain("/toggle");
            }
            assertThat(method.getName()).isNotEqualTo("toggle");
        }
        assertThat(List.of(AssistantExpertPackageController.class.getDeclaredMethods()))
            .extracting(Method::getName).doesNotContain("toggle");

        // 2) ExpertPackageToggleBo 源码与 classpath 均不存在
        Path moduleRoot = assistantModuleRoot();
        assertThat(Files.exists(moduleRoot.resolve("domain/bo/ExpertPackageToggleBo.java")))
            .as("ExpertPackageToggleBo 源文件应已删除").isFalse();
        assertThat(ExpertPackageContractGuardTest.class.getClassLoader()
            .getResource("com/smartdock/assistant/domain/bo/ExpertPackageToggleBo.class"))
            .as("ExpertPackageToggleBo 不应在 classpath 上").isNull();

        // 3) 三份 SQL（基线 / 部署包 01 / 迁移 + 08 合并块）均不含 assistant_expert_package.enabled
        Path repoRoot = repoRoot();
        String baseline = Files.readString(repoRoot.resolve("backend/script/sql/baseline/01_schema.sql"));
        String deploy01 = Files.readString(repoRoot.resolve("deploy/sql/initdb/01_schema.sql"));
        String migration = Files.readString(
            repoRoot.resolve("backend/script/sql/migration/20261223_expert_package.sql"));
        String deploy08 = Files.readString(repoRoot.resolve("deploy/sql/initdb/08_migrations.sql"));
        String verify = Files.readString(repoRoot.resolve("deploy/sql/verify-schema.sql"));
        for (String ddl : List.of(baseline, deploy01, migration, deploy08)) {
            assertThat(ddl).doesNotContain("assistant_expert_package.enabled")
                .doesNotContain("ck_asst_expert_package_enabled");
            Matcher block = Pattern.compile(
                    "(?is)CREATE TABLE (?:IF NOT EXISTS )?public\\.assistant_expert_package\\s*\\((.*?)\\);")
                .matcher(ddl);
            assertThat(block.find()).as("缺少 assistant_expert_package 建表块").isTrue();
            assertThat(block.group(1)).as("assistant_expert_package 建表块不得再有 enabled 列")
                .doesNotContain("enabled");
        }
        assertThat(verify).doesNotContain("'public.assistant_expert_package.enabled'");

        // 4) VO / 实体 / Mapper 不再带包级 enabled 与 updateEnabled
        for (Class<?> type : List.of(
            com.smartdock.assistant.domain.vo.ExpertPackageInstalledVo.class,
            com.smartdock.assistant.domain.vo.ExpertPackageDetailVo.class,
            com.smartdock.assistant.domain.vo.ExpertPackageActionVo.class)) {
            List<String> components = java.util.Arrays.stream(type.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();
            assertThat(components).as("%s 不应再有 enabled 字段", type.getSimpleName())
                .doesNotContain("enabled");
        }
        assertThat(java.util.Arrays.stream(
            com.smartdock.assistant.domain.model.AssistantExpertPackage.class.getDeclaredFields())
            .map(java.lang.reflect.Field::getName).toList())
            .as("实体不得再有 enabled 字段").doesNotContain("enabled");
        assertThat(java.util.Arrays.stream(AssistantExpertPackageMapper.class.getDeclaredMethods())
            .map(Method::getName).toList()).doesNotContain("updateEnabled");
        // 通用技能的 enabled 保留
        assertThat(java.util.Arrays.stream(
            com.smartdock.assistant.domain.vo.ExpertPackageGeneralSkillVo.class.getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName).toList()).contains("enabled");
    }

    private static Path repoRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根");
    }

    @Test
    void 写路径事务rollbackFor与包内脚本零执行扫描() throws Exception {
        for (Class<?> type : List.of(ExpertPackageImportService.class, ExpertPackageService.class)) {
            for (Method m : type.getDeclaredMethods()) {
                Transactional tx = m.getAnnotation(Transactional.class);
                if (tx != null) {
                    assertThat(tx.rollbackFor()).as("%s#%s rollbackFor", type.getSimpleName(),
                        m.getName()).contains(Exception.class);
                }
            }
        }
        for (String name : List.of("confirmImport", "installBuiltin", "confirmUpdate", "rollback")) {
            Method m = findMethod(ExpertPackageImportService.class, name);
            assertThat(m.getAnnotation(Transactional.class)).as(name).isNotNull();
        }

        Path moduleRoot = assistantModuleRoot();
        for (String rel : List.of(
            "controller/AssistantExpertPackageController.java",
            "service/ExpertPackageContentService.java",
            "service/ExpertPackageImportService.java",
            "service/ExpertPackageScanService.java",
            "service/ExpertPackageScanTokenStore.java",
            "service/ExpertPackageService.java",
            "support/ExpertPackageProjection.java",
            "support/ExpertPackageScanner.java",
            "support/ExpertPackageZipGuard.java",
            "support/ExpertPackageManifest.java")) {
            String code = stripComments(Files.readString(moduleRoot.resolve(rel)));
            assertThat(WRITE_MCP.matcher(code).find()).as("%s 不得访问 mcp_server", rel).isFalse();
            assertThat(EXEC.matcher(code).find()).as("%s 不得执行外部命令/表达式", rel).isFalse();
        }
        // 保存路径：sha256 更新，内置判据走统一目录，不覆盖 origin_sha256（仅新行清空）
        String save = Files.readString(moduleRoot.resolve("service/AssistantSkillAdminService.java"));
        assertThat(save).contains("BuiltinSkillCatalog.minRoleOf(skillId)")
            .contains("row.setSha256(ExpertPackageFingerprint.sha256Hex(body.getBody()))")
            .doesNotContain("row.setOriginSha256(body");
        String controller = Files.readString(moduleRoot.resolve("controller/AssistantSkillAdminController.java"));
        assertThat(controller).contains("BuiltinSkillCatalog.minRoleOf(skillId)");
    }

    private static Method findMethod(Class<?> type, String name) {
        for (Method m : type.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new AssertionError("缺少方法 " + name);
    }

    private static void assertTenant(String sql, String name) {
        assertThat(sql).as("%s 必须显式带租户条件", name).isNotBlank()
            .contains("tenant_id");
    }

    private static Map<String, String> allSql() {
        Map<String, String> all = new LinkedHashMap<>();
        for (Class<?> type : List.of(AssistantExpertPackageMapper.class,
            AssistantExpertPackageVersionMapper.class, AssistantExpertPackageImportMapper.class,
            AssistantSubagentDefMapper.class)) {
            sqlByMethod(type).forEach((k, v) -> all.put(type.getSimpleName() + "#" + k, v));
        }
        return all;
    }

    private static Map<String, String> sqlByMethod(Class<?> mapper) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Method m : mapper.getDeclaredMethods()) {
            String sql = null;
            Select select = m.getAnnotation(Select.class);
            if (select != null) {
                sql = String.join(" ", select.value());
            }
            Update update = m.getAnnotation(Update.class);
            if (update != null) {
                sql = String.join(" ", update.value());
            }
            Delete delete = m.getAnnotation(Delete.class);
            if (delete != null) {
                sql = String.join(" ", delete.value());
            }
            Insert insert = m.getAnnotation(Insert.class);
            if (insert != null) {
                sql = String.join(" ", insert.value());
            }
            if (sql != null) {
                out.put(m.getName(), sql);
            }
        }
        return out;
    }

    private static Path assistantModuleRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            candidate = p.resolve("src/main/java/com/smartdock/assistant");
            if (Files.isDirectory(candidate) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return candidate;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 assistant 模块源码目录");
    }

    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
