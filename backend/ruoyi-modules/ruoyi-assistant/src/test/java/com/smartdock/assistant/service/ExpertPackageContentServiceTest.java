package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.ExpertPackageQualityVo;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageTestSupport;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.smartdock.assistant.support.ExpertPackageTestSupport.find;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 内置内容读取（二期之三 WP2 + 本批正式化）：真实 classpath 12 推荐包（catalog.json 唯一目录）、
 * 质量记录读取、16 通用技能可被扫描；自定义 ClassLoader 夹具验证推荐目录 / 质量记录解析与
 * 缺 file / 非法格式口径，不依赖数据库或 Spring 容器。
 */
@Tag("local")
class ExpertPackageContentServiceTest {

    @Test
    void 真实classpath_12个推荐包全部可读取并扫描通过() {
        ExpertPackageContentService service = new ExpertPackageContentService();
        List<ExpertPackageContentService.RecommendedMeta> catalog = service.recommendedCatalog();
        assertThat(catalog).hasSize(12);
        assertThat(catalog).extracting(ExpertPackageContentService.RecommendedMeta::packageId)
            .containsExactly("software-engineering", "product-requirements", "marketing-content",
                "thinking-decision", "academic-paper", "research-insight", "health-medical",
                "social-casework", "finance-accounting", "enterprise-management",
                "document-office", "project-management");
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
            assertThat(meta.certification()).isEqualTo("official");
            assertThat(meta.sourceRepo()).isNotBlank();
            assertThat(meta.sourceCommit()).matches("[0-9a-f]{40}");
            assertThat(meta.sourcePath()).isNotBlank();
            assertThat(meta.qualityCheckedAt()).isEqualTo("2026-12-28");
            assertThat(meta.quality()).as("包 %s 质量记录", meta.packageId()).isNotNull();
            assertThat(meta.quality().acceptancePassed()).isEqualTo(10);
            assertThat(meta.quality().acceptanceTotal()).isEqualTo(10);
            assertThat(meta.quality().selfCheckPassed()).isEqualTo(7);
            assertThat(meta.quality().selfCheckTotal()).isEqualTo(7);
            assertThat(meta.quality().acceptanceCheckedAt()).isEqualTo("2026-12-28");
            assertThat(meta.quality().selfCheckCheckedAt()).isEqualTo("2026-12-28");
            assertThat(meta.quality().selfChecks()).hasSize(7);
            assertThat(meta.quality().updates()).isNotEmpty();
            assertThat(meta.kbBindingRequired() || !meta.cautious()).isTrue();
        }
        assertThat(catalog).filteredOn(ExpertPackageContentService.RecommendedMeta::cautious)
            .extracting(ExpertPackageContentService.RecommendedMeta::packageId)
            .containsExactly("health-medical", "social-casework", "finance-accounting");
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

    // ------------------------------------------------------------------
    // 推荐目录 / 质量记录夹具解析（自定义 ClassLoader，避免读取真实 parent catalog）
    // ------------------------------------------------------------------

    private static final String QUALITY_FX = """
        {
          "packageId": "fx-pack",
          "version": "1.0.0",
          "checkedAt": "2026-12-28",
          "acceptance": {"passed": 10, "total": 10, "method": "发布前要点覆盖核对",
            "questions": [{"id": "Q1", "question": "问题", "points": ["要点"], "covered": true}]},
          "selfCheck": {"passed": 7, "total": 7, "items": [
            {"id": "structure", "label": "包结构符合标准", "ok": true, "applicable": true, "detail": "ok"},
            {"id": "docSandbox", "label": "文档转换依赖", "ok": true, "applicable": false, "detail": "不适用"}
          ]},
          "updates": [{"version": "1.0.0", "date": "2026-12-20", "acceptance": "10/10",
            "selfCheck": "7/7", "changes": ["初始版本"]}]
        }
        """;

    private static String fxCatalogEntry(String packageId, boolean cautious) {
        return """
            {"packageId":"%s","name":"夹具包","description":"夹具描述","version":"1.0.0",
             "license":"MIT","expertCount":1,"skillCount":2,"cautious":%s,"certification":"official",
             "sourceRepo":"example/repo","sourceCommit":"%s","sourcePath":"skills/",
             "disclaimer":"%s","prohibited":%s,"kbBindingRequired":%s,"qualityCheckedAt":"2026-12-28"}
            """.formatted(packageId, cautious, "a".repeat(40),
            cautious ? "仅供演示，不构成专业意见" : "",
            cautious ? "[\"不承诺结果\",\"不替代持证人员\"]" : "[]",
            cautious);
    }

    @Test
    void 自定义classloader_夹具catalog与quality可解析_质量缺失返回null() throws Exception {
        String rootName = "fixture-packs-parse";
        Path root = tempRoot.resolve(rootName);
        Path packs = root.resolve(rootName);
        Files.createDirectories(packs.resolve("quality"));
        Files.writeString(packs.resolve("catalog.json"),
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false) + ","
                + fxCatalogEntry("no-quality-pack", false) + "]}");
        Files.writeString(packs.resolve("quality/fx-pack.json"), QUALITY_FX);
        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            ExpertPackageContentService service =
                new ExpertPackageContentService(cl, rootName);
            List<ExpertPackageContentService.RecommendedMeta> catalog = service.recommendedCatalog();
            assertThat(catalog).hasSize(2);
            ExpertPackageContentService.RecommendedMeta meta = service.recommendedMeta("fx-pack");
            assertThat(meta).isNotNull();
            assertThat(meta.name()).isEqualTo("夹具包");
            assertThat(meta.certification()).isEqualTo("official");
            assertThat(meta.sourceRepo()).isEqualTo("example/repo");
            assertThat(meta.sourceCommit()).isEqualTo("a".repeat(40));
            assertThat(meta.sourcePath()).isEqualTo("skills/");
            assertThat(meta.qualityCheckedAt()).isEqualTo("2026-12-28");
            assertThat(meta.kbBindingRequired()).isFalse();
            ExpertPackageQualityVo quality = meta.quality();
            assertThat(quality).isNotNull();
            assertThat(quality.acceptancePassed()).isEqualTo(10);
            assertThat(quality.acceptanceTotal()).isEqualTo(10);
            assertThat(quality.acceptanceMethod()).isEqualTo("发布前要点覆盖核对");
            assertThat(quality.acceptanceCheckedAt()).isEqualTo("2026-12-28");
            assertThat(quality.selfCheckPassed()).isEqualTo(7);
            assertThat(quality.selfCheckTotal()).isEqualTo(7);
            assertThat(quality.selfCheckCheckedAt()).isEqualTo("2026-12-28");
            assertThat(quality.selfChecks()).hasSize(2);
            assertThat(quality.selfChecks().get(0).id()).isEqualTo("structure");
            assertThat(quality.selfChecks().get(0).ok()).isTrue();
            assertThat(quality.selfChecks().get(0).applicable()).isTrue();
            assertThat(quality.selfChecks().get(1).applicable()).isFalse();
            assertThat(quality.updates()).hasSize(1);
            assertThat(quality.updates().get(0).version()).isEqualTo("1.0.0");
            assertThat(quality.updates().get(0).acceptance()).isEqualTo("10/10");
            assertThat(quality.updates().get(0).changes()).containsExactly("初始版本");
            assertThat(service.recommendedMeta("no-quality-pack").quality()).isNull();
            assertThat(service.recommendedMeta("missing-pack")).isNull();
        }
    }

    @Test
    void 自定义classloader_无catalog返回空列表() throws Exception {
        String rootName = "fixture-packs-empty";
        Path root = tempRoot.resolve(rootName);
        Files.createDirectories(root.resolve(rootName));
        Files.writeString(root.resolve(rootName).resolve("dummy.txt"), "x");
        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            ExpertPackageContentService service = new ExpertPackageContentService(cl, rootName);
            assertThat(service.recommendedCatalog()).isEmpty();
            assertThat(service.recommendedMeta("fx-pack")).isNull();
        }
    }

    @Test
    void 自定义classloader_catalog非法_一律500() throws Exception {
        assertBadCatalog("fixture-packs-bad-json", "{oops");
        assertBadCatalog("fixture-packs-bad-root", "[]");
        assertBadCatalog("fixture-packs-no-list", "{}");
        assertBadCatalog("fixture-packs-not-array", "{\"packages\":\"x\"}");
        assertBadCatalog("fixture-packs-no-cert",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false).replace(
                "\"official\"", "\"\"") + "]}");
        assertBadCatalog("fixture-packs-bad-cert",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false).replace(
                "\"official\"", "\"community\"") + "]}");
        assertBadCatalog("fixture-packs-cautious-no-disclaimer",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", true).replace(
                "仅供演示，不构成专业意见", "") + "]}");
        assertBadCatalog("fixture-packs-cautious-no-prohibited",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", true).replace(
                "[\"不承诺结果\",\"不替代持证人员\"]", "[]") + "]}");
        assertBadCatalog("fixture-packs-cautious-no-kb",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", true).replace(
                "\"kbBindingRequired\":true", "\"kbBindingRequired\":false") + "]}");
        assertBadCatalog("fixture-packs-no-source",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false).replace(
                "\"sourceRepo\":\"example/repo\",", "") + "]}");
        assertBadCatalog("fixture-packs-bad-count",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false).replace(
                "\"expertCount\":1", "\"expertCount\":\"one\"") + "]}");
        assertBadCatalog("fixture-packs-dup",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false) + ","
                + fxCatalogEntry("fx-pack", false) + "]}");
        assertBadCatalog("fixture-packs-bad-id",
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false).replace(
                "\"fx-pack\"", "\"../evil\"") + "]}");
    }

    private void assertBadCatalog(String rootName, String catalogJson) throws Exception {
        Path root = tempRoot.resolve(rootName);
        Path packs = root.resolve(rootName);
        Files.createDirectories(packs);
        Files.writeString(packs.resolve("catalog.json"), catalogJson);
        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            ExpertPackageContentService service = new ExpertPackageContentService(cl, rootName);
            assertThatThrownBy(service::recommendedCatalog)
                .as("非法目录 %s 应 500", rootName)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        }
    }

    @Test
    void 自定义classloader_quality格式非法或packageId不符_一律500() throws Exception {
        assertBadQuality("fixture-packs-q-json", "{oops");
        assertBadQuality("fixture-packs-q-mismatch",
            QUALITY_FX.replace("\"packageId\": \"fx-pack\"", "\"packageId\": \"other-pack\""));
        assertBadQuality("fixture-packs-q-no-acceptance",
            QUALITY_FX.replace("\"acceptance\"", "\"acceptanceX\""));
        assertBadQuality("fixture-packs-q-bad-item",
            QUALITY_FX.replace("\"items\": [", "\"items\": [\"oops\", "));
    }

    private void assertBadQuality(String rootName, String qualityJson) throws Exception {
        Path root = tempRoot.resolve(rootName);
        Path packs = root.resolve(rootName);
        Files.createDirectories(packs.resolve("quality"));
        Files.writeString(packs.resolve("catalog.json"),
            "{\"packages\":[" + fxCatalogEntry("fx-pack", false) + "]}");
        Files.writeString(packs.resolve("quality/fx-pack.json"), qualityJson);
        try (URLClassLoader cl = new URLClassLoader(new URL[] {root.toUri().toURL()},
            getClass().getClassLoader())) {
            ExpertPackageContentService service = new ExpertPackageContentService(cl, rootName);
            assertThatThrownBy(service::recommendedCatalog)
                .as("非法质量记录 %s 应 500", rootName)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        }
    }

    @Test
    void 默认目录静态元数据_审慎包带声明与禁止项_未知包返回null() {
        ExpertPackageContentService.RecommendedMeta health =
            ExpertPackageContentService.defaultRecommendedMeta("health-medical");
        assertThat(health).isNotNull();
        assertThat(health.cautious()).isTrue();
        assertThat(health.kbBindingRequired()).isTrue();
        assertThat(health.disclaimer()).isNotBlank();
        assertThat(health.prohibited()).isNotEmpty();
        assertThat(ExpertPackageContentService.defaultRecommendedMeta("finance-accounting").cautious())
            .isTrue();
        assertThat(ExpertPackageContentService.defaultRecommendedMeta("not-a-pack")).isNull();
        assertThat(ExpertPackageContentService.defaultRecommendedMeta(null)).isNull();
    }

    @Test
    void clearCacheForTest_同步清理默认静态目录缓存() throws Exception {
        ExpertPackageContentService.defaultRecommendedMeta("health-medical");
        java.lang.reflect.Field f = ExpertPackageContentService.class
            .getDeclaredField("defaultCatalogCache");
        f.setAccessible(true);
        assertThat(f.get(null)).isNotNull();
        new ExpertPackageContentService().clearCacheForTest();
        assertThat(f.get(null)).as("clearCacheForTest 必须清掉默认静态目录缓存").isNull();
    }

    @TempDir
    Path tempRoot;
}
