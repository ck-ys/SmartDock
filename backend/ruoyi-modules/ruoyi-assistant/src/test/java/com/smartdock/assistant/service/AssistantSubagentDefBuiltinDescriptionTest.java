package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 内置子智能体默认说明文案纯单测（2026-12-31，Q4 错字订正）：
 * 新租户补种内置「通用执行」时写入的说明是新文案，不得再出现「通用点子智能体」；
 * 「只读探索」的说明保持原样作为回归锚点。
 */
@Tag("local")
class AssistantSubagentDefBuiltinDescriptionTest {

    private static final String TENANT = "t-new";
    private static final String GENERAL_DESC = "通用执行子智能体：按父会话工具与权限完成交给你的任务";
    private static final String EXPLORE_DESC = "只读探索子智能体：检索与阅读会话文件，不写不改";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);

    private List<AssistantSubagentDef> captureInsertedBuiltins() {
        when(defMapper.selectBySlug(eq(TENANT), any())).thenReturn(null);
        new AssistantSubagentDefService(defMapper, aiConfigMapper).ensureBuiltins(TENANT);
        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, times(2)).insertBuiltinIfAbsent(cap.capture());
        return cap.getAllValues();
    }

    @Test
    void 新租户补种内置_通用执行默认说明为新文案() {
        AssistantSubagentDef general = captureInsertedBuiltins().stream()
            .filter(d -> AssistantSubagentDefService.BUILTIN_GENERAL_PURPOSE.equals(d.getSlug()))
            .findFirst()
            .orElseThrow();

        assertThat(general.getDescription()).isEqualTo(GENERAL_DESC);
        assertThat(general.getDescription()).doesNotContain("点子");
    }

    @Test
    void 新租户补种内置_只读探索默认说明保持不变() {
        AssistantSubagentDef explore = captureInsertedBuiltins().stream()
            .filter(d -> AssistantSubagentDefService.BUILTIN_EXPLORE.equals(d.getSlug()))
            .findFirst()
            .orElseThrow();

        assertThat(explore.getDescription()).isEqualTo(EXPLORE_DESC);
    }
}
