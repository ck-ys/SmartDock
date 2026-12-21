package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import com.smartdock.mapper.AiConfigMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子智能体运行期目录纯单测（WP-A 审查回修 P1）：派活前先按显式 tenantId 补齐内置定义，
 * 不依赖设置页是否打开过、也不依赖请求线程登录态（异步派活线程没有 Sa-Token 上下文）。
 */
@Tag("local")
class JdbcSubagentDefCatalogTest {

    private static final String TENANT = "t1";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantSubagentDefService defService = mock(AssistantSubagentDefService.class);

    private static AssistantSubagentDef row(String slug, String builtin, String enabled, String delFlag) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId((long) Math.abs(slug.hashCode()));
        d.setTenantId(TENANT);
        d.setSlug(slug);
        d.setName(slug);
        d.setColor("#2f5fd0");
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setSystemPrompt("提示");
        d.setInjectConventions("0");
        d.setEnabled(enabled);
        d.setBuiltin(builtin);
        d.setDelFlag(delFlag);
        return d;
    }

    @Test
    void listEnabled_先补齐内置定义再查目录() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(
            row("general-purpose", "1", "1", "0"),
            row("explore", "1", "1", "0"),
            row("weekly", "0", "1", "0"),
            row("disabled", "0", "0", "0"),
            row("deleted", "0", "1", "1")));
        JdbcSubagentDefCatalog catalog = new JdbcSubagentDefCatalog(defMapper, defService);

        List<SubagentDefSnapshot> out = catalog.listEnabled(TENANT);

        InOrder order = inOrder(defService, defMapper);
        order.verify(defService).ensureBuiltins(TENANT);
        order.verify(defMapper).selectByTenant(TENANT);
        assertThat(out).extracting(SubagentDefSnapshot::slug)
            .containsExactly("general-purpose", "explore", "weekly");
        assertThat(out).extracting(SubagentDefSnapshot::builtin)
            .containsExactly(true, true, false);
    }

    @Test
    void listEnabled_空租户不补内置也不查库() {
        JdbcSubagentDefCatalog catalog = new JdbcSubagentDefCatalog(defMapper, defService);

        assertThat(catalog.listEnabled(null)).isEmpty();
        assertThat(catalog.listEnabled(" ")).isEmpty();
        verifyNoInteractions(defService, defMapper);
    }

    @Test
    void listEnabled_新租户无登录上下文也能补齐两个内置定义() {
        // 真实 service（mapper 假实现）：无 Spring/Sa-Token 上下文，只能靠显式 tenantId 补齐
        AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
        AssistantSubagentDefService realService = new AssistantSubagentDefService(defMapper, aiConfigMapper);
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of());
        JdbcSubagentDefCatalog catalog = new JdbcSubagentDefCatalog(defMapper, realService);

        assertThat(catalog.listEnabled(TENANT)).isEmpty();

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, times(2)).insertBuiltinIfAbsent(cap.capture());
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getSlug)
            .containsExactly("general-purpose", "explore");
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getTenantId)
            .containsOnly(TENANT);
        verify(defMapper, times(2)).selectBySlug(eq(TENANT), anyString());
        verifyNoInteractions(aiConfigMapper);
    }
}
