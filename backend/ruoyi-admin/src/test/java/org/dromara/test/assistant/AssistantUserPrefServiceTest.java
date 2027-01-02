package org.dromara.test.assistant;

import org.apache.ibatis.annotations.Update;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.smartdock.assistant.domain.bo.AssistantUserPrefBo;
import com.smartdock.assistant.domain.model.AssistantUserPref;
import com.smartdock.assistant.domain.vo.AssistantUserPrefVo;
import com.smartdock.assistant.mapper.AssistantUserPrefMapper;
import com.smartdock.assistant.service.AssistantUserPrefService;

import java.lang.reflect.Method;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 批C Q8（2026-11-15）：常规偏好纯函数口径；2027-01-02 Q3-1 补 writeMode 写入模式。
 *
 * <p>覆盖三件事：①缺值落默认（与前端 DEFAULTS 对齐）；②'1'/'0' 与布尔的互转；
 * ③枚举外的值必须拒绝——静默改默认会让用户以为保存成功了。
 * 另覆盖 writeMode：省略走原全量覆盖；patch 只带传入的非 null 字段（其余列交给 SQL 保留原值）；
 * initial 只在缺行时插入（冲突 DO NOTHING）；未知模式直接拒绝。</p>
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

    @Test
    void writeModeOmittedKeepsLegacyFullUpsert() {
        // 旧客户端不传 writeMode：仍走原全量覆盖，字段缺省落默认值
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo legacy = new AssistantUserPrefBo();
        legacy.setSendKey("ctrl-enter");
        svc.save("t1", 7L, legacy);
        verify(mapper).upsertOwn(anyLong(), eq("t1"), eq(7L), eq("ctrl-enter"), eq("1"), eq("0"), eq("1"),
            eq("system"), eq("standard"), eq("1"), isNull(), any(Date.class));
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void patchOnlyUpdatesProvidedFieldsSoOtherDevicePrefsStayUnchanged() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo patch = new AssistantUserPrefBo();
        patch.setWriteMode("patch");
        patch.setSendKey("ctrl-enter");
        svc.save("t1", 7L, patch);
        // 其余列传 null（SQL 用 COALESCE 保留库中原值）：另一台设备已改的偏好不会被默认值盖掉
        verify(mapper).patchOwn(anyLong(), eq("t1"), eq(7L), eq("ctrl-enter"), isNull(), isNull(), isNull(),
            isNull(), isNull(), isNull(), isNull(), any(Date.class));
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void patchChangingOtherPrefDoesNotCarrySendKey() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo patch = new AssistantUserPrefBo();
        patch.setWriteMode("patch");
        patch.setToolsOpen(false);
        patch.setAutoRetry(false);
        patch.setAskAutoContinue(false);
        patch.setAnswerSize("large");
        svc.save("t1", 7L, patch);
        // 未传的 sendKey / streamOutput / motion / answerPreference 传 null，不把发送键带回写
        verify(mapper).patchOwn(anyLong(), eq("t1"), eq(7L), isNull(), isNull(), eq("0"), eq("0"),
            isNull(), eq("large"), eq("0"), isNull(), any(Date.class));
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void patchExplicitEmptyStringClearsAnswerPreferenceAndNullKeepsIt() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo clear = new AssistantUserPrefBo();
        clear.setWriteMode("patch");
        clear.setAnswerPreference("   ");
        svc.save("t1", 7L, clear);
        // 显式空串（空白规整成空串）才清空；null 留给 SQL 保留原值
        verify(mapper).patchOwn(anyLong(), eq("t1"), eq(7L), isNull(), isNull(), isNull(), isNull(),
            isNull(), isNull(), isNull(), eq(""), any(Date.class));

        AssistantUserPrefBo keep = new AssistantUserPrefBo();
        keep.setWriteMode("patch");
        keep.setMotion("reduced");
        svc.save("t1", 7L, keep);
        verify(mapper).patchOwn(anyLong(), eq("t1"), eq(7L), isNull(), isNull(), isNull(), isNull(),
            eq("reduced"), isNull(), isNull(), isNull(), any(Date.class));
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void initialModeInsertsOnlyAndLeavesExistingRowOnConflict() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo initial = new AssistantUserPrefBo();
        initial.setWriteMode("initial");
        initial.setAnswerPreference("　分点回答  ");
        svc.save("t1", 7L, initial);
        // 未传项按原默认补齐；冲突时 SQL 走 DO NOTHING，不覆盖另一台设备已保存的行
        verify(mapper).insertInitialOwn(anyLong(), eq("t1"), eq(7L), eq("enter"), eq("1"), eq("0"), eq("1"),
            eq("system"), eq("standard"), eq("1"), eq("分点回答"), any(Date.class));
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void writeModeUnknownIsRejectedBeforeAnyWrite() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        for (String mode : List.of("merge", "PATCH", "", "initial ")) {
            AssistantUserPrefBo bo = new AssistantUserPrefBo();
            bo.setWriteMode(mode);
            ServiceException ex = assertThrows(ServiceException.class, () -> svc.save("t1", 7L, bo));
            assertTrue(ex.getMessage().contains("写入模式"), "非法模式 " + mode + " 的报错：" + ex.getMessage());
        }
        AssistantUserPrefBo longMode = new AssistantUserPrefBo();
        longMode.setWriteMode("x".repeat(80));
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.save("t1", 7L, longMode));
        assertTrue(ex.getMessage().contains("…"), "非法长值回显前要截断");
        verifyNoInteractions(mapper);
    }

    @Test
    void patchStillValidatesProvidedEnumValues() {
        AssistantUserPrefMapper mapper = mock(AssistantUserPrefMapper.class);
        AssistantUserPrefService svc = new AssistantUserPrefService(mapper);
        AssistantUserPrefBo bo = new AssistantUserPrefBo();
        bo.setWriteMode("patch");
        bo.setMotion("warp");
        ServiceException ex = assertThrows(ServiceException.class, () -> svc.save("t1", 7L, bo));
        assertTrue(ex.getMessage().contains("动效强度"));
        verifyNoInteractions(mapper);
    }

    @Test
    void writeModeSqlIsSingleAtomicStatementWithConflictSemantics() throws Exception {
        String patch = sql(AssistantUserPrefMapper.class, "patchOwn",
            Long.class, String.class, Long.class, String.class, String.class, String.class, String.class,
            String.class, String.class, String.class, String.class, Date.class);
        // 缺行插入按原默认补齐（首次行）；冲突更新每列只在传入非 null 时改，其余保留库中原值
        assertTrue(patch.contains("ON CONFLICT (tenant_id, user_id) DO UPDATE"));
        assertTrue(patch.contains("COALESCE(#{sendKey,jdbcType=VARCHAR}, 'enter')"));
        assertTrue(patch.contains("COALESCE(#{streamOutput,jdbcType=VARCHAR}, '1')"));
        assertTrue(patch.contains("COALESCE(#{toolsOpen,jdbcType=VARCHAR}, '0')"));
        assertTrue(patch.contains("COALESCE(#{autoRetry,jdbcType=VARCHAR}, '1')"));
        assertTrue(patch.contains("COALESCE(#{motion,jdbcType=VARCHAR}, 'system')"));
        assertTrue(patch.contains("COALESCE(#{answerSize,jdbcType=VARCHAR}, 'standard')"));
        assertTrue(patch.contains("COALESCE(#{askAutoContinue,jdbcType=VARCHAR}, '1')"));
        assertTrue(patch.contains("COALESCE(#{answerPreference,jdbcType=VARCHAR}, '')"));
        assertTrue(patch.contains("send_key=COALESCE(#{sendKey,jdbcType=VARCHAR}, assistant_user_pref.send_key)"));
        assertTrue(patch.contains(
            "stream_output=COALESCE(#{streamOutput,jdbcType=VARCHAR}, assistant_user_pref.stream_output::text)"));
        assertTrue(patch.contains(
            "tools_open=COALESCE(#{toolsOpen,jdbcType=VARCHAR}, assistant_user_pref.tools_open::text)"));
        assertTrue(patch.contains(
            "auto_retry=COALESCE(#{autoRetry,jdbcType=VARCHAR}, assistant_user_pref.auto_retry::text)"));
        assertTrue(patch.contains("motion=COALESCE(#{motion,jdbcType=VARCHAR}, assistant_user_pref.motion)"));
        assertTrue(patch.contains(
            "answer_size=COALESCE(#{answerSize,jdbcType=VARCHAR}, assistant_user_pref.answer_size)"));
        assertTrue(patch.contains(
            "ask_auto_continue=COALESCE(#{askAutoContinue,jdbcType=VARCHAR}, assistant_user_pref.ask_auto_continue::text)"));
        assertTrue(patch.contains(
            "answer_preference=COALESCE(#{answerPreference,jdbcType=VARCHAR}, assistant_user_pref.answer_preference)"));

        String initial = sql(AssistantUserPrefMapper.class, "insertInitialOwn",
            Long.class, String.class, Long.class, String.class, String.class, String.class, String.class,
            String.class, String.class, String.class, String.class, Date.class);
        // 首次拉取回填撞上另一设备已写的行时 DO NOTHING：旧默认值不许覆盖
        assertTrue(initial.contains("ON CONFLICT (tenant_id, user_id) DO NOTHING"));
        assertTrue(initial.contains("COALESCE(#{answerPreference,jdbcType=VARCHAR}, '')"));
        assertFalse(initial.contains("DO UPDATE"));
    }

    private static String sql(Class<?> mapper, String methodName, Class<?>... params) throws Exception {
        Method method = mapper.getDeclaredMethod(methodName, params);
        Update update = method.getAnnotation(Update.class);
        assertNotNull(update, "缺少 @Update: " + methodName);
        return String.join(" ", update.value());
    }
}
