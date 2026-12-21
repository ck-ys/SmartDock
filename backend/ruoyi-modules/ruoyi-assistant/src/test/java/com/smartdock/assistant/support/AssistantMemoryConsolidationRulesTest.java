package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.model.AssistantMemory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 记忆自动整理纯函数口径（P3-2）：正文归一、规则去重分组、计划解析与校验、摘要拼句、
 * 「改了什么」JSON 往返。全部静态纯函数，不起 Spring。
 */
@Tag("local")
class AssistantMemoryConsolidationRulesTest {

    private static final String TENANT = "t1";
    private final AssistantPiiFilter piiFilter = new AssistantPiiFilter(null);

    private static AssistantMemory row(long id, String content) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(7L);
        m.setContent(content);
        m.setStatus(AssistantMemoryFacts.ST_ACTIVE);
        m.setDelFlag("0");
        return m;
    }

    private static AssistantMemory row(long id, String content, String title, Date lastUsedAt, Date updateTime) {
        AssistantMemory m = row(id, content);
        m.setTitle(title);
        m.setLastUsedAt(lastUsedAt);
        m.setUpdateTime(updateTime);
        return m;
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    @Test
    void normalizeContentCollapsesSpaceCaseAndTrailingPunctuation() {
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("  Hello   World  "))
            .isEqualTo("hello world");
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("用中文回答。")).isEqualTo("用中文回答");
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("用中文回答!！?？;；")).isEqualTo("用中文回答");
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("A\tB\nC")).isEqualTo("a b c");
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("Done!!!")).isEqualTo("done");
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("周报用中文。"))
            .isNotEqualTo(AssistantMemoryConsolidationRules.normalizeContent("周报用英文。"));
        assertThat(AssistantMemoryConsolidationRules.normalizeContent(null)).isEmpty();
        assertThat(AssistantMemoryConsolidationRules.normalizeContent("   。 ")).isEmpty();
    }

    @Test
    void dedupKeepsMostRecentlyUsedRowAndListsGone() {
        Date t1 = new Date(1_000L);
        Date t2 = new Date(2_000L);
        List<AssistantMemory> rows = List.of(
            row(11L, "周报用中文。", "周报语言", t1, t2),
            row(12L, "  周报用中文 ", "周报格式", t2, t1),
            row(13L, "周报用中文！！", null, null, new Date(9_000L)),
            row(14L, "别的内容", "别的", t1, t1));

        List<AssistantMemoryConsolidationRules.RuleDedupGroup> groups =
            AssistantMemoryConsolidationRules.dedupByContent(rows);

        assertThat(groups).hasSize(1);
        AssistantMemoryConsolidationRules.RuleDedupGroup g = groups.get(0);
        assertThat(g.keeperId()).isEqualTo(12L);
        assertThat(g.keeperTitle()).isEqualTo("周报格式");
        assertThat(g.gone()).extracting(AssistantMemoryConsolidationRules.GoneItem::id)
            .containsExactly(11L, 13L);
        assertThat(g.gone().get(1).content()).isEqualTo("周报用中文！！");
    }

    @Test
    void dedupFallsBackToUpdateTimeThenIdWhenNeverUsed() {
        AssistantMemory a = row(21L, "same", null, null, new Date(1_000L));
        AssistantMemory b = row(22L, "same", null, null, new Date(2_000L));
        AssistantMemory c = row(23L, "same", null, null, new Date(2_000L));

        List<AssistantMemoryConsolidationRules.RuleDedupGroup> groups =
            AssistantMemoryConsolidationRules.dedupByContent(List.of(a, b, c));

        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).keeperId()).isEqualTo(23L);
        assertThat(groups.get(0).gone()).extracting(AssistantMemoryConsolidationRules.GoneItem::id)
            .containsExactly(21L, 22L);
        // 标题空时用正文前 20 字兜底
        assertThat(groups.get(0).keeperTitle()).isEqualTo("same");
    }

    @Test
    void dedupIgnoresEmptyNormalizedContentAndSingleRows() {
        List<AssistantMemory> rows = List.of(
            row(31L, "。"), row(32L, " ；"), row(33L, "唯一一条"));

        assertThat(AssistantMemoryConsolidationRules.dedupByContent(rows)).isEmpty();
        assertThat(AssistantMemoryConsolidationRules.dedupByContent(null)).isEmpty();
    }

    @Test
    void parsePlanToleratesFenceAndSurroundingText() {
        String out = "好的，整理计划如下：\n```json\n"
            + "{\"merges\":[{\"keeper_id\":101,\"absorbed_ids\":[102,\"103\"],"
            + "\"title\":\"周报\",\"summary\":\"固定格式\",\"content\":\"周报固定三段\","
            + "\"why\":\"长期偏好\",\"applies_when\":\"写周报时\"}],"
            + "\"archived_ids\":[104]}\n```\n以上";

        AssistantMemoryConsolidationRules.Plan plan = AssistantMemoryConsolidationRules.parsePlan(out);

        assertThat(plan.parsed()).isTrue();
        assertThat(plan.merges()).hasSize(1);
        AssistantMemoryConsolidationRules.RawMerge m = plan.merges().get(0);
        assertThat(m.keeperId()).isEqualTo(101L);
        assertThat(m.absorbedIds()).containsExactly(102L, 103L);
        assertThat(m.title()).isEqualTo("周报");
        assertThat(m.content()).isEqualTo("周报固定三段");
        assertThat(m.appliesWhen()).isEqualTo("写周报时");
        assertThat(plan.archivedIds()).containsExactly(104L);
    }

    @Test
    void parsePlanEmptyArraysAndMissingKeysAreValid() {
        AssistantMemoryConsolidationRules.Plan empty =
            AssistantMemoryConsolidationRules.parsePlan("{\"merges\":[],\"archived_ids\":[]}");
        assertThat(empty.parsed()).isTrue();
        assertThat(empty.merges()).isEmpty();
        assertThat(empty.archivedIds()).isEmpty();

        AssistantMemoryConsolidationRules.Plan missing =
            AssistantMemoryConsolidationRules.parsePlan("{}");
        assertThat(missing.parsed()).isTrue();
        assertThat(missing.merges()).isEmpty();
        assertThat(missing.archivedIds()).isEmpty();

        AssistantMemoryConsolidationRules.Plan nullField =
            AssistantMemoryConsolidationRules.parsePlan("{\"merges\":null,\"archived_ids\":null}");
        assertThat(nullField.parsed()).isTrue();
    }

    @Test
    void parsePlanRejectsGarbageAndWrongShapes() {
        assertThat(AssistantMemoryConsolidationRules.parsePlan(null).parsed()).isFalse();
        assertThat(AssistantMemoryConsolidationRules.parsePlan("   ").parsed()).isFalse();
        assertThat(AssistantMemoryConsolidationRules.parsePlan("not json at all").parsed()).isFalse();
        assertThat(AssistantMemoryConsolidationRules.parsePlan("{\"merges\":{}}").parsed()).isFalse();
        assertThat(AssistantMemoryConsolidationRules.parsePlan("{\"archived_ids\":\"x\"}").parsed()).isFalse();
        assertThat(AssistantMemoryConsolidationRules.parsePlan("[1,2,3]").parsed()).isFalse();
    }

    @Test
    void parsePlanTruncatesOverTenMergesAndOverFiveArchived() {
        StringBuilder sb = new StringBuilder("{\"merges\":[");
        for (int i = 0; i < 12; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"keeper_id\":").append(100 + i).append(",\"absorbed_ids\":[1],\"content\":\"c\"}");
        }
        sb.append("],\"archived_ids\":[1,2,3,4,5,6,7]}");

        AssistantMemoryConsolidationRules.Plan plan = AssistantMemoryConsolidationRules.parsePlan(sb.toString());

        assertThat(plan.parsed()).isTrue();
        assertThat(plan.merges()).hasSize(AssistantMemoryConsolidationRules.MAX_MERGES);
        assertThat(plan.merges().get(9).keeperId()).isEqualTo(109L);
        assertThat(plan.archivedIds()).hasSize(AssistantMemoryConsolidationRules.MAX_ARCHIVED);
        assertThat(plan.archivedIds()).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void validatePlanDropsInvalidEntriesAndCleansFields() {
        List<AssistantMemory> snapshot = new ArrayList<>();
        for (long i = 1; i <= 7; i++) {
            snapshot.add(row(i, "记忆" + i));
        }
        String longTitle = repeat('题', 45);
        String longSummary = repeat('摘', 90);
        String longWhy = repeat('因', 350);
        String longApplies = repeat('用', 350);
        List<AssistantMemoryConsolidationRules.RawMerge> rawMerges = List.of(
            // 有效：手机号要脱敏，五个字段按列宽截断
            new AssistantMemoryConsolidationRules.RawMerge(1L, List.of(2L), longTitle, longSummary,
                "请用手机 13800138000 联系我", longWhy, longApplies),
            // 保留条不在快照
            new AssistantMemoryConsolidationRules.RawMerge(99L, List.of(3L), "t", null, "c", null, null),
            // 自己并自己
            new AssistantMemoryConsolidationRules.RawMerge(3L, List.of(3L), "t", null, "c", null, null),
            // 有效
            new AssistantMemoryConsolidationRules.RawMerge(3L, List.of(4L), "t3", null, "c3", null, null),
            // 编号重复：3 已被前面的组用掉
            new AssistantMemoryConsolidationRules.RawMerge(3L, List.of(5L), "t", null, "c", null, null),
            // 编号重复：1 已被前面的组用掉
            new AssistantMemoryConsolidationRules.RawMerge(5L, List.of(1L), "t", null, "c", null, null),
            // 空正文
            new AssistantMemoryConsolidationRules.RawMerge(6L, List.of(7L), "t", null, "   ", null, null),
            // 有效（前面空正文那组被丢弃后 5/6 仍空闲）
            new AssistantMemoryConsolidationRules.RawMerge(5L, List.of(6L), "t5", null, "c5", null, null),
            // 编号重复：5 已被上一组用掉
            new AssistantMemoryConsolidationRules.RawMerge(7L, List.of(5L), "t", null, "c", null, null));
        AssistantMemoryConsolidationRules.Plan plan = new AssistantMemoryConsolidationRules.Plan(
            rawMerges, List.of(7L, 1L, 99L, 7L), true);

        AssistantMemoryConsolidationRules.ValidatedPlan vp =
            AssistantMemoryConsolidationRules.validatePlan(plan, snapshot, piiFilter, TENANT);

        assertThat(vp.merges()).extracting(AssistantMemoryConsolidationRules.ValidatedMerge::keeperId)
            .containsExactly(1L, 3L, 5L);
        AssistantMemoryConsolidationRules.ValidatedMerge first = vp.merges().get(0);
        assertThat(first.absorbedIds()).containsExactly(2L);
        assertThat(first.title()).hasSize(40);
        assertThat(first.summary()).hasSize(80);
        assertThat(first.why()).hasSize(300);
        assertThat(first.appliesWhen()).hasSize(300);
        assertThat(first.content()).isEqualTo("请用手机 138****8000 联系我");
        assertThat(vp.archivedIds()).containsExactly(7L);
        assertThat(vp.dropped()).hasSize(9);
        String allDropped = String.join("\n", vp.dropped());
        assertThat(allDropped).contains("不在快照");
        assertThat(allDropped).contains("自己并自己");
        assertThat(allDropped).contains("已被前面的组使用");
        assertThat(allDropped).contains("正文为空");
        assertThat(allDropped).contains("与合并组重叠");
        assertThat(allDropped).contains("重复");
    }

    @Test
    void summaryTextMatchesExampleAndZeroCase() {
        assertThat(AssistantMemoryConsolidationRules.summaryText(2, 1, 3))
            .isEqualTo("合并 2 组、归档 1 条、去重 3 条");
        assertThat(AssistantMemoryConsolidationRules.summaryText(0, 0, 3)).isEqualTo("去重 3 条");
        assertThat(AssistantMemoryConsolidationRules.summaryText(1, 1, 0)).isEqualTo("合并 1 组、归档 1 条");
        assertThat(AssistantMemoryConsolidationRules.summaryText(0, 0, 0)).isEqualTo("没有需要整理的改动");
    }

    @Test
    void changesJsonRoundTripAndMalformedReturnsNull() {
        AssistantMemoryConsolidationRules.Changes changes = new AssistantMemoryConsolidationRules.Changes(
            List.of(new AssistantMemoryConsolidationRules.MergeChange(1L, "保留", 
                new AssistantMemoryConsolidationRules.TextFields("旧标题", "旧摘要", "旧正文", "旧原因", "旧场景"),
                new AssistantMemoryConsolidationRules.TextFields("新标题", "新摘要", "新正文", "新原因", "新场景"),
                List.of(new AssistantMemoryConsolidationRules.AbsorbedItem(2L, "被并", "被并正文")))),
            List.of(new AssistantMemoryConsolidationRules.ArchivedItem(3L, "归档条")),
            List.of(new AssistantMemoryConsolidationRules.RuleDedupGroup(4L, "去重保留",
                List.of(new AssistantMemoryConsolidationRules.GoneItem(5L, "重复正文")))),
            "合并 1 组、归档 1 条、去重 1 条");

        String json = AssistantMemoryConsolidationRules.toChangesJson(changes);
        AssistantMemoryConsolidationRules.Changes parsed = AssistantMemoryConsolidationRules.parseChanges(json);

        assertThat(parsed).isNotNull();
        assertThat(parsed.summaryText()).isEqualTo("合并 1 组、归档 1 条、去重 1 条");
        assertThat(parsed.merges()).hasSize(1);
        assertThat(parsed.merges().get(0).before().content()).isEqualTo("旧正文");
        assertThat(parsed.merges().get(0).after().appliesWhen()).isEqualTo("新场景");
        assertThat(parsed.merges().get(0).absorbed().get(0).content()).isEqualTo("被并正文");
        assertThat(parsed.archived().get(0).title()).isEqualTo("归档条");
        assertThat(parsed.ruleDedup().get(0).gone().get(0).content()).isEqualTo("重复正文");

        AssistantMemoryConsolidationRules.Changes empty =
            AssistantMemoryConsolidationRules.parseChanges("{\"summaryText\":\"x\"}");
        assertThat(empty).isNotNull();
        assertThat(empty.merges()).isEmpty();
        assertThat(empty.archived()).isEmpty();
        assertThat(empty.ruleDedup()).isEmpty();
        assertThat(empty.summaryText()).isEqualTo("x");

        assertThat(AssistantMemoryConsolidationRules.parseChanges(null)).isNull();
        assertThat(AssistantMemoryConsolidationRules.parseChanges("  ")).isNull();
        assertThat(AssistantMemoryConsolidationRules.parseChanges("not-json")).isNull();
    }

    @Test
    void fieldsOfAndDisplayTitleFallBackToContentPrefix() {
        AssistantMemory m = row(41L, "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯");
        m.setTitle("   ");
        m.setSummary("摘要");
        m.setWhy("原因");
        m.setAppliesWhen("场景");

        assertThat(AssistantMemoryConsolidationRules.displayTitle(m))
            .isEqualTo("一二三四五六七八九十甲乙丙丁戊己庚辛壬癸");
        assertThat(AssistantMemoryConsolidationRules.fieldsOf(m))
            .isEqualTo(new AssistantMemoryConsolidationRules.TextFields(null, "摘要", m.getContent(),
                "原因", "场景"));
        m.setTitle("自定义标题");
        assertThat(AssistantMemoryConsolidationRules.displayTitle(m)).isEqualTo("自定义标题");
    }

    @Test
    void validatePlanRejectsDuplicateAbsorbedIdsWithinSameGroup() {
        List<AssistantMemory> snapshot = List.of(row(1L, "记忆一"), row(2L, "记忆二"));
        AssistantMemoryConsolidationRules.Plan plan = new AssistantMemoryConsolidationRules.Plan(
            List.of(new AssistantMemoryConsolidationRules.RawMerge(1L, List.of(2L, 2L),
                "t", null, "合并正文", null, null)),
            List.of(), true);

        AssistantMemoryConsolidationRules.ValidatedPlan vp =
            AssistantMemoryConsolidationRules.validatePlan(plan, snapshot, piiFilter, TENANT);

        assertThat(vp.merges()).isEmpty();
        assertThat(vp.dropped()).hasSize(1);
        assertThat(vp.dropped().get(0)).contains("#2").contains("重复");
    }

    @Test
    void dedupSnapshotCarriesFullTextFieldsForKeeperAndGone() {
        AssistantMemory older = row(11L, "周报用中文。", "旧标题", null, null);
        older.setSummary("旧摘要");
        older.setWhy("旧原因");
        older.setAppliesWhen("旧场景");
        AssistantMemory keeper = row(12L, "周报用中文", "新标题", new Date(5_000L), null);
        keeper.setSummary("新摘要");
        keeper.setWhy("新原因");
        keeper.setAppliesWhen("新场景");

        List<AssistantMemoryConsolidationRules.RuleDedupGroup> groups =
            AssistantMemoryConsolidationRules.dedupByContent(List.of(older, keeper));

        assertThat(groups).hasSize(1);
        AssistantMemoryConsolidationRules.RuleDedupGroup g = groups.get(0);
        assertThat(g.keeperId()).isEqualTo(12L);
        assertThat(g.keeperBefore()).isEqualTo(new AssistantMemoryConsolidationRules.TextFields(
            "新标题", "新摘要", "周报用中文", "新原因", "新场景"));
        assertThat(g.gone().get(0).before()).isEqualTo(new AssistantMemoryConsolidationRules.TextFields(
            "旧标题", "旧摘要", "周报用中文。", "旧原因", "旧场景"));
    }

    @Test
    void changesJsonRoundTripKeepsFullSnapshotFields() {
        AssistantMemoryConsolidationRules.Changes changes = new AssistantMemoryConsolidationRules.Changes(
            List.of(new AssistantMemoryConsolidationRules.MergeChange(1L, "保留",
                new AssistantMemoryConsolidationRules.TextFields("旧标题", "旧摘要", "旧正文", "旧原因", "旧场景"),
                new AssistantMemoryConsolidationRules.TextFields("新标题", "新摘要", "新正文", "新原因", "新场景"),
                List.of(new AssistantMemoryConsolidationRules.AbsorbedItem(2L, "被并", "被并正文",
                    new AssistantMemoryConsolidationRules.TextFields("被并标题", "被并摘要", "被并正文",
                        "被并原因", "被并场景"))))),
            List.of(new AssistantMemoryConsolidationRules.ArchivedItem(3L, "归档条",
                new AssistantMemoryConsolidationRules.TextFields("归档标题", "归档摘要", "归档正文",
                    "归档原因", "归档场景"))),
            List.of(new AssistantMemoryConsolidationRules.RuleDedupGroup(4L, "去重保留",
                List.of(new AssistantMemoryConsolidationRules.GoneItem(5L, "重复正文",
                    new AssistantMemoryConsolidationRules.TextFields("重复标题", "重复摘要", "重复正文",
                        "重复原因", "重复场景"))),
                new AssistantMemoryConsolidationRules.TextFields("保留标题", "保留摘要", "保留正文",
                    "保留原因", "保留场景"))),
            "合并 1 组、归档 1 条、去重 1 条");

        AssistantMemoryConsolidationRules.Changes parsed =
            AssistantMemoryConsolidationRules.parseChanges(
                AssistantMemoryConsolidationRules.toChangesJson(changes));

        assertThat(parsed).isNotNull();
        assertThat(parsed.merges().get(0).absorbed().get(0).before().summary()).isEqualTo("被并摘要");
        assertThat(parsed.archived().get(0).before().why()).isEqualTo("归档原因");
        assertThat(parsed.ruleDedup().get(0).gone().get(0).before().appliesWhen()).isEqualTo("重复场景");
        assertThat(parsed.ruleDedup().get(0).keeperBefore().content()).isEqualTo("保留正文");
    }

    @Test
    void legacyChangesJsonWithoutSnapshotFieldsParsesWithoutNpe() {
        String legacy = "{\"merges\":[{\"keeperId\":1,\"keeperTitle\":\"保留\","
            + "\"before\":{\"content\":\"旧正文\"},\"after\":{\"content\":\"新正文\"},"
            + "\"absorbed\":[{\"id\":2,\"title\":\"被并\",\"content\":\"被并正文\"}]}],"
            + "\"archived\":[{\"id\":3,\"title\":\"归档条\"}],"
            + "\"ruleDedup\":[{\"keeperId\":4,\"keeperTitle\":\"去重保留\","
            + "\"gone\":[{\"id\":5,\"content\":\"重复正文\"}]}],\"summaryText\":\"x\"}";

        AssistantMemoryConsolidationRules.Changes parsed =
            AssistantMemoryConsolidationRules.parseChanges(legacy);

        assertThat(parsed).isNotNull();
        assertThat(parsed.merges().get(0).absorbed().get(0).id()).isEqualTo(2L);
        assertThat(parsed.merges().get(0).absorbed().get(0).before()).isNull();
        assertThat(parsed.archived().get(0).before()).isNull();
        assertThat(parsed.ruleDedup().get(0).gone().get(0).before()).isNull();
        assertThat(parsed.ruleDedup().get(0).keeperBefore()).isNull();
    }
}
