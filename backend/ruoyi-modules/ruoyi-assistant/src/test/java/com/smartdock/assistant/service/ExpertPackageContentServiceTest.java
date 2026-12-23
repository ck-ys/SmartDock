package com.smartdock.assistant.service;

import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageTestSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.smartdock.assistant.support.ExpertPackageTestSupport.find;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 内置内容读取（二期之三 WP2）：真实 classpath 8 推荐包与 16 通用技能可被扫描；
 * 自定义 ClassLoader 夹具验证 packsRoot / 兜底逻辑，不依赖数据库或 Spring 容器。
 */
@Tag("local")
class ExpertPackageContentServiceTest {

    @Test
    void 真实classpath_8个推荐包全部可读取并扫描通过() {
        ExpertPackageContentService service = new ExpertPackageContentService();
        List<ExpertPackageContentService.RecommendedMeta> catalog = service.recommendedCatalog();
        assertThat(catalog).hasSize(8);
        for (ExpertPackageContentService.RecommendedMeta meta : catalog) {
            Map<String, byte[]> files = service.readBuiltinPack(meta.packageId());
            assertThat(files).as("包 %s 的 classpath 文件", meta.packageId()).isNotEmpty();
            assertThat(files).containsKey("plugin.json");
            assertThat(files).containsKey("LICENSE");
            ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack(meta.packageId());
            assertThat(outcome).as("包 %s 扫描结果", meta.packageId()).isNotNull();
            assertThat(outcome.rejected()).as("包 %s 不应被拒收: %s", meta.packageId(),
                outcome.findings()).isFalse();
            assertThat(outcome.packageId()).isEqualTo(meta.packageId());
            assertThat(outcome.version()).isEqualTo(meta.version());
            assertThat(outcome.expertCount()).isEqualTo(meta.expertCount());
            assertThat(outcome.skillCount()).isEqualTo(meta.skillCount());
            assertThat(outcome.cautious()).isEqualTo(meta.cautious());
            assertThat(meta.license()).as("包 %s 兜底许可应与 plugin.json 一致", meta.packageId())
                .isEqualTo(outcome.license());
        }
        ExpertPackageScanner.Outcome sw = service.scanBuiltinPack("software-engineering");
        assertThat(sw).isNotNull();
        assertThat(sw.expertCount()).isEqualTo(5);
        assertThat(sw.skillCount()).isEqualTo(12);
        assertThat(service.scanBuiltinPack("does-not-exist")).isNull();
    }

    @Test
    void 真实classpath_与内置技能同名时扫描追加BUILTIN_SKILL_KEPT告警且含文案() {
        ExpertPackageContentService service = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack("thinking-decision");
        assertThat(outcome).isNotNull();
        long count = outcome.findings().stream()
            .filter(f -> "BUILTIN_SKILL_KEPT".equals(f.code())).count();
        assertThat(count).isEqualTo(4);
        for (String builtinId : List.of("first-principles", "thinking-pre-mortem",
            "thinking-second-order", "thinking-socratic")) {
            ExpertPackageFinding finding = find(outcome.findings(), "BUILTIN_SKILL_KEPT");
            assertThat(finding).isNotNull();
            ExpertPackageFinding matched = outcome.findings().stream()
                .filter(f -> "BUILTIN_SKILL_KEPT".equals(f.code())
                    && ("skills/" + builtinId + "/SKILL.md").equals(f.path()))
                .findFirst().orElseThrow();
            assertThat(matched.isWarn()).isTrue();
            assertThat(matched.message()).contains("沿用应用内置版本")
                .contains("不写入技能库").contains("不会覆盖内置技能");
        }
    }

    @Test
    void 真实classpath_软件工程包专家显示名用中文displayName且slug不变() {
        ExpertPackageContentService service = new ExpertPackageContentService();
        ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack("software-engineering");
        assertThat(outcome).isNotNull();
        Map<String, String> bySlug = new java.util.LinkedHashMap<>();
        for (var expert : outcome.projection().experts()) {
            bySlug.put(expert.slug(), expert.name());
        }
        assertThat(bySlug).containsEntry("software-engineering-code-reviewer", "代码审查员")
            .containsEntry("software-engineering-security-auditor", "安全审计师")
            .containsEntry("software-engineering-test-engineer", "测试工程师")
            .containsEntry("software-engineering-accessibility-auditor", "无障碍审计师")
            .containsEntry("software-engineering-web-performance-auditor", "Web 性能审计师");
    }

    @Test
    void 真实classpath_16个通用技能全部可读且含正文() {
        ExpertPackageContentService service = new ExpertPackageContentService();
        List<BuiltinSkillCatalog.BuiltinSkillMeta> skills = service.generalSkills();
        assertThat(skills).extracting(BuiltinSkillCatalog.BuiltinSkillMeta::skillId)
            .containsExactlyElementsOf(BuiltinSkillCatalog.GENERAL_SKILL_IDS);
        assertThat(skills).hasSize(16);
        for (BuiltinSkillCatalog.BuiltinSkillMeta meta : skills) {
            assertThat(meta.description()).isNotBlank();
            assertThat(meta.version()).isNotBlank();
            assertThat(meta.minRole()).isBetween(0, 2);
            assertThat(meta.body()).as("技能 %s 应有真实正文（WP3 资源在 classpath）", meta.skillId())
                .isNotBlank();
            assertThat(service.readBuiltinSkill(meta.skillId())).isPresent();
        }
    }

    @Test
    void 自定义classloader夹具可读packsRoot与技能() throws Exception {
        Path root = tempRoot.resolve("cp");
        Path pack = root.resolve("expert-packs/demo-pack");
        Files.createDirectories(pack.resolve("agents"));
        Files.createDirectories(pack.resolve("skills/demo-skill"));
        Files.writeString(pack.resolve("plugin.json"),
            ExpertPackageTestSupport.manifestJson("demo-pack", "9.9.0", "MIT"));
        Files.writeString(pack.resolve("LICENSE"), "MIT\n");
        Files.writeString(pack.resolve("agents/a.md"),
            ExpertPackageTestSupport.expertMd("a", "描述", "专家A"));
        Files.writeString(pack.resolve("skills/demo-skill/SKILL.md"),
            ExpertPackageTestSupport.skillMd("demo-skill", "技能描述", "技能A"));
        Path skills = root.resolve("skills/alpha");
        Files.createDirectories(skills);
        Files.writeString(skills.resolve("SKILL.md"),
            "---\nname: alpha\ndescription: 自定义\nminRole: admin\n---\n# Alpha\n正文\n");

        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            ExpertPackageContentService service =
                new ExpertPackageContentService(cl, ExpertPackageContentService.DEFAULT_PACKS_ROOT);
            ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack("demo-pack");
            assertThat(outcome).isNotNull();
            assertThat(outcome.rejected()).isFalse();
            assertThat(outcome.version()).isEqualTo("9.9.0");
            assertThat(outcome.expertCount()).isEqualTo(1);
            assertThat(outcome.skillCount()).isEqualTo(1);
            assertThat(service.scanBuiltinPack("missing-pack")).isNull();
            assertThat(BuiltinSkillCatalog.builtinMinRoles(cl)).containsEntry("alpha", 2);
            assertThat(BuiltinSkillCatalog.generalSkills(cl)).hasSize(16);
        }
    }

    @Test
    void 内置技能目录_判据覆盖旧10技能文档4技能与16通用技能且自定义minRole可覆盖() throws Exception {
        List<String> ids = BuiltinSkillCatalog.GENERAL_SKILL_IDS;
        assertThat(ids).hasSize(16);
        for (var skill : com.smartdock.assistant.engine.core.SkillAssets.SKILLS) {
            assertThat(BuiltinSkillCatalog.minRoleOf(skill.id())).isNotNull();
        }
        for (var doc : com.smartdock.assistant.engine.core.DocumentSkillCatalog.DOC_SKILLS) {
            assertThat(BuiltinSkillCatalog.minRoleOf(doc.id())).isNotNull();
        }
        assertThat(BuiltinSkillCatalog.generalSkills()).hasSize(16);
        for (String id : ids) {
            assertThat(BuiltinSkillCatalog.minRoleOf(id)).isNotNull();
            assertThat(BuiltinSkillCatalog.isBuiltin(id)).isTrue();
        }
        assertThat(BuiltinSkillCatalog.minRoleOf("not-a-builtin-skill-xyz")).isNull();
        assertThat(BuiltinSkillCatalog.minRoleName(0)).isEqualTo("member");
        assertThat(BuiltinSkillCatalog.minRoleName(1)).isEqualTo("publisher");
        assertThat(BuiltinSkillCatalog.minRoleName(2)).isEqualTo("admin");

        // 自定义 classloader：frontmatter minRole=admin 可覆盖兜底；未提供资源的已知通用技能仍保留兜底
        Path root = tempRoot.resolve("cp-role");
        Path skill = root.resolve("skills/custom-role-skill");
        Files.createDirectories(skill);
        Files.writeString(skill.resolve("SKILL.md"),
            "---\nname: custom-role-skill\ndescription: 中文说明\nminRole: admin\n"
                + "displayName: 自定义角色技能\nversion: \"2.0.0\"\n---\n# 正文\n");
        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            Map<String, Integer> roles = BuiltinSkillCatalog.builtinMinRoles(cl);
            assertThat(roles).containsEntry("custom-role-skill", 2);
            assertThat(roles).containsEntry("brainstorming", 0);
            BuiltinSkillCatalog.BuiltinSkillMeta meta = BuiltinSkillCatalog.readClasspathSkill(
                cl, "custom-role-skill").orElseThrow();
            assertThat(meta.displayName()).isEqualTo("自定义角色技能");
            assertThat(meta.minRole()).isEqualTo(2);
            assertThat(meta.version()).isEqualTo("2.0.0");
        }
    }

    @TempDir
    Path tempRoot;
}
