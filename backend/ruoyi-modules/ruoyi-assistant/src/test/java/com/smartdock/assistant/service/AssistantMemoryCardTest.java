package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantMemoryEditBo;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantPiiFilter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 结构化记忆卡片的纯函数口径（P0-2）。
 *
 * <p>钉的是「字段怎么清洗、标题怎么兜底、关联编号怎么进出、清单行怎么拼」这四件事：
 * 它们决定落库值与模型看到的清单，错了都是静默的错误数据。纯静态方法直打，不起 Spring。</p>
 */
@Tag("local")
class AssistantMemoryCardTest {

    /** 真实过滤器（租户为空=只用确定性正则，不碰姓名字典库） */
    private final AssistantPiiFilter patternFilter = new AssistantPiiFilter(null);

    @Test
    void constantsMatchSchemaLimits() {
        assertThat(AssistantMemoryCards.TITLE_MAX).isEqualTo(40);
        assertThat(AssistantMemoryCards.SUMMARY_MAX).isEqualTo(80);
        assertThat(AssistantMemoryCards.WHY_MAX).isEqualTo(300);
        assertThat(AssistantMemoryCards.APPLIES_MAX).isEqualTo(300);
        assertThat(AssistantMemoryCards.RELATED_TEXT_MAX).isEqualTo(500);
        assertThat(AssistantMemoryCards.RELATED_COUNT_MAX).isEqualTo(20);
        assertThat(AssistantMemoryCards.TITLE_FALLBACK_CHARS).isEqualTo(20);
        assertThat(AssistantMemoryCards.CATALOG_MAX_CHARS).isEqualTo(3000);
        assertThat(AssistantMemoryCards.SOURCE_AI).isEqualTo("AI");
        assertThat(AssistantMemoryCards.SOURCE_AUTO).isEqualTo("AUTO");
        assertThat(AssistantMemoryCards.SOURCE_MANUAL).isEqualTo("MANUAL");
    }

    @Test
    void cleanOptionalReturnsNullForEmptyOrBlank() {
        assertThat(AssistantMemoryCards.cleanOptional(null, 40)).isNull();
        assertThat(AssistantMemoryCards.cleanOptional("", 40)).isNull();
        assertThat(AssistantMemoryCards.cleanOptional("   ", 40)).isNull();
        assertThat(AssistantMemoryCards.cleanOptional("\t\r\n", 40)).isNull();
    }

    @Test
    void cleanOptionalMasksThenTruncatesByCharCount() {
        // 先脱敏：普通手机号在 max 内完整掩码
        assertThat(AssistantMemoryCards.cleanOptional("我的手机 13800138000", 40))
            .isEqualTo("我的手机 138****8000");
        // 顺序铁律：先脱敏后截断。若先截 20 位，原文第 16-20 位只会留下 13800 明文前缀
        String raw = "a".repeat(15) + "13800138000";
        assertThat(AssistantMemoryCards.cleanOptional(raw, 20)).isEqualTo("a".repeat(15) + "138**");
        // 中文按字符数截断（不是 UTF-8 字节数）
        String chinese = "中".repeat(45);
        assertThat(AssistantMemoryCards.cleanOptional(chinese, 40)).hasSize(40);
        // 注入的租户过滤器同样参与（服务层走这条重载）
        assertThat(AssistantMemoryCards.cleanOptional("邮箱 a@b.com", 50, patternFilter, "t1"))
            .isEqualTo("邮箱 a**@b.com");
    }

    @Test
    void titleFallbackTakesFirstTwentyCharsOfContent() {
        String content = "一二三四五六七八九十一二三四五六七八九十甲乙丙丁戊";
        assertThat(AssistantMemoryCards.titleFallback(content))
            .isEqualTo("一二三四五六七八九十一二三四五六七八九十");
        assertThat(AssistantMemoryCards.titleFallback("短标题")).isEqualTo("短标题");
        assertThat(AssistantMemoryCards.titleFallback(null)).isEmpty();
    }

    @Test
    void cardContentOnlyCarriesNoStructuredFields() {
        AssistantMemoryCards.Card card = AssistantMemoryCards.Card.contentOnly("只记正文");
        assertThat(card.content()).isEqualTo("只记正文");
        assertThat(card.title()).isNull();
        assertThat(card.summary()).isNull();
        assertThat(card.why()).isNull();
        assertThat(card.appliesWhen()).isNull();
        assertThat(card.relatedIds()).isEmpty();
    }

    @Test
    void relatedIdsToJsonDedupesDropsNullAndCapsAtTwenty() {
        assertThat(AssistantMemoryCards.relatedIdsToJson(null)).isNull();
        assertThat(AssistantMemoryCards.relatedIdsToJson(List.of())).isNull();
        List<Long> withNull = new ArrayList<>(Arrays.asList(3L, null, 1L, 3L, 2L, null));
        assertThat(AssistantMemoryCards.relatedIdsToJson(withNull)).isEqualTo("[3,1,2]");

        List<Long> many = LongStream.rangeClosed(1, 25).boxed().toList();
        String expected = "[" + String.join(",", LongStream.rangeClosed(1, 20).boxed()
            .map(String::valueOf).toList()) + "]";
        assertThat(AssistantMemoryCards.relatedIdsToJson(many)).isEqualTo(expected);
    }

    @Test
    void relatedIdsFromJsonRoundTripsAndToleratesBadJson() {
        String json = AssistantMemoryCards.relatedIdsToJson(
            List.of(7202612200000000001L, 2L));
        assertThat(json).isEqualTo("[7202612200000000001,2]");
        assertThat(AssistantMemoryCards.relatedIdsFromJson(json))
            .containsExactly(7202612200000000001L, 2L);
        // 容错：数字字符串可读、非数字与 null 丢弃、重复只留一次
        assertThat(AssistantMemoryCards.relatedIdsFromJson("[1, \"2\", \"x\", null, 2]"))
            .containsExactly(1L, 2L);
        // 坏 JSON / 非数组 → 空列表，不抛异常
        assertThat(AssistantMemoryCards.relatedIdsFromJson("{bad")).isEmpty();
        assertThat(AssistantMemoryCards.relatedIdsFromJson("123")).isEmpty();
        assertThat(AssistantMemoryCards.relatedIdsFromJson(null)).isEmpty();
        assertThat(AssistantMemoryCards.relatedIdsFromJson("")).isEmpty();
    }

    @Test
    void parseRelatedIdsDropsNonNumericItems() {
        assertThat(AssistantMemoryCards.parseRelatedIds(null)).isEmpty();
        assertThat(AssistantMemoryCards.parseRelatedIds(
            Arrays.asList(" 12 ", "abc", "", null, "-5", "34", "99999999999999999999999")))
            .containsExactly(12L, 34L);
    }

    @Test
    void catalogLineHasThreeForms() {
        assertThat(AssistantMemoryCards.catalogLine(7202612200000000001L, "标题", "摘要"))
            .isEqualTo("#7202612200000000001 标题｜摘要");
        assertThat(AssistantMemoryCards.catalogLine(7L, "标题", null)).isEqualTo("#7 标题");
        assertThat(AssistantMemoryCards.catalogLine(7L, "标题", "   ")).isEqualTo("#7 标题");
        // 标题为空不出行（调用方保证标题/正文至少有一个；有标题的才算一行）
        assertThat(AssistantMemoryCards.catalogLine(7L, "  ", "摘要")).isNull();
        // 正文兜底重载：标题为空时取正文前 20 字
        String content = "这是一段很长的正文用于测试标题兜底规则确实只取前二十个字";
        assertThat(AssistantMemoryCards.catalogLine(7L, content, null, "摘要"))
            .isEqualTo("#7 " + AssistantMemoryCards.titleFallback(content) + "｜摘要");
    }

    @Test
    void catalogStatsAccumulatesCharsWithNewlineAndCapsAtThreeThousand() {
        AssistantMemoryCards.CatalogStats empty =
            AssistantMemoryCards.catalogStats(List.of());
        assertThat(empty.count()).isZero();
        assertThat(empty.chars()).isZero();

        // 每行 39 字 + 1 个换行 = 40；75 行正好 3,000 字，第 76 行不再收
        String line = "x".repeat(39);
        List<String> exact = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            exact.add(line);
        }
        AssistantMemoryCards.CatalogStats capped = AssistantMemoryCards.catalogStats(exact);
        assertThat(capped.count()).isEqualTo(75);
        assertThat(capped.chars()).isEqualTo(3000);

        // 跨线的行整行不收：每行 80 字 + 1 = 81；37 行 2,997，第 38 行会到 3,078
        String longLine = "y".repeat(80);
        List<String> over = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            over.add(longLine);
        }
        AssistantMemoryCards.CatalogStats stopped = AssistantMemoryCards.catalogStats(over);
        assertThat(stopped.count()).isEqualTo(37);
        assertThat(stopped.chars()).isEqualTo(2997);
    }

    @Test
    void editBoCarriesValidationLimits() throws Exception {
        assertFieldLimits("content", 200, true);
        assertFieldLimits("title", 40, false);
        assertFieldLimits("summary", 80, false);
        assertFieldLimits("why", 300, false);
        assertFieldLimits("appliesWhen", 300, false);
        assertFieldLimits("relatedIds", 20, false);
    }

    private static void assertFieldLimits(String name, int max, boolean notBlank) throws Exception {
        Field field = AssistantMemoryEditBo.class.getDeclaredField(name);
        Size size = field.getAnnotation(Size.class);
        assertThat(size).as(name + " 缺 @Size").isNotNull();
        assertThat(size.max()).as(name + " 上限").isEqualTo(max);
        assertThat(field.getAnnotation(NotBlank.class) != null)
            .as(name + " @NotBlank").isEqualTo(notBlank);
    }
}
