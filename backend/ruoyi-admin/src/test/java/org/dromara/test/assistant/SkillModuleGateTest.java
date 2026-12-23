package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantSkillSource;
import com.smartdock.assistant.engine.core.SkillAssets;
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
 *
 * <p>主审补充（2026-12-14）：「分析数据」技能正文是引导模型去调「问数据」工具，而问数据工具
 * 属于画像模块——画像关着时工具不注册，这个技能留着只会误导模型，所以同样挂 profile。</p>
 */
@Tag("local")
class SkillModuleGateTest {

    private static final Set<String> MISSION_SKILLS =
        Set.of("create-mission", "create-template", "urge-wording");

    /** 引导调用画像模块「问数据」工具的技能 */
    private static final Set<String> PROFILE_SKILLS = Set.of("data-analysis");

    /** Q14 移植的 4 个文档技能（docx / pdf / pptx / xlsx）：属于核心能力，不挂业务模块 */
    private static final Set<String> DOC_SKILLS = Set.of("docx", "pdf", "pptx", "xlsx");

    @Test
    void 任务技能带mission问数据技能带profile其余技能无模块标记() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.allForCatalog("000000");
        assertEquals(30, all.size(), "内置技能共 30 条（原 10 条 + Q14 文档技能 4 条 + 二期之三通用技能 16 条）");
        for (AssistantSkillSource.SkillView v : all) {
            if (MISSION_SKILLS.contains(v.id())) {
                assertEquals("mission", v.moduleKey(), "任务技能必须带 mission 模块标记: " + v.id());
            } else if (PROFILE_SKILLS.contains(v.id())) {
                assertEquals("profile", v.moduleKey(), "引导调用画像模块工具的技能必须带 profile 模块标记: " + v.id());
            } else {
                assertEquals("", v.moduleKey(), "核心技能不挂模块: " + v.id());
            }
        }
    }

    @Test
    void 画像模块关时问数据分析技能不出现其余二十九个保持() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.allForCatalog("000000");

        List<AssistantSkillSource.SkillView> visible =
            AssistantSkillSource.filterByModule(all, Set.of("profile"));

        assertEquals(29, visible.size(), "关画像 → 只剩 29 个技能（任务技能、核心技能与 16 个通用技能不受影响）");
        List<String> ids = visible.stream().map(AssistantSkillSource.SkillView::id).toList();
        for (String hidden : PROFILE_SKILLS) {
            assertFalse(ids.contains(hidden), "画像模块的技能不得出现: " + hidden);
        }
        assertTrue(ids.contains("data-reading"), "核心技能必须保留");
        assertTrue(ids.containsAll(MISSION_SKILLS), "任务技能不随画像开关变化");
        assertTrue(ids.containsAll(DOC_SKILLS), "Q14 文档技能不随画像开关变化");
    }

    @Test
    void 任务模块关时三个任务技能不出现其余二十七个保持() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.allForCatalog("000000");

        List<AssistantSkillSource.SkillView> visible =
            AssistantSkillSource.filterByModule(all, Set.of("mission"));

        assertEquals(27, visible.size(), "关任务 → 只剩 27 个核心技能（含 4 个文档技能 + 16 个通用技能）");
        List<String> ids = visible.stream().map(AssistantSkillSource.SkillView::id).toList();
        for (String hidden : MISSION_SKILLS) {
            assertFalse(ids.contains(hidden), "任务技能不得出现: " + hidden);
        }
        assertTrue(ids.contains("data-reading"), "核心技能必须保留");
        assertTrue(ids.contains("weekly-report"), "核心技能必须保留");
        assertTrue(ids.containsAll(DOC_SKILLS), "Q14 文档技能不随任务开关变化");
    }

    @Test
    void 模块全开时清单与改动前一致() {
        List<AssistantSkillSource.SkillView> all = AssistantSkillSource.allForCatalog("000000");

        List<AssistantSkillSource.SkillView> visible =
            AssistantSkillSource.filterByModule(all, Set.of());

        assertEquals(all, visible, "没有关闭模块时清单原样返回（回归红线）");
        assertEquals(30, visible.size());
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

    /**
     * 平台转向 Q6-1（2026-12-15）：列表不再按模块隐藏——模块关着的技能也返回，标灰并给出人话原因。
     * 钉住：默认五模块全关 → 核心 26/26 可用（原 6 + Q14 文档 4 + 二期之三通用技能 16）、
     * 4 个依赖技能 4/4 标灰且原因非空；开任务 + 画像 → 30/30 可用。
     */
    @Test
    void 默认全关_二十六个核心可用四个依赖技能标灰且原因非空() {
        List<SkillAssets.CatalogSkill> all = SkillAssets.catalogSkills("000000", ALL_CLOSED);

        assertEquals(30, all.size(), "列表不再按模块隐藏：30 个技能都返回");
        List<String> availableIds = all.stream()
            .filter(SkillAssets.CatalogSkill::available)
            .map(SkillAssets.CatalogSkill::id)
            .toList();
        assertEquals(26, availableIds.size(), "核心技能 26/26 可运行（含 Q14 文档技能 4 个 + 通用技能 16 个）");
        for (SkillAssets.CatalogSkill s : all) {
            if (availableIds.contains(s.id())) {
                assertEquals("", s.moduleKey(), "可用的是核心技能: " + s.id());
                assertEquals("", s.disabledReason(), "可用技能不给原因: " + s.id());
            } else {
                assertFalse(s.disabledReason().isBlank(), "标灰技能必须写明原因: " + s.id());
            }
        }
        for (String id : MISSION_SKILLS) {
            SkillAssets.CatalogSkill s = find(all, id);
            assertFalse(s.available(), "任务技能默认标灰: " + id);
            assertEquals("需开启任务模块（含画像）", s.disabledReason(),
                "任务与画像都关时要说明任务依赖画像: " + id);
        }
        SkillAssets.CatalogSkill data = find(all, "data-analysis");
        assertFalse(data.available(), "画像技能默认标灰");
        assertEquals("需开启画像模块", data.disabledReason(),
            "分析数据只依赖画像（问数据工具属 profile），不带任务依赖");
    }

    @Test
    void 开任务与画像后_三十个技能全部可用() {
        List<SkillAssets.CatalogSkill> all = SkillAssets.catalogSkills("000000", PROFILE_MISSION_OPEN);

        assertEquals(30, all.size());
        assertTrue(all.stream().allMatch(SkillAssets.CatalogSkill::available),
            "开启任务 + 画像后 30/30 可运行");
        assertTrue(all.stream().allMatch(s -> s.disabledReason().isEmpty()),
            "可用技能 disabledReason 为空串");
    }

    @Test
    void 管理台全量技能包含依赖模块未开的条目() {
        assertEquals(30, SkillAssets.skillsForCatalog("000000").size(),
            "管理台技能库必须拿到全部 30 个（含 4 个依赖模块未开的 + Q14 文档技能 4 个 + 二期之三通用技能 16 个），才能按可用性标灰而不是直接消失");
    }

    private static SkillAssets.CatalogSkill find(List<SkillAssets.CatalogSkill> all, String id) {
        return all.stream().filter(s -> s.id().equals(id)).findFirst()
            .orElseThrow(() -> new AssertionError("技能不在目录里: " + id));
    }

    private static final Set<String> ALL_CLOSED = Set.of(
        "profile", "billing", "risk", "mission", "file_security");

    /** 只开任务 + 画像（其余三个业务模块仍关） */
    private static final Set<String> PROFILE_MISSION_OPEN = Set.of(
        "billing", "risk", "file_security");

    @Test
    void 任务技能资产文件确实写了moduleKey前缀() throws Exception {
        for (String id : MISSION_SKILLS) {
            try (InputStream in = getClass().getResourceAsStream("/skills/" + id + "/SKILL.md")) {
                assertNotNull(in, "SKILL.md 必须存在: " + id);
                String md = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                assertTrue(md.contains("\nmoduleKey: mission\n"), "frontmatter 必须写 moduleKey: mission: " + id);
            }
        }
        try (InputStream in = getClass().getResourceAsStream("/skills/data-analysis/SKILL.md")) {
            assertNotNull(in);
            String md = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            assertTrue(md.contains("\nmoduleKey: profile\n"), "分析数据技能 frontmatter 必须写 moduleKey: profile");
        }
        // 没挂模块的核心技能（含 Q14 文档技能）：frontmatter 不得出现模块标记
        java.util.List<String> coreIds = new java.util.ArrayList<>(List.of("data-reading", "draft-notice", "weekly-report"));
        coreIds.addAll(DOC_SKILLS);
        for (String id : coreIds) {
            try (InputStream in = getClass().getResourceAsStream("/skills/" + id + "/SKILL.md")) {
                assertNotNull(in, "SKILL.md 必须存在: " + id);
                String md = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                assertFalse(md.contains("moduleKey:"), "核心技能不写模块标记: " + id);
            }
        }
    }
}
