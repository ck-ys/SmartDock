package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.ExpertPackageQualityVo;
import com.smartdock.assistant.domain.vo.ExpertPackageSelfCheckVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdateRecordVo;
import com.smartdock.assistant.support.ExpertPackageFrontmatter;
import com.smartdock.assistant.support.ExpertPackageProjection;
import com.smartdock.assistant.support.ExpertPackageScanner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家包内容质量与正式门槛复验（本批 W3，对应执行计划 §6.3）：
 * catalog 12 条 = 实际扫描 12 包；每包 10 题 10 要点覆盖、7 项自检、版本更新记录；
 * 6 项正式门槛（结构、许可白名单、来源 repo/commit/path、版本+更新说明、纯文本无 scripts/hooks/mcp、
 * 审慎声明+10/10）；审慎三包声明覆盖每个专家与技能正文。
 */
@Tag("local")
class ExpertPackageQualityTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> LICENSE_WHITELIST = Set.of(
        "MIT", "MIT-0", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause");
    private static final Set<String> SELF_CHECK_IDS = Set.of(
        "structure", "licenseSource", "expertsLoad", "skillsCall", "kbBinding",
        "docSandbox", "cautiousDisclaimer");
    private static final Set<String> CAUTIOUS_IDS = Set.of(
        "health-medical", "social-casework", "finance-accounting");
    private static final String CHECKED_AT = "2026-12-28";
    private static final List<String> DISCLAIMER_MARKERS =
        List.of("免责声明", "使用边界", "仅作", "不构成");
    private static final List<String> PROHIBITED_MARKERS =
        List.of("不替代", "不诊断", "不推荐", "不承诺", "不收集", "禁止");

    private final ExpertPackageContentService service = new ExpertPackageContentService();

    @Test
    void 推荐目录12条_与实际扫描的12个包目录一一对应() throws Exception {
        List<ExpertPackageContentService.RecommendedMeta> catalog = service.recommendedCatalog();
        assertThat(catalog).hasSize(12);
        Set<String> catalogIds = catalog.stream()
            .map(ExpertPackageContentService.RecommendedMeta::packageId)
            .collect(Collectors.toCollection(TreeSet::new));
        Set<String> actual = new TreeSet<>();
        Resource[] resources = new PathMatchingResourcePatternResolver()
            .getResources("classpath*:expert-packs/*/plugin.json");
        for (Resource resource : resources) {
            String url = resource.getURL().toString();
            int idx = url.indexOf("/expert-packs/");
            assertThat(idx).as("插件资源路径 %s", url).isGreaterThanOrEqualTo(0);
            String rest = url.substring(idx + "/expert-packs/".length());
            int slash = rest.indexOf('/');
            assertThat(slash).isGreaterThan(0);
            actual.add(rest.substring(0, slash));
        }
        assertThat(actual).isEqualTo(catalogIds).hasSize(12);
    }

    @Test
    void 每包10道验收题要点覆盖_7项自检_版本更新记录齐全() throws Exception {
        for (ExpertPackageContentService.RecommendedMeta meta : service.recommendedCatalog()) {
            String pid = meta.packageId();
            ExpertPackageQualityVo quality = meta.quality();
            assertThat(quality).as("包 %s 缺质量记录", pid).isNotNull();
            assertThat(quality.acceptancePassed()).as("%s 验收通过数", pid).isEqualTo(10);
            assertThat(quality.acceptanceTotal()).as("%s 验收总数", pid).isEqualTo(10);
            assertThat(quality.acceptanceMethod()).as("%s 验收方法", pid).isNotBlank();
            assertThat(quality.acceptanceCheckedAt()).as("%s 验收日期", pid).isEqualTo(CHECKED_AT);
            assertThat(quality.acceptanceQuestions()).as("%s 验收题明细", pid).hasSize(10);
            assertThat(quality.acceptanceQuestions()).allSatisfy(q -> {
                assertThat(q.id()).isNotBlank();
                assertThat(q.question()).isNotBlank();
                assertThat(q.points()).hasSizeBetween(2, 4);
                assertThat(q.covered()).isTrue();
            });
            assertThat(quality.selfCheckPassed()).as("%s 自检通过数", pid).isEqualTo(7);
            assertThat(quality.selfCheckTotal()).as("%s 自检总数", pid).isEqualTo(7);
            assertThat(quality.selfCheckCheckedAt()).as("%s 自检日期", pid).isEqualTo(CHECKED_AT);

            List<ExpertPackageSelfCheckVo> items = quality.selfChecks();
            assertThat(items).as("%s 自检项数", pid).hasSize(7);
            assertThat(items).extracting(ExpertPackageSelfCheckVo::id)
                .containsExactlyInAnyOrderElementsOf(SELF_CHECK_IDS);
            for (ExpertPackageSelfCheckVo item : items) {
                assertThat(item.label()).as("%s 自检 %s label", pid, item.id()).isNotBlank();
                assertThat(item.ok()).as("%s 自检 %s 必须 ok", pid, item.id()).isTrue();
                assertThat(item.detail()).as("%s 自检 %s detail", pid, item.id()).isNotBlank();
            }
            ExpertPackageSelfCheckVo cautiousItem = items.stream()
                .filter(i -> "cautiousDisclaimer".equals(i.id())).findFirst().orElseThrow();
            assertThat(cautiousItem.applicable()).as("%s cautiousDisclaimer applicable", pid)
                .isEqualTo(meta.cautious());
            ExpertPackageSelfCheckVo kbItem = items.stream()
                .filter(i -> "kbBinding".equals(i.id())).findFirst().orElseThrow();
            assertThat(kbItem.applicable()).as("%s kbBinding applicable", pid)
                .isEqualTo(meta.kbBindingRequired());

            // 原始质量 JSON：10 题、每题 2–4 个要点、covered=true、要点短语在包内容里可核对
            JsonNode raw = readQualityJson(pid);
            assertThat(raw.path("packageId").asText()).isEqualTo(pid);
            assertThat(raw.path("version").asText()).isEqualTo(meta.version());
            assertThat(raw.path("checkedAt").asText()).isEqualTo(CHECKED_AT);
            JsonNode questions = raw.path("acceptance").path("questions");
            assertThat(questions.isArray()).as("%s acceptance.questions 数组", pid).isTrue();
            assertThat(questions).as("%s 验收题数量", pid).hasSize(10);
            String blob = normalizedPackText(service.readBuiltinPack(pid));
            int totalPoints = 0;
            int coveredPoints = 0;
            for (JsonNode question : questions) {
                String qid = question.path("id").asText();
                assertThat(qid).as("%s 题号", pid).isNotBlank();
                assertThat(question.path("question").asText()).as("%s %s 题干", pid, qid).isNotBlank();
                assertThat(question.path("covered").asBoolean(false)).as("%s %s covered", pid, qid)
                    .isTrue();
                JsonNode points = question.path("points");
                assertThat(points.isArray()).as("%s %s points 数组", pid, qid).isTrue();
                assertThat(points.size()).as("%s %s 要点数 2–4", pid, qid)
                    .isBetween(2, 4);
                for (JsonNode point : points) {
                    String text = point.asText();
                    assertThat(text).as("%s %s 要点文本", pid, qid).isNotBlank();
                    totalPoints++;
                    if (blob.contains(normalize(text))) {
                        coveredPoints++;
                    } else {
                        throw new AssertionError("包 " + pid + " 的质量要点未在包内容中找到：" + text);
                    }
                }
            }
            assertThat(totalPoints).as("%s 要点总数", pid).isGreaterThanOrEqualTo(20);
            assertThat(coveredPoints).isEqualTo(totalPoints);

            // 更新记录：首条=当前版本；升级包两条（当前+1.0.0），新包一条；格式与质量一致
            List<ExpertPackageUpdateRecordVo> updates = quality.updates();
            assertThat(updates).as("%s 更新记录", pid).isNotEmpty();
            assertThat(updates.get(0).version()).as("%s 首条更新记录版本", pid)
                .isEqualTo(meta.version());
            int expectedUpdates = "1.1.0".equals(meta.version()) ? 2 : 1;
            assertThat(updates).as("%s 更新记录条数", pid).hasSize(expectedUpdates);
            for (ExpertPackageUpdateRecordVo update : updates) {
                assertThat(update.version()).isNotBlank();
                assertThat(update.date()).matches("\\d{4}-\\d{2}-\\d{2}");
                assertThat(update.acceptance()).isEqualTo("10/10");
                assertThat(update.selfCheck()).isEqualTo("7/7");
                assertThat(update.changes()).isNotEmpty();
                assertThat(update.changes()).allMatch(change -> change != null && !change.isBlank());
            }
            if ("1.1.0".equals(meta.version())) {
                assertThat(updates).extracting(ExpertPackageUpdateRecordVo::version)
                    .contains("1.1.0", "1.0.0");
            } else {
                assertThat(updates.get(0).version()).isEqualTo("1.0.0");
            }
        }
    }

    @Test
    void 六项正式门槛_结构许可来源版本纯文本审慎全部通过() throws Exception {
        List<ExpertPackageContentService.RecommendedMeta> catalog = service.recommendedCatalog();
        assertThat(catalog).hasSize(12);
        assertThat(catalog).filteredOn(ExpertPackageContentService.RecommendedMeta::cautious)
            .extracting(ExpertPackageContentService.RecommendedMeta::packageId)
            .containsExactlyInAnyOrderElementsOf(CAUTIOUS_IDS);
        assertThat(catalog).filteredOn(m -> !m.cautious())
            .allMatch(m -> !m.kbBindingRequired());

        for (ExpertPackageContentService.RecommendedMeta meta : catalog) {
            String pid = meta.packageId();
            ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack(pid);
            assertThat(outcome).as("%s 扫描结果", pid).isNotNull();
            assertThat(outcome.rejected()).as("%s 不应被拒收", pid).isFalse();
            assertThat(outcome.packageId()).isEqualTo(pid);
            assertThat(outcome.version()).as("%s plugin.json 版本", pid).isEqualTo(meta.version());
            assertThat(outcome.expertCount()).as("%s 专家数", pid).isEqualTo(meta.expertCount());
            assertThat(outcome.skillCount()).as("%s 技能数", pid).isEqualTo(meta.skillCount());
            assertThat(outcome.cautious()).as("%s 审慎标识", pid).isEqualTo(meta.cautious());
            assertThat(outcome.cautious()).isEqualTo(CAUTIOUS_IDS.contains(pid));

            Map<String, byte[]> files = service.readBuiltinPack(pid);
            // 门槛 1：结构（plugin.json / LICENSE / NOTICE / 投影专家与技能可加载）
            assertThat(files).as("%s 文件集", pid)
                .containsKeys("plugin.json", "LICENSE", "NOTICE");
            assertThat(files.get("LICENSE")).as("%s LICENSE 非空", pid).isNotEmpty();
            assertThat(files.get("NOTICE")).as("%s NOTICE 非空", pid).isNotEmpty();
            JsonNode plugin = JSON.readTree(new String(files.get("plugin.json"), StandardCharsets.UTF_8));
            assertThat(plugin.path("$schema").asText()).as("%s plugin schema", pid)
                .startsWith("https://agent-plugins.org/schemas/");
            assertThat(plugin.path("name").asText()).isEqualTo(pid);
            assertThat(plugin.path("version").asText()).isEqualTo(meta.version());
            assertThat(plugin.path("displayName").asText()).isNotBlank();
            assertThat(plugin.path("description").asText()).isNotBlank();
            ExpertPackageProjection.Projection projection = outcome.projection();
            assertThat(projection).as("%s 投影", pid).isNotNull();
            assertThat(projection.experts()).as("%s 专家投影", pid).isNotEmpty();
            assertThat(projection.skills()).as("%s 技能投影", pid).isNotEmpty();
            for (ExpertPackageProjection.ProjectedExpert expert : projection.experts()) {
                assertThat(files).as("%s 专家文件 %s", pid, expert.sourceFile())
                    .containsKey(expert.sourceFile());
                assertThat(expert.systemPrompt()).as("%s 专家 %s 正文", pid, expert.slug())
                    .isNotBlank();
            }

            // 门槛 2：许可白名单（整体 + 根 LICENSE 文本 + 每个技能 frontmatter license）
            assertThat(outcome.license()).as("%s 整体许可白名单", pid)
                .isIn(LICENSE_WHITELIST);
            String licenseText = new String(files.get("LICENSE"), StandardCharsets.UTF_8);
            if ("MIT".equals(outcome.license())) {
                assertThat(licenseText).as("%s LICENSE 文本应为 MIT", pid).contains("MIT");
            } else if ("Apache-2.0".equals(outcome.license())) {
                assertThat(licenseText).as("%s LICENSE 文本应为 Apache", pid)
                    .contains("Apache License");
            }
            for (ExpertPackageProjection.ProjectedSkill skill : projection.skills()) {
                assertThat(files).as("%s 技能文件 %s", pid, skill.sourcePath())
                    .containsKey(skill.sourcePath());
                String skillText = new String(files.get(skill.sourcePath()), StandardCharsets.UTF_8);
                ExpertPackageFrontmatter.Parsed parsed = ExpertPackageFrontmatter.parse(skillText);
                String license = parsed.get("license");
                assertThat(license).as("%s 技能 %s frontmatter license", pid, skill.skillId())
                    .isNotBlank();
                assertThat(license.trim()).as("%s 技能 %s 许可白名单", pid, skill.skillId())
                    .isIn(LICENSE_WHITELIST);
                assertThat(skill.body()).as("%s 技能 %s 正文", pid, skill.skillId()).isNotBlank();
            }

            // 门槛 3：来源 repo / commit / path 可核且与 NOTICE 一致
            assertThat(meta.sourceRepo()).as("%s sourceRepo", pid).isNotBlank();
            assertThat(meta.sourceCommit()).as("%s sourceCommit 40 位 sha", pid)
                .matches("[0-9a-f]{40}");
            assertThat(meta.sourcePath()).as("%s sourcePath", pid).isNotBlank();
            String notice = new String(files.get("NOTICE"), StandardCharsets.UTF_8);
            assertThat(notice).as("%s NOTICE 应含 commit", pid).contains(meta.sourceCommit());
            if (meta.sourceRepo().startsWith("本项目原创")) {
                assertThat(notice).as("%s NOTICE 原创来源", pid)
                    .contains("本项目原创").contains("CaseMark/skills");
            } else {
                assertThat(notice).as("%s NOTICE 应含 repo", pid).contains(meta.sourceRepo());
            }
            for (String path : meta.sourcePath().split(",")) {
                String trimmed = path.trim();
                assertThat(trimmed).isNotBlank();
                if (trimmed.startsWith("原创")) {
                    assertThat(notice).as("%s NOTICE 原创路径声明", pid).contains("本项目原创");
                } else {
                    assertThat(notice).as("%s NOTICE 应含来源路径 %s", pid, trimmed)
                        .contains(trimmed);
                }
            }

            // 门槛 4：版本 + 更新说明（首条质量记录=当前版本；升级包两条；新包一条）
            ExpertPackageQualityVo quality = meta.quality();
            assertThat(quality).as("%s 质量记录", pid).isNotNull();
            assertThat(quality.updates()).isNotEmpty();
            assertThat(quality.updates().get(0).version()).isEqualTo(meta.version());

            // 门槛 5：纯文本，无 scripts / hooks / mcp
            assertThat(outcome.scriptCount()).as("%s scripts 数", pid).isZero();
            assertThat(outcome.mcpCount()).as("%s mcp 数", pid).isZero();
            assertThat(outcome.hookCount()).as("%s hooks 数", pid).isZero();
            for (ExpertPackageProjection.ProjectedSkill skill : projection.skills()) {
                assertThat(skill.hasScripts()).as("%s 技能 %s 不应带脚本", pid, skill.skillId())
                    .isFalse();
            }
            for (String path : files.keySet()) {
                String lower = path.toLowerCase(Locale.ROOT);
                assertThat(lower).as("%s 文件 %s 不应为 hooks/mcp/脚本", pid, path)
                    .doesNotEndWith("hooks.json")
                    .doesNotEndWith("mcp.json")
                    .doesNotStartWith("scripts/")
                    .doesNotContain("/scripts/");
                assertThat(lower).as("%s 文件 %s 不应为可执行脚本", pid, path)
                    .doesNotEndWith(".sh").doesNotEndWith(".py").doesNotEndWith(".js")
                    .doesNotEndWith(".mjs").doesNotEndWith(".cjs").doesNotEndWith(".ps1")
                    .doesNotEndWith(".bat").doesNotEndWith(".cmd");
            }

            // 门槛 6：审慎声明 + 10/10；非审慎包不要求声明但不得伪造审慎标识
            if (meta.cautious()) {
                assertThat(meta.disclaimer()).as("%s 审慎免责声明", pid).isNotBlank();
                assertThat(meta.prohibited()).as("%s 审慎禁止项", pid).isNotEmpty();
                assertThat(meta.prohibited()).allMatch(item -> item != null && !item.isBlank());
                assertThat(meta.kbBindingRequired()).as("%s 审慎必须绑定知识库", pid).isTrue();
                assertThat(quality.acceptancePassed()).isEqualTo(10);
                assertThat(quality.acceptanceTotal()).isEqualTo(10);
                assertThat(quality.selfCheckPassed()).isEqualTo(7);
                assertThat(quality.selfCheckTotal()).isEqualTo(7);
                assertThat(ExpertPackageScanner.isCautiousPackage(pid)).isTrue();
            } else {
                assertThat(meta.kbBindingRequired()).as("%s 非审慎不强制绑定", pid).isFalse();
                assertThat(ExpertPackageScanner.isCautiousPackage(pid)).isFalse();
            }
        }
    }

    @Test
    void 审慎三包_每个专家与技能正文均含免责声明标记与禁止项标记() {
        List<ExpertPackageContentService.RecommendedMeta> cautious = service.recommendedCatalog().stream()
            .filter(ExpertPackageContentService.RecommendedMeta::cautious).toList();
        assertThat(cautious).hasSize(3);
        assertThat(cautious).extracting(ExpertPackageContentService.RecommendedMeta::packageId)
            .containsExactlyInAnyOrderElementsOf(CAUTIOUS_IDS);
        for (ExpertPackageContentService.RecommendedMeta meta : cautious) {
            String pid = meta.packageId();
            ExpertPackageScanner.Outcome outcome = service.scanBuiltinPack(pid);
            assertThat(outcome).isNotNull();
            assertThat(outcome.rejected()).isFalse();
            List<String> texts = new ArrayList<>();
            for (ExpertPackageProjection.ProjectedExpert expert : outcome.projection().experts()) {
                texts.add("专家 " + expert.slug() + "：" + expert.systemPrompt());
            }
            for (ExpertPackageProjection.ProjectedSkill skill : outcome.projection().skills()) {
                texts.add("技能 " + skill.skillId() + "：" + skill.body());
            }
            assertThat(texts).as("%s 专家与技能正文", pid).isNotEmpty();
            for (String text : texts) {
                assertThat(DISCLAIMER_MARKERS.stream().anyMatch(text::contains))
                    .as("%s 应含免责声明标记：%s", pid, preview(text)).isTrue();
                assertThat(PROHIBITED_MARKERS.stream().anyMatch(text::contains))
                    .as("%s 应含禁止项标记：%s", pid, preview(text)).isTrue();
            }
        }
    }

    private JsonNode readQualityJson(String packageId) throws Exception {
        String name = "expert-packs/quality/" + packageId + ".json";
        InputStream in = ExpertPackageContentService.class.getClassLoader().getResourceAsStream(name);
        assertThat(in).as("质量记录资源 %s", name).isNotNull();
        try (InputStream stream = in) {
            return JSON.readTree(stream);
        }
    }

    private static String normalizedPackText(Map<String, byte[]> files) {
        StringBuilder sb = new StringBuilder();
        for (byte[] bytes : files.values()) {
            sb.append(new String(bytes, StandardCharsets.UTF_8)).append('\n');
        }
        return normalize(sb.toString());
    }

    private static String normalize(String raw) {
        return raw.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static String preview(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
