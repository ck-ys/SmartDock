package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q8（2026-12-17/18）：Claude 官方四技能接入后的可用性与资源完整性。
 *
 * <p>钉住四件事：①无运行环境时 4 个文档技能一律不可用并带「需要运行环境」原因；
 * ②运行环境就绪且冒烟通过时可用；③冒烟未通过/未验证标灰并带原因（不标可用）；
 * ④资源目录与许可说明一致（4 目录各含 LICENSE.txt + SKILL.md + scripts；NOTICE 含 Apache-2.0 与来源 commit）。</p>
 */
@Tag("local")
class DocumentSkillCatalogQ8Test {

    private static String resourceText(String path) {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path)) {
            assertThat(in).as("classpath 资源应存在: " + path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("读取资源失败: " + path, e);
        }
    }

    @Test
    void 无运行环境时四个文档技能不可用且原因带需要运行环境() {
        for (String id : List.of("docx", "pdf", "pptx", "xlsx")) {
            DocumentSkillCatalog.Availability a = DocumentSkillCatalog.availability(id, false);
            assertThat(a.available()).as(id + " 无运行环境不可用").isFalse();
            assertThat(a.disabledReason()).contains("需要运行环境");
            assertThat(a.requiresRuntime()).isTrue();
            assertThat(a.smokeStatus()).isEqualTo("passed");
            assertThat(DocumentSkillCatalog.available(id, false)).isFalse();
        }
        // 非文档技能不归本目录管：调用方先用 isDocSkill 分流；直接问按可用返回
        assertThat(DocumentSkillCatalog.isDocSkill("weekly-report")).isFalse();
        DocumentSkillCatalog.Availability other = DocumentSkillCatalog.availability("weekly-report", false);
        assertThat(other.available()).isTrue();
        assertThat(other.requiresRuntime()).isFalse();
        assertThat(other.disabledReason()).isEmpty();
    }

    @Test
    void 运行环境就绪且冒烟通过时四类可用() {
        for (String id : List.of("docx", "pdf", "pptx", "xlsx")) {
            DocumentSkillCatalog.DocSkill doc = DocumentSkillCatalog.find(id).orElseThrow();
            assertThat(doc.smokeStatus()).as(id + " 冒烟状态").isEqualTo(DocumentSkillCatalog.SmokeStatus.PASSED);
            DocumentSkillCatalog.Availability a = DocumentSkillCatalog.availability(id, true);
            assertThat(a.available()).as(id + " 运行环境就绪后可用").isTrue();
            assertThat(a.disabledReason()).isEmpty();
            assertThat(a.requiresRuntime()).isTrue();
            assertThat(a.smokePassed()).isTrue();
            assertThat(a.smokeStatus()).isEqualTo("passed");
            assertThat(DocumentSkillCatalog.available(id, true)).isTrue();
        }
    }

    @Test
    void 冒烟未通过或未验证时运行环境就绪也标灰并带原因() {
        DocumentSkillCatalog.DocSkill failed = new DocumentSkillCatalog.DocSkill(
            "docx", "文档（Word）", "document-skills", "c82f95bc", "Apache-2.0",
            DocumentSkillCatalog.SmokeStatus.FAILED, "缺 LibreOffice 无法转 PDF");
        DocumentSkillCatalog.Availability a = DocumentSkillCatalog.availabilityOf(failed, true);
        assertThat(a.available()).isFalse();
        assertThat(a.disabledReason()).contains("缺 LibreOffice 无法转 PDF");
        assertThat(a.requiresRuntime()).isTrue();
        assertThat(a.smokePassed()).isFalse();
        assertThat(a.smokeStatus()).isEqualTo("failed");

        DocumentSkillCatalog.DocSkill unverified = new DocumentSkillCatalog.DocSkill(
            "xlsx", "表格（Excel）", "document-skills", "c82f95bc", "Apache-2.0",
            DocumentSkillCatalog.SmokeStatus.UNVERIFIED, "");
        DocumentSkillCatalog.Availability b = DocumentSkillCatalog.availabilityOf(unverified, true);
        assertThat(b.available()).as("未实测通过不许标可用").isFalse();
        assertThat(b.disabledReason()).contains("未通过离线冒烟");
        assertThat(b.smokeStatus()).isEqualTo("unverified");

        // 运行环境未就绪优先标「需要运行环境」，不被冒烟状态盖掉
        DocumentSkillCatalog.Availability off = DocumentSkillCatalog.availabilityOf(failed, false);
        assertThat(off.disabledReason()).contains("需要运行环境");
    }

    @Test
    void 四个文档目录各含LICENSE与SKILL和脚本() {
        assertThat(DocumentSkillCatalog.DOC_SKILLS).extracting(DocumentSkillCatalog.DocSkill::id)
            .containsExactly("docx", "pdf", "pptx", "xlsx");
        assertThat(DocumentSkillCatalog.UNPORTED_VIEWERS).as("Claude 四技能无桌面查看器条目").isEmpty();
        for (String id : List.of("docx", "pdf", "pptx", "xlsx")) {
            String license = resourceText("skills/" + id + "/LICENSE.txt");
            assertThat(license).as(id + " LICENSE 为 Apache-2.0").contains("Apache License")
                .contains("Version 2.0").contains("http://www.apache.org/licenses/");
            assertThat(license).as(id + " LICENSE 不再是旧 ZCode 署名").doesNotContain("Z.ai");
            String skill = resourceText("skills/" + id + "/SKILL.md");
            assertThat(skill).as(id + " SKILL.md frontmatter").startsWith("---\nname: " + id + "\n");
            assertThat(skill).contains("description:");
            assertThat(skill).doesNotContain("zcode-python").doesNotContain("zcode_libreoffice");
        }
        // 四个目录的 skills/ 结构（Claude 官方四技能含 scripts/ 与脚本）
        assertThat(resourceText("skills/docx/scripts/office/soffice.py")).contains("run_soffice");
        assertThat(resourceText("skills/pdf/scripts/check_bounding_boxes.py")).isNotBlank();
        assertThat(resourceText("skills/pdf/FORMS.md")).isNotBlank();
        assertThat(resourceText("skills/pptx/scripts/slide_text.py")).isNotBlank();
        assertThat(resourceText("skills/xlsx/scripts/recalc.py")).contains("RECALCULATE_MACRO");
    }

    @Test
    void 许可说明含Apache2与来源提交且旧冲突口径不再作为现状() {
        String notice = resourceText("skills/DOCUMENT-SKILLS-NOTICE.md");
        assertThat(notice).contains("Apache-2.0").contains("Apache License 2.0");
        assertThat(notice).contains("c82f95bc9d46711013adb11f692bcd915f559ce0");
        assertThat(notice).contains("github.com/anthropics/skills");
        assertThat(notice).contains("docx").contains("pdf").contains("pptx").contains("xlsx");
        assertThat(notice).contains("LICENSE.txt");
        assertThat(notice).as("旧「待维护者法务确认」不能再当现状")
            .doesNotContain("待维护者法务确认");
    }
}
