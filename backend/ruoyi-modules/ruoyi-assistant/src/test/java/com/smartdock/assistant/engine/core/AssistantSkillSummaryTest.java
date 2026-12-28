package com.smartdock.assistant.engine.core;

import io.agentscope.core.skill.AgentSkill;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能一句话摘要（summary）通用机制（2026-12-27）：
 * 优先级 = SKILL.md / 元数据可选 summary → 文档技能目录兜底 → 空串。
 * description 不受影响（模型触发仍只认 description）。
 */
@Tag("local")
class AssistantSkillSummaryTest {

    private static AgentSkill skill(String name, String summary) {
        Map<String, Object> meta = new HashMap<>();
        meta.put("name", name);
        meta.put("description", "desc-" + name);
        if (summary != null) {
            meta.put("summary", summary);
        }
        return new AgentSkill(meta, "body-" + name, Map.of(), "test");
    }

    @Test
    void 元数据summary优先并去首尾空白() {
        AgentSkill s = skill("custom-skill", "  自定义一句话摘要  ");
        assertThat(AssistantSkillSource.summaryOf(s)).isEqualTo("自定义一句话摘要");
        // 摘要与模型触发描述互不影响
        assertThat(s.getDescription()).isEqualTo("desc-custom-skill");
    }

    @Test
    void 文档技能没有元数据summary时回落目录中文摘要() {
        assertThat(AssistantSkillSource.summaryOf(skill("xlsx", null)))
            .isEqualTo(DocumentSkillCatalog.summaryOf("xlsx"));
        assertThat(AssistantSkillSource.summaryOf(skill("docx", "   ")))
            .isEqualTo(DocumentSkillCatalog.summaryOf("docx"));
    }

    @Test
    void 非文档技能没有元数据summary时返回空串() {
        assertThat(AssistantSkillSource.summaryOf(skill("weekly-report", null))).isEmpty();
        assertThat(AssistantSkillSource.summaryOf(skill("weekly-report", "   "))).isEmpty();
        assertThat(AssistantSkillSource.summaryOf(null)).isEmpty();
    }

    @Test
    void 元数据summary覆盖文档技能目录兜底() {
        assertThat(AssistantSkillSource.summaryOf(skill("xlsx", "外部覆写摘要"))).isEqualTo("外部覆写摘要");
    }
}
