package com.smartdock.assistant.service;

import com.smartdock.assistant.controller.AssistantSubagentController;
import com.smartdock.assistant.domain.bo.AssistantSubagentDefBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentOverrideBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentToggleBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.annotations.Insert;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 旧子智能体写接口的专家守卫（专家模式一期）：
 * requireDef 对 publish_status 非 NULL 的行按「子智能体不存在」404，覆盖 PUT / DELETE /defs/{id}、
 * /defs/{id}/toggle、/defs/{id}/override；POST /defs 新建行 publish_status 保持 NULL。
 */
@Tag("local")
class AssistantSubagentDefExpertGuardTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long EXPERT_ID = 50L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AssistantSubagentDefService svc = new AssistantSubagentDefService(defMapper, aiConfigMapper);

    private static AssistantSubagentDef expertRow(String publishStatus, String builtin) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("contract-review");
        d.setName("合同审阅");
        d.setColor("#2f5fd0");
        d.setDescription("专家描述");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\"]");
        d.setSystemPrompt("专家人设");
        d.setInjectConventions("0");
        d.setEnabled("disabled".equals(publishStatus) ? "0" : "1");
        d.setBuiltin(builtin);
        d.setSort(0);
        d.setDelFlag("0");
        d.setPublishStatus(publishStatus);
        d.setOwnerId(0L);
        d.setSourceKind("builtin".equals(builtin) ? "builtin" : "manual");
        d.setVersion(1);
        d.setLockVersion(0);
        return d;
    }

    private static AssistantSubagentDefBo updateBo() {
        return new AssistantSubagentDefBo(null, "改个名字", null, null, null, null, null, null, null, null, false);
    }

    private static void assertNotExist(Throwable t) {
        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).isEqualTo(404);
        assertThat(e.getMessage()).isEqualTo("子智能体不存在");
    }

    @Test
    void 专家行打旧写接口一律按子智能体不存在404_不触达旧写SQL() {
        for (String status : new String[] {"draft", "pending", "shared", "rejected", "disabled",
            "", "  ", "unknown"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(expertRow(status, "1"));

            assertThatThrownBy(() -> svc.update(TENANT, USER, EXPERT_ID, updateBo()))
                .as("PUT /defs/{id} status=%s", status).satisfies(AssistantSubagentDefExpertGuardTest::assertNotExist);
            assertThatThrownBy(() -> svc.toggle(TENANT, USER, EXPERT_ID, new AssistantSubagentToggleBo(false)))
                .as("POST /defs/{id}/toggle status=%s", status)
                .satisfies(AssistantSubagentDefExpertGuardTest::assertNotExist);
            assertThatThrownBy(() -> svc.override(TENANT, USER, EXPERT_ID, new AssistantSubagentOverrideBo(null, null)))
                .as("PUT /defs/{id}/override status=%s", status)
                .satisfies(AssistantSubagentDefExpertGuardTest::assertNotExist);
            assertThatThrownBy(() -> svc.delete(TENANT, USER, EXPERT_ID))
                .as("DELETE /defs/{id} status=%s", status)
                .satisfies(AssistantSubagentDefExpertGuardTest::assertNotExist);
        }
        verify(defMapper, never()).updateDef(any());
        verify(defMapper, never()).updateEnabled(any(), any(), any(), any());
        verify(defMapper, never()).updateOverride(any(), any(), any(), any(), any());
        verify(defMapper, never()).softDelete(any(), any(), any());
    }

    @Test
    void 纯派活行仍走旧写路径_守卫不误伤() {
        AssistantSubagentDef plain = expertRow(null, "0");
        plain.setSlug("weekly");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(plain);
        when(defMapper.updateEnabled(TENANT, EXPERT_ID, "0", USER)).thenReturn(1);

        svc.toggle(TENANT, USER, EXPERT_ID, new AssistantSubagentToggleBo(false));

        verify(defMapper).updateEnabled(TENANT, EXPERT_ID, "0", USER);
    }

    @Test
    void POST_defs新建行publishStatus为NULL_且insertDef不写publish_status列() throws Exception {
        when(defMapper.selectBySlug(TENANT, "weekly")).thenReturn(null);
        when(defMapper.insertDef(any())).thenReturn(1);

        svc.create(TENANT, USER, new AssistantSubagentDefBo("weekly", "周报助手", "#2f5fd0", null, null,
            "说明", "all", null, "提示词正文", false, true));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertDef(cap.capture());
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getPublishStatus()).isNull();
        assertThat(d.getOwnerId()).isNull();
        assertThat(d.getSourceKind()).isNull();
        assertThat(d.getLockVersion()).isNull();
        assertThat(d.getPublishedSnapshot()).isNull();

        Insert insert = AssistantSubagentDefMapper.class
            .getMethod("insertDef", AssistantSubagentDef.class).getAnnotation(Insert.class);
        assertThat(String.join(" ", insert.value())).doesNotContain("publish_status");
    }

    // ---- 2026-12-22 补：分布态边界 / 无 GET /defs/{id} 入口 / 列表过滤 ----

    @Test
    void 旧读路径没有按id直读的GET_defs入口_防止绕过发布态过滤() {
        boolean hasGetById = Arrays.stream(AssistantSubagentController.class.getDeclaredMethods())
            .map(m -> m.getAnnotation(GetMapping.class))
            .filter(Objects::nonNull)
            .flatMap(g -> Arrays.stream(g.value()))
            .anyMatch(v -> v.matches("/defs/\\{id\\}.*"));

        assertThat(hasGetById).isFalse();
    }

    @Test
    void 列表只回publish_status为null的纯派活行_空白与未知发布态同样过滤() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(expertRow("shared", "1"));
        AssistantSubagentDef plain = expertRow(null, "0");
        plain.setSlug("weekly");
        plain.setName("周报助手");
        AssistantSubagentDef blank = expertRow("  ", "0");
        blank.setSlug("blank-expert");
        AssistantSubagentDef unknown = expertRow("weird", "0");
        unknown.setSlug("weird-expert");
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(plain, blank, unknown));

        var out = svc.list(TENANT, true);

        assertThat(out.custom()).extracting(v -> v.slug()).containsExactly("weekly");
        assertThat(out.builtin()).isEmpty();
    }
}
