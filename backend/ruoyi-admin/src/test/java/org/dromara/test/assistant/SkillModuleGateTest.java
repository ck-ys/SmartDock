package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantSkillSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 B2（2026-12-14）：技能跟随模块开关。
 *
 * <p>钉住三件事：①三个任务技能在技能资产里带 {@code moduleKey=mission}（frontmatter 真值）；
 * ②模块关着时它们不出现、其余技能清单不变（回归红线）；③空/ core 的 moduleKey 恒可见
 * （老租户的在线行默认 core，不因模块开关被误藏）。</p>
 */
@Tag("local")
class SkillModuleGateTest {

    private static final Set<String> MISSION_SKILLS =
        Set.of("create-mission", "create-template", "urge-wording");

    @Test
    void 三个任务技能带mission模块标记其余技能无模块标记() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.all("000000");
        assertEquals(10, all.size(), "内置技能共 10 条");
        for (AssistantSkillSource.SkillView v : all) {
            if (MISSION_SKILLS.contains(v.id())) {
                assertEquals("mission", v.moduleKey(), "任务技能必须带 mission 模块标记: " + v.id());
            } else {
                assertEquals("", v.moduleKey(), "核心技能不挂模块: " + v.id());
            }
        }
    }

    @Test
    void 任务模块关时三个任务技能不出现其余七个保持() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.all("000000");

        List<AssistantSkillSource.SkillView> visible =
            AssistantSkillSource.filterByModule(all, Set.of("mission"));

        assertEquals(7, visible.size(), "关任务 → 只剩 7 个核心技能");
        List<String> ids = visible.stream().map(AssistantSkillSource.SkillView::id).toList();
        for (String hidden : MISSION_SKILLS) {
            assertFalse(ids.contains(hidden), "任务技能不得出现: " + hidden);
        }
        assertTrue(ids.contains("data-reading"), "核心技能必须保留");
        assertTrue(ids.contains("weekly-report"), "核心技能必须保留");
    }

    @Test
    void 模块全开时清单与改动前一致() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.all("000000");

        List<AssistantSkillSource.SkillView> visible =
            AssistantSkillSource.filterByModule(all, Set.of());

        assertEquals(all, visible, "没有关闭模块时清单原样返回（回归红线）");
        assertEquals(10, visible.size());
    }

    @Test
    void 核心与空模块标记恒可见() {
        AssistantSkillSource.SkillView core =
            new AssistantSkillSource.SkillView("core-skill", "核心", "d", 0, "body", "core");
        AssistantSkillSource.SkillView empty =
            new AssistantSkillSource.SkillView("plain-skill", "普通", "d", 0, "body", "");
        AssistantSkillSource.SkillView mission =
            new AssistantSkillSource.SkillView("mission-skill", "任务", "d", 0, "body", "mission");

        List<AssistantSkillSource.SkillView> visible = AssistantSkillSource.filterByModule(
            List.of(core, empty, mission),
            Set.of("profile", "billing", "risk", "mission", "file_security"));

        assertEquals(List.of("core-skill", "plain-skill"),
            visible.stream().map(AssistantSkillSource.SkillView::id).toList(),
            "core/空 moduleKey 恒可见，关闭模块的技能被剔除");
    }

    @Test
    void 任务技能资产文件确实写了moduleKey前缀() throws Exception {
        for (String id : MISSION_SKILLS) {
            try (InputStream in = getClass().getResourceAsStream("/skills/" + id + "/SKILL.md")) {
                assertNotNull(in, "SKILL.md 必须存在: " + id);
                String md = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(md.contains("\nmoduleKey: mission\n"), "frontmatter 必须写 moduleKey: mission: " + id);
            }
        }
        try (InputStream in = getClass().getResourceAsStream("/skills/data-analysis/SKILL.md")) {
            assertNotNull(in);
            String md = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(md.contains("moduleKey:"), "核心技能不写模块标记");
        }
    }
}
