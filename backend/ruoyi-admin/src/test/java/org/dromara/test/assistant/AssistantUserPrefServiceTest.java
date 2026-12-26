package org.dromara.test.assistant;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.smartdock.assistant.domain.bo.AssistantUserPrefBo;
import com.smartdock.assistant.domain.model.AssistantUserPref;
import com.smartdock.assistant.domain.vo.AssistantUserPrefVo;
import com.smartdock.assistant.mapper.AssistantUserPrefMapper;
import com.smartdock.assistant.service.AssistantUserPrefService;

import java.util.Date;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批C Q8（2026-11-15）：常规偏好纯函数口径。
 *
 * <p>覆盖三件事：①缺值落默认（与前端 DEFAULTS 对齐）；②'1'/'0' 与布尔的互转；
 * ③枚举外的值必须拒绝——静默改默认会让用户以为保存成功了。</p>
 */
@Tag("local")
class AssistantUserPrefServiceTest {

    @Test
    void bitDefaultsWhenNull() {
        assertEquals("1", AssistantUserPrefService.bit(null, true));
        assertEquals("0", AssistantUserPrefService.bit(null, false));
        assertEquals("1", AssistantUserPrefService.bit(Boolean.TRUE, false));
        assertEquals("0", AssistantUserPrefService.bit(Boolean.FALSE, true));
    }

    @Test
    void flagIsTrueUnlessExplicitZero() {
        // 缺行/老数据可能不带值：只有明确的 '0' 才算关
        assertTrue(AssistantUserPrefService.flag(null));
        assertTrue(AssistantUserPrefService.flag("1"));
        assertTrue(!AssistantUserPrefService.flag("0"));
    }

    @Test
    void pickKeepsAllowedValue() {
        Set<String> allowed = Set.of("enter", "ctrl-enter");
        assertEquals("ctrl-enter", AssistantUserPrefService.pick("ctrl-enter", "enter", allowed, "发送键"));
    }

    @Test
    void pickFallsBackWhenBlank() {
        Set<String> allowed = Set.of("system", "full", "reduced");
        assertEquals("system", AssistantUserPrefService.pick(null, "system", allowed, "动效强度"));
        assertEquals("system", AssistantUserPrefService.pick("", "system", allowed, "动效强度"));
    }

    @Test
    void pickRejectsUnknownValue() {
        Set<String> allowed = Set.of("standard", "large");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> AssistantUserPrefService.pick("huge", "standard", allowed, "回答字号"));
        assertTrue(ex.getMessage().contains("回答字号"));
        assertTrue(ex.getMessage().contains("huge"));
    }

    @Test
    void boNullMeansAllDefaults() {
        // 空对象 {}（字段全 null）= 全默认。注意：真正无 body 的请求会在 @RequestBody 解析阶段被拒，
        // 「空 body = 全默认」不成立；这里覆盖的是空对象语义。
        AssistantUserPrefBo bo = new AssistantUserPrefBo();
        assertEquals("enter", AssistantUserPrefService.pick(bo.getSendKey(), AssistantUserPrefService.DEF_SEND_KEY,
            Set.of("enter", "ctrl-enter"), "发送键"));
        assertEquals("1", AssistantUserPrefService.bit(bo.getStreamOutput(), AssistantUserPrefService.DEF_STREAM_OUTPUT));
        assertEquals("0", AssistantUserPrefService.bit(bo.getToolsOpen(), AssistantUserPrefService.DEF_TOOLS_OPEN));
    }

    @Test
    void answerPreferenceNormalizeStripsWhitespaceAndLimits() {
        assertEquals("", AssistantUserPrefService.normalizeAnswerPreference(null));
        assertEquals("", AssistantUserPrefService.normalizeAnswerPreference("   "));
        assertEquals("", AssistantUserPrefService.normalizeAnswerPreference("　　"), "全角空格与指纹侧 isBlank 同口径");
        assertEquals("先给结论，再展开", AssistantUserPrefService.normalizeAnswerPreference("  先给结论，再展开  "));
        assertEquals("先给结论，再展开", AssistantUserPrefService.normalizeAnswerPreference("　先给结论，再展开　"));
        assertEquals("字".repeat(200), AssistantUserPrefService.normalizeAnswerPreference("字".repeat(200)));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> AssistantUserPrefService.normalizeAnswerPreference("字".repeat(201)));
        assertTrue(ex.getMessage().contains("200"));
    }

    @Test
    void savePassesNullForLegacyClientAndEmptyForExplicitClearWithoutReadModifyWrite() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);

        AssistantUserPrefBo legacy = new AssistantUserPrefBo(); // 旧前端 7 项 payload：没有 answerPreference
        legacy.setSendKey("ctrl-enter");
        legacy.setStreamOutput(false);
        svc.save("t1", 7L, legacy);

        // null 交给同一条 UPSERT：冲突时 CASE 保留库中原值（不再先 SELECT 再写，无并发覆盖窗口）
        verify(mapper).upsertOwn(anyLong(), eq("t1"), eq(7L), eq("ctrl-enter"), eq("0"), anyString(), anyString(),
            anyString(), anyString(), anyString(), isNull(), any(Date.class));

        AssistantUserPrefBo clear = new AssistantUserPrefBo();
        clear.setAnswerPreference("   ");
        svc.save("t1", 7L, clear);
        verify(mapper).upsertOwn(anyLong(), eq("t1"), eq(7L), eq("enter"), eq("1"), eq("0"), eq("1"),
            eq("system"), eq("standard"), eq("1"), eq(""), any(Date.class));
        verify(mapper, never()).selectOwn(anyString(), anyLong());
    }

    @Test
    void loadReturnsAnswerPreferenceOrDefaultsForMissingRow() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        when(mapper.selectOwn("t1", 7L)).thenReturn(null);

        AssistantUserPrefVo defaults = svc.load("t1", 7L);
        assertFalse(defaults.isSaved());
        assertEquals(AssistantUserPrefService.DEF_SEND_KEY, defaults.getSendKey());
        assertEquals(AssistantUserPrefService.DEF_STREAM_OUTPUT, defaults.isStreamOutput());
        assertEquals(AssistantUserPrefService.DEF_ANSWER_PREFERENCE, defaults.getAnswerPreference());

        AssistantUserPref row = new AssistantUserPref();
        row.setSendKey("ctrl-enter");
        row.setStreamOutput("0");
        row.setToolsOpen("1");
        row.setAutoRetry("0");
        row.setMotion("full");
        row.setAnswerSize("large");
        row.setAskAutoContinue("0");
        row.setAnswerPreference("　先给结论  ");
        when(mapper.selectOwn("t1", 7L)).thenReturn(row);

        AssistantUserPrefVo loaded = svc.load("t1", 7L);
        assertTrue(loaded.isSaved());
        assertEquals("ctrl-enter", loaded.getSendKey());
        assertEquals(false, loaded.isStreamOutput());
        assertEquals("先给结论", loaded.getAnswerPreference());
    }

    @Test
    void answerPreferenceReadsStrippedValueAndFallsBackOnMissingInputOrRow() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPref row = new AssistantUserPref();
        row.setAnswerPreference("　分点回答  ");
        when(mapper.selectOwn("t1", 8L)).thenReturn(row);

        assertEquals("分点回答", svc.answerPreference("t1", 8L));
        assertEquals("", svc.answerPreference(null, 8L));
        assertEquals("", svc.answerPreference("t1", null));

        when(mapper.selectOwn("t1", 9L)).thenReturn(null);
        assertEquals("", svc.answerPreference("t1", 9L));
        AssistantUserPref rowWithNull = new AssistantUserPref();
        when(mapper.selectOwn("t1", 10L)).thenReturn(rowWithNull);
        assertEquals("", svc.answerPreference("t1", 10L));
    }

    @Test
    void pickTruncatesLongEcho() {
        // 非法值可能是一整段长文本：回显前截断，别把原文塞进响应和操作日志
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> AssistantUserPrefService.pick("x".repeat(80), "standard", Set.of("standard", "large"), "回答字号"));
        assertTrue(ex.getMessage().contains("…"));
        assertTrue(ex.getMessage().length() < 80);
    }
}
