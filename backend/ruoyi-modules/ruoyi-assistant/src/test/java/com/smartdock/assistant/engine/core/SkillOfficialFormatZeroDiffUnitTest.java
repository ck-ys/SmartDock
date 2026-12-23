package com.smartdock.assistant.engine.core;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.FileSystemSkillRepository;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B 批 A 地基零漂移护栏（2026-10-27）：官方格式技能资产（resources/skills/&lt;id&gt;/SKILL.md，
 * YAML frontmatter + 正文）与 SkillAssets 内嵌表逐字段一致——新旧两套资产在装载替换前
 * 必须完全等价，本测试就是那道「同技能集行为零变化」的机器验收。
 *
 * <p>走真官方管线（复制到临时目录后 FileSystemSkillRepository 全链路装载），顺带实测
 * 探针 1 的机制面：目录布局/frontmatter 解析/按名取技能都经官方代码，不经我们复刻。
 * （fat jar 内 classpath 枚举由 E2E 活体兜底，测试类路径为展开目录。）</p>
 */
class SkillOfficialFormatZeroDiffUnitTest {

    private static final Map<String, Integer> ROLE_LEVELS = Map.of(
        "member", 0, "publisher", 1, "admin", 2);

    /** classpath /skills 树复制到临时目录（FileSystemSkillRepository 只吃真实文件目录；
     *  测试类路径为展开目录，toURI 直转 Path 成立） */
    private static Path copySkillsTree(Path target) throws IOException {
        URL root = SkillOfficialFormatZeroDiffUnitTest.class.getResource("/skills");
        assertThat(root).as("classpath /skills 根必须存在（A 地基资产）").isNotNull();
        final Path src;
        try {
            src = Path.of(root.toURI());
        } catch (java.net.URISyntaxException e) {
            throw new IOException("classpath /skills 无法转文件路径", e);
        }
        try (Stream<Path> files = Files.walk(src)) {
            for (Path p : files.toList()) {
                String rel = src.relativize(p).toString();
                if (rel.isEmpty()) {
                    continue;
                }
                Path dst = target.resolve(rel);
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dst);
                } else {
                    Files.createDirectories(dst.getParent());
                    Files.copy(p, dst);
                }
            }
        }
        return target;
    }

    private static String skillText(String id) throws IOException {
        try (InputStream in = SkillOfficialFormatZeroDiffUnitTest.class
            .getResourceAsStream("/skills/" + id + "/SKILL.md")) {
            assertThat(in).as("技能 %s 的 SKILL.md 必须存在", id).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @Tag("dev")
    void officialRepoSkillsMatchEmbeddedTable() throws IOException {
        Path base = Files.createTempDirectory("skill-official-zero-diff");
        copySkillsTree(base);
        try (FileSystemSkillRepository repo = new FileSystemSkillRepository(base, false)) {
            List<AgentSkill> loaded = repo.getAllSkills();
            assertThat(loaded).as("官方仓装载技能数 = 内嵌表 10 条 + Q14 文档技能 4 条 + 二期之三通用技能 16 条")
                .hasSize(SkillAssets.SKILLS.size() + DocumentSkillCatalog.DOC_SKILLS.size()
                    + BuiltinSkillCatalog.GENERAL_SKILL_IDS.size());
            assertThat(loaded).as("classpath 技能总数钉死为 30（新增 / 丢失技能必须改这里）").hasSize(30);
            for (SkillAssets.Skill src : SkillAssets.SKILLS) {
                AgentSkill s = repo.getSkill(src.id());
                assertThat(s).as("官方仓能按名取技能 %s", src.id()).isNotNull();
                assertThat(s.getName()).isEqualTo(src.id());
                assertThat(s.getDescription()).as("技能 %s description", src.id())
                    .isEqualTo(src.description());
                Map<String, Object> meta = s.getMetadata();
                assertThat(meta.get("displayName")).as("技能 %s displayName", src.id())
                    .isEqualTo(src.name());
                assertThat(ROLE_LEVELS.get(meta.get("minRole"))).as("技能 %s minRole 档位", src.id())
                    .isEqualTo(src.minRole());
                // 平台转向 B2：所属业务模块也走零漂移护栏（缺失=核心技能空串）
                assertThat(String.valueOf(meta.getOrDefault("moduleKey", "")))
                    .as("技能 %s moduleKey", src.id()).isEqualTo(src.moduleKey());
                assertThat(norm(s.getSkillContent())).as("技能 %s 正文与内嵌表零漂移", src.id())
                    .isEqualTo(norm(src.embeddedBody()));
            }
            // Q14 文档技能：走官方格式装载，不重复内嵌表（正文直接来自资源文件）
            for (DocumentSkillCatalog.DocSkill doc : DocumentSkillCatalog.DOC_SKILLS) {
                AgentSkill s = repo.getSkill(doc.id());
                assertThat(s).as("官方仓能按名取文档技能 %s", doc.id()).isNotNull();
                assertThat(s.getName()).isEqualTo(doc.id());
                assertThat(s.getDescription()).as("文档技能 %s description", doc.id()).isNotBlank();
                assertThat(s.getSkillContent()).as("文档技能 %s 正文", doc.id()).isNotBlank();
                assertThat(String.valueOf(s.getMetadata().getOrDefault("moduleKey", "")))
                    .as("文档技能 %s 为核心能力、不挂业务模块", doc.id()).isEmpty();
            }
            // 二期之三（板 Q3-1 / Q8-1）：16 个通用技能随 jar 内置只读层，官方管线必须按目录名装载、
            // 默认 member 档（成员可取用）、带中文 displayName 与版本号
            for (String id : BuiltinSkillCatalog.GENERAL_SKILL_IDS) {
                AgentSkill s = repo.getSkill(id);
                assertThat(s).as("官方仓能按名取通用技能 %s", id).isNotNull();
                assertThat(s.getName()).isEqualTo(id);
                assertThat(s.getDescription()).as("通用技能 %s description", id).isNotBlank();
                assertThat(String.valueOf(s.getMetadata().get("displayName")))
                    .as("通用技能 %s displayName", id).isNotBlank();
                assertThat(ROLE_LEVELS.get(String.valueOf(s.getMetadata().get("minRole"))))
                    .as("通用技能 %s minRole 档位", id).isEqualTo(0);
                assertThat(String.valueOf(s.getMetadata().getOrDefault("version", "")))
                    .as("通用技能 %s version", id).isEqualTo("1.0.0");
                assertThat(s.getSkillContent()).as("通用技能 %s 正文", id).isNotBlank();
            }
        } finally {
            deleteRecursively(base);
        }
    }

    private static String norm(String text) {
        return text == null ? null : text.replace("\r\n", "\n").strip();
    }

    /** frontmatter 逐行防错位（name 首行/版本号存在），生成侧护栏；
     *  题7 甲反向护栏：触发词块不得回流（d799dd5 声称加了实际没加——三审 dsflash P1-3 抓的假绿灯） */
    @Test
    @Tag("dev")
    void frontmatterShapePinned() throws IOException {
        for (SkillAssets.Skill s : SkillAssets.SKILLS) {
            String md = skillText(s.id()).replace("\r\n", "\n");
            assertThat(md).startsWith("---\nname: " + s.id() + "\n");
            assertThat(md).contains("version: ");
            assertThat(md).contains("displayName: " + s.name() + "\n");
            assertThat(md).contains("minRole: ");
            assertThat(md).doesNotContain("triggers:");
        }
        // Q14 文档技能保留源插件 frontmatter（仅钉 name 首行与触发词不得回流）
        for (DocumentSkillCatalog.DocSkill doc : DocumentSkillCatalog.DOC_SKILLS) {
            String md = skillText(doc.id()).replace("\r\n", "\n");
            assertThat(md).startsWith("---\nname: " + doc.id() + "\n");
            assertThat(md).doesNotContain("triggers:");
        }
        // 二期之三 16 个通用技能：name 必须等于目录名（官方装载按目录名取技能），版本与最低角色钉死
        for (String id : BuiltinSkillCatalog.GENERAL_SKILL_IDS) {
            String md = skillText(id).replace("\r\n", "\n");
            assertThat(md).as("通用技能 %s name 首行", id).startsWith("---\nname: " + id + "\n");
            assertThat(md).as("通用技能 %s version", id).contains("version: \"1.0.0\"");
            assertThat(md).as("通用技能 %s minRole", id).contains("minRole: member");
            assertThat(md).as("通用技能 %s 不得带触发词块", id).doesNotContain("triggers:");
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> all = Files.walk(root)) {
            List<Path> list = all.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList();
            for (Path p : list) {
                Files.deleteIfExists(p);
            }
        }
    }
}
