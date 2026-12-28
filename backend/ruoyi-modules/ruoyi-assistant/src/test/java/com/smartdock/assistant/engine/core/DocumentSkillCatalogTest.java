package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q14（2026-12-16）：ZCode 文档技能 4 件套完整移植 + 4 查看器显式未移植 + 许可证冲突记录。
 * Q8（2026-12-17）：换成 Claude 官方四技能（Apache-2.0、无查看器、源文件数随来源提交）。
 */
@Tag("local")
class DocumentSkillCatalogTest {

    private static String resourceText(String path) {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path)) {
            assertThat(in).as("classpath 资源应存在: " + path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("读取资源失败: " + path, e);
        }
    }

    @Test
    void 四个文档技能与四个未移植查看器清单齐备() {
        assertThat(DocumentSkillCatalog.DOC_SKILLS).extracting(DocumentSkillCatalog.DocSkill::id)
            .containsExactly("docx", "pdf", "pptx", "xlsx");
        assertThat(DocumentSkillCatalog.UNPORTED_VIEWERS).isEmpty();
        assertThat(DocumentSkillCatalog.displayNameOf("docx")).isEqualTo("文档（Word）");
        assertThat(DocumentSkillCatalog.displayNameOf("pdf")).isEqualTo("PDF");
        assertThat(DocumentSkillCatalog.displayNameOf("pptx")).isEqualTo("演示文稿（PPT）");
        assertThat(DocumentSkillCatalog.displayNameOf("xlsx")).isEqualTo("表格（Excel）");
        assertThat(DocumentSkillCatalog.isDocSkill("docx-viewer")).isFalse();
    }

    @Test
    void 四个文档技能带中文一句话摘要且未知技能返回null() {
        assertThat(DocumentSkillCatalog.summaryOf("docx")).isEqualTo("读写 Word 文档（.docx），整理内容、样式与排版");
        assertThat(DocumentSkillCatalog.summaryOf("pdf")).isEqualTo("读取、合并、拆分与生成 PDF，支持 OCR、填表与加水印");
        assertThat(DocumentSkillCatalog.summaryOf("pptx")).isEqualTo("制作和修改演示文稿（.pptx），生成幻灯片与讲稿");
        assertThat(DocumentSkillCatalog.summaryOf("xlsx")).isEqualTo("读写表格（.xlsx、.csv），公式重算、图表与数据整理");
        assertThat(DocumentSkillCatalog.summaryOf("brainstorming")).isNull();
        assertThat(DocumentSkillCatalog.summaryOf(null)).isNull();
    }

    @Test
    void 文档技能关键文件与共享脚本随classpath打包并可读取() {
        for (String id : List.of("docx", "pdf", "pptx", "xlsx")) {
            String skill = resourceText("skills/" + id + "/SKILL.md");
            assertThat(skill).isNotBlank();
        }
        assertThat(resourceText("skills/docx/LICENSE.txt"))
            .contains("Apache License").contains("Version 2.0");
        assertThat(resourceText("skills/docx/scripts/office/soffice.py")).contains("run_soffice");
        assertThat(resourceText("skills/xlsx/scripts/recalc.py")).contains("RECALCULATE_MACRO");
        String notice = resourceText("skills/DOCUMENT-SKILLS-NOTICE.md");
        assertThat(notice).contains("Apache-2.0")
            .contains("github.com/anthropics/skills")
            .contains("c82f95bc9d46711013adb11f692bcd915f559ce0");
    }

    @Test
    void 源文件数量与源仓一致且文档技能可被技能装载层加载() throws Exception {
        Path base = Path.of("src/main/resources/skills");
        if (Files.isDirectory(base)) {
            try (var s = Files.walk(base.resolve("docx"))) {
                assertThat(s.filter(Files::isRegularFile).count()).isEqualTo(61);
            }
            try (var s = Files.walk(base.resolve("pdf"))) {
                assertThat(s.filter(Files::isRegularFile).count()).isEqualTo(12);
            }
            try (var s = Files.walk(base.resolve("pptx"))) {
                assertThat(s.filter(Files::isRegularFile).count()).isEqualTo(58);
            }
            try (var s = Files.walk(base.resolve("xlsx"))) {
                assertThat(s.filter(Files::isRegularFile).count()).isEqualTo(53);
            }
        }
        var loaded = SkillAssets.skillsForCatalog("000000");
        assertThat(loaded).extracting(SkillAssets.LoadedSkill::id)
            .contains("docx", "pdf", "pptx", "xlsx");
        for (String id : List.of("docx", "pdf", "pptx", "xlsx")) {
            SkillAssets.LoadedSkill sk = loaded.stream().filter(x -> id.equals(x.id())).findFirst().orElseThrow();
            assertThat(sk.name()).isEqualTo(DocumentSkillCatalog.displayNameOf(id));
            assertThat(sk.summary()).isEqualTo(DocumentSkillCatalog.summaryOf(id));
            assertThat(sk.body()).isNotBlank();
            assertThat(sk.minRole()).isEqualTo(com.smartdock.assistant.engine.tools.ToolIdentity.LEVEL_MEMBER);
        }
    }
}
