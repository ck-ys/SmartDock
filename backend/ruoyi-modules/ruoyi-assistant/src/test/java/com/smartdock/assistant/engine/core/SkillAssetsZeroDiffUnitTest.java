package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能门面口径护栏（R1 起家；B 批装载替换 2026-10-27 改口径）：SkillAssets 兼容门面读
 * {@link AssistantSkillSource}（官方仓）后，对外行为与内嵌对照表逐项一致——body/exists/
 * Holder 语义钉死。资产格式本身的零漂移护栏在 SkillOfficialFormatZeroDiffUnitTest
 * （官方全管线 vs 内嵌表）；本测试管「门面读新源后语义不变」。
 */
class SkillAssetsZeroDiffUnitTest {

    @Test
    @Tag("dev")
    void facadeSkillsMatchEmbeddedTable() {
        // 运行时门面（官方仓合并视图）与内嵌对照表逐字段一致——装载替换零行为变化的机器验收。
        // Q14 起 classpath 多出 4 个文档技能（无内嵌表对照，由 DocumentSkillCatalog 给显示名），
        // 内嵌 10 条仍逐字段零漂移、文档 4 条单独核对显示名/档位/正文非空。
        // 二期之三（2026-12-23）：classpath 再增 16 个通用内置技能（随应用升级、正文只读），
        // 无内嵌表对照，单独核对与 classpath frontmatter / 正文一致。
        List<SkillAssets.LoadedSkill> loaded = SkillAssets.skills();
        java.util.Set<String> expectedIds = new java.util.LinkedHashSet<>(
            SkillAssets.SKILLS.stream().map(SkillAssets.Skill::id).toList());
        DocumentSkillCatalog.DOC_SKILLS.stream().map(DocumentSkillCatalog.DocSkill::id).forEach(expectedIds::add);
        expectedIds.addAll(BuiltinSkillCatalog.GENERAL_SKILL_IDS);
        assertThat(loaded).hasSize(expectedIds.size());
        assertThat(loaded).extracting(SkillAssets.LoadedSkill::id)
            .containsExactlyInAnyOrderElementsOf(expectedIds);
        for (SkillAssets.LoadedSkill ls : loaded) {
            if (DocumentSkillCatalog.isDocSkill(ls.id())) {
                assertThat(ls.name()).as("文档技能 %s 显示名", ls.id())
                    .isEqualTo(DocumentSkillCatalog.displayNameOf(ls.id()));
                assertThat(ls.minRole()).as("文档技能 %s 门槛", ls.id())
                    .isEqualTo(ToolIdentity.LEVEL_MEMBER);
                assertThat(ls.body()).as("文档技能 %s 正文非空", ls.id()).isNotBlank();
                continue;
            }
            if (BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(ls.id())) {
                BuiltinSkillCatalog.BuiltinSkillMeta meta = BuiltinSkillCatalog
                    .readClasspathSkill(SkillAssets.class.getClassLoader(), ls.id()).orElseThrow();
                assertThat(ls.name()).as("通用内置技能 %s 显示名", ls.id()).isEqualTo(meta.displayName());
                assertThat(ls.description()).as("通用内置技能 %s 描述", ls.id()).isEqualTo(meta.description());
                assertThat(ls.minRole()).as("通用内置技能 %s 门槛", ls.id()).isEqualTo(meta.minRole());
                assertThat(ls.body().replace("\r\n", "\n").strip()).as("通用内置技能 %s 正文", ls.id())
                    .isEqualTo(meta.body().replace("\r\n", "\n").strip());
                continue;
            }
            SkillAssets.Skill src = SkillAssets.SKILLS.stream()
                .filter(s -> s.id().equals(ls.id())).findFirst().orElseThrow();
            assertThat(ls.name()).as("技能 %s 名称", ls.id()).isEqualTo(src.name());
            assertThat(ls.description()).as("技能 %s 描述", ls.id()).isEqualTo(src.description());
            assertThat(ls.minRole()).as("技能 %s 门槛", ls.id()).isEqualTo(src.minRole());
            assertThat(ls.body().replace("\r\n", "\n").strip()).as("技能 %s 正文", ls.id())
                .isEqualTo(src.embeddedBody().replace("\r\n", "\n").strip());
        }
    }

    @Test
    @Tag("dev")
    void bodyRoleGateAndUnknownId() {
        assertThat(SkillAssets.body("data-reading", ToolIdentity.LEVEL_MEMBER)).startsWith("你正在使用「数据解读」");
        // 任务技能已改为成员可用（minRole=member）；低于 member 的档位仍被门槛拦下
        assertThat(SkillAssets.body("create-mission", ToolIdentity.LEVEL_MEMBER))
            .startsWith("你正在使用「创建任务」");
        assertThat(SkillAssets.body("data-reading", -1)).isNull();
        assertThat(SkillAssets.body("no-such-skill", ToolIdentity.LEVEL_ADMIN)).isNull();
        assertThat(SkillAssets.body(null, ToolIdentity.LEVEL_ADMIN)).isNull();
        assertThat(SkillAssets.body(" data-reading ", ToolIdentity.LEVEL_MEMBER)).isNotNull();
        assertThat(SkillAssets.exists("urge-wording")).isTrue();
        assertThat(SkillAssets.exists("bogus")).isFalse();
    }

    @Test
    @Tag("dev")
    void holderClearsOnUnknownOrNullId() {
        // 5b 起 set 带租户判存（三审 dspro P1-3）；测试用全局租户口径（内置四技能在场）
        AssistantSkillHolder.set("t-zero-diff", "bogus-skill", "000000");
        assertThat(AssistantSkillHolder.get("t-zero-diff")).isNull();
        AssistantSkillHolder.set("t-zero-diff", "data-reading", "000000");
        assertThat(AssistantSkillHolder.get("t-zero-diff")).isEqualTo("data-reading");
        AssistantSkillHolder.set("t-zero-diff", null, "000000");
        assertThat(AssistantSkillHolder.get("t-zero-diff")).isNull();
        AssistantSkillHolder.set("t-zero-diff", "  ", "000000");
        assertThat(AssistantSkillHolder.get("t-zero-diff")).isNull();
    }
}
