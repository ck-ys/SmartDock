package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantSkillAdminService;
import com.smartdock.assistant.service.AssistantSkillLibraryService;
import com.smartdock.assistant.service.AssistantSkillUsageService;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 技能摘要字段接口透出（2026-12-27）：成员目录 / 成员详情 / 管理详情三个接口都带 summary，
 * 空值给空串，文档技能在缺少显式摘要时回落目录中文摘要。
 */
@Tag("local")
class AssistantSkillSummaryApiTest {

    private static final String T1 = "t1";

    private static AssistantConfigService.EffectiveConfig config() {
        return new AssistantConfigService.EffectiveConfig(
            false, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "", Map.of(), null);
    }

    private static LoginUser loginUser() {
        LoginUser u = new LoginUser();
        u.setUserId(7L);
        u.setTenantId(T1);
        u.setMenuPermission(Set.of());
        return u;
    }

    @Test
    void 成员详情返回summary_显式摘要优先_文档技能缺省回落目录摘要_普通技能给空串() {
        AssistantConfigService configService = mock(AssistantConfigService.class);
        AssistantSkillVisibilityService visibility = mock(AssistantSkillVisibilityService.class);
        when(configService.effective(T1)).thenReturn(config());
        when(visibility.visible(anyString(), anyInt(), anyInt(), any())).thenReturn(true);
        AssistantSkillViewerController viewer = new AssistantSkillViewerController(configService, visibility);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser());
            assets.when(SkillAssets::catalogSkills).thenReturn(List.of(
                new SkillAssets.CatalogSkill("weekly-report", "写周报", "说明", 0, "正文",
                    "core", true, "", null, "把一周进展整理成稿"),
                new SkillAssets.CatalogSkill("xlsx", "表格（Excel）", "说明", 0, "正文",
                    "core", true, ""),
                new SkillAssets.CatalogSkill("create-mission", "创建任务", "说明", 0, "正文",
                    "core", true, "", null, "")));

            Map<String, Object> weekly = viewer.detail("weekly-report").getData();
            assertThat(weekly.get("summary")).isEqualTo("把一周进展整理成稿");
            assertThat(weekly.get("desc")).isEqualTo("说明");

            Map<String, Object> xlsx = viewer.detail("xlsx").getData();
            assertThat(xlsx.get("summary")).isEqualTo(DocumentSkillCatalog.summaryOf("xlsx"));

            Map<String, Object> mission = viewer.detail("create-mission").getData();
            assertThat(mission.get("summary")).isEqualTo("");
        }
    }

    @Test
    void 管理详情返回summary() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, mock(AssistantSkillUsageService.class), mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        when(mapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of(
                new SkillAssets.LoadedSkill("brainstorming", "头脑风暴", "说明", 0, "正文",
                    null, "通用技能摘要"),
                new SkillAssets.LoadedSkill("custom-skill", "自定义技能", "说明", 0, "正文")));

            Map<String, Object> row = admin.detail("brainstorming").getData();
            assertThat(row.get("summary")).isEqualTo("通用技能摘要");
            assertThat(row.get("description")).isEqualTo("说明");

            Map<String, Object> custom = admin.detail("custom-skill").getData();
            assertThat(custom.get("summary")).isEqualTo("");
        }
    }

    @Test
    void 管理详情_停用行也回落文档技能目录摘要() {
        AssistantSkillMapper mapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminController admin = new AssistantSkillAdminController(
            mapper, mock(AssistantSkillUsageService.class), mock(AssistantSkillAdminService.class),
            mock(AssistantSkillLibraryService.class));
        AssistantSkill disabled = new AssistantSkill();
        disabled.setTenantId(T1);
        disabled.setSkillId("xlsx");
        disabled.setDisplayName("表格（Excel）");
        disabled.setDescription("English description");
        disabled.setBody("正文");
        disabled.setMinRole("member");
        disabled.setDisabled(1);
        when(mapper.selectOne(any())).thenReturn(null);
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<SkillAssets> assets = Mockito.mockStatic(SkillAssets.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(T1);
            assets.when(() -> SkillAssets.skillsForCatalog(T1)).thenReturn(List.of());
            when(mapper.selectAllForTenant(T1)).thenReturn(List.of(disabled));

            R<Map<String, Object>> res = admin.detail("xlsx");
            assertThat(res.getData().get("summary")).isEqualTo(DocumentSkillCatalog.summaryOf("xlsx"));
        }
    }
}
