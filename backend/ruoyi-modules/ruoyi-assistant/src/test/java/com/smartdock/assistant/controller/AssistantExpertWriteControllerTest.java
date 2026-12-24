package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantExpertBatchToggleBo;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.bo.AssistantExpertToggleBo;
import com.smartdock.assistant.domain.vo.AssistantExpertBatchToggleVo;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.domain.vo.AssistantExpertReviewVo;
import com.smartdock.assistant.service.AssistantExpertBatchService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantExpertWriteService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家独立接口控制器契约（专家模式一期）：路径 / HTTP 方法 / 权限注解，
 * 成员调写接口 403（注解要求 subagent:edit）、审核接口无 expert:review 403，以及服务委托透传。
 */
@Tag("local")
class AssistantExpertWriteControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long ID = 88L;

    private final AssistantExpertService expertService = mock(AssistantExpertService.class);
    private final AssistantExpertWriteService writeService = mock(AssistantExpertWriteService.class);
    private final AssistantExpertBatchService batchService = mock(AssistantExpertBatchService.class);
    private final PlatformAdminResolver adminResolver = mock(PlatformAdminResolver.class);

    private AssistantExpertController ctrl(boolean canEdit, boolean canReview) {
        return ctrl(canEdit, canReview, canEdit || canReview);
    }

    private AssistantExpertController ctrl(boolean canEdit, boolean canReview, boolean canViewAll) {
        return new AssistantExpertController(expertService, writeService, batchService, adminResolver) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }

            @Override
            protected boolean canEdit(Long userId) {
                return canEdit;
            }

            @Override
            protected boolean canReview(Long userId) {
                return canReview;
            }

            @Override
            protected boolean canViewAll(Long userId) {
                return canViewAll;
            }
        };
    }

    private static void assertPerm(String method, Class<?>... params) throws Exception {
        var m = AssistantExpertController.class.getMethod(method, params);
        assertThat(m.getAnnotation(SaCheckPermission.class).value()).containsExactly(
            "smartdock:assistant:subagent:edit");
    }

    @Test
    void 注解契约_路径方法权限逐项钉死() throws Exception {
        var detail = AssistantExpertController.class.getMethod("detail", Long.class);
        assertThat(detail.getAnnotation(GetMapping.class).value()).containsExactly("/{id}");
        assertThat(detail.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        var reviews = AssistantExpertController.class.getMethod("reviews", Long.class);
        assertThat(reviews.getAnnotation(GetMapping.class).value()).containsExactly("/{id}/reviews");
        assertThat(reviews.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        var create = AssistantExpertController.class.getMethod("create", AssistantExpertBo.class);
        assertThat(create.getAnnotation(PostMapping.class).value()).isEmpty();
        assertThat(create.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:subagent:edit");

        var update = AssistantExpertController.class.getMethod("update", Long.class, JsonNode.class);
        assertThat(update.getAnnotation(PutMapping.class).value()).containsExactly("/{id}");
        assertThat(update.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:subagent:edit");

        var submit = AssistantExpertController.class.getMethod("submit", Long.class);
        assertThat(submit.getAnnotation(PostMapping.class).value()).containsExactly("/{id}/submit");
        var withdraw = AssistantExpertController.class.getMethod("withdraw", Long.class);
        assertThat(withdraw.getAnnotation(PostMapping.class).value()).containsExactly("/{id}/withdraw");
        var toggle = AssistantExpertController.class.getMethod("toggle", Long.class,
            AssistantExpertToggleBo.class);
        assertThat(toggle.getAnnotation(PostMapping.class).value()).containsExactly("/{id}/toggle");
        var batch = AssistantExpertController.class.getMethod("batchToggle", AssistantExpertBatchToggleBo.class);
        assertThat(batch.getAnnotation(PostMapping.class).value()).containsExactly("/batch-toggle");
        var del = AssistantExpertController.class.getMethod("delete", Long.class);
        assertThat(del.getAnnotation(DeleteMapping.class).value()).containsExactly("/{id}");

        assertPerm("create", AssistantExpertBo.class);
        assertPerm("update", Long.class, JsonNode.class);
        assertPerm("submit", Long.class);
        assertPerm("withdraw", Long.class);
        assertPerm("toggle", Long.class, AssistantExpertToggleBo.class);
        assertPerm("batchToggle", AssistantExpertBatchToggleBo.class);
        assertPerm("delete", Long.class);

        // 审核接口权限必须是 expert:review（没有该权限的成员调用 403）
        var review = AssistantExpertController.class.getMethod("review", Long.class, AssistantExpertReviewBo.class);
        assertThat(review.getAnnotation(PostMapping.class).value()).containsExactly("/{id}/review");
        assertThat(review.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:expert:review");
    }

    @Test
    void 委托服务_读详情与审核记录透传canEdit与canReview() {
        AssistantExpertDetailVo detail = mock(AssistantExpertDetailVo.class);
        when(expertService.detail(TENANT, USER, true, true, ID)).thenReturn(detail);
        R<AssistantExpertDetailVo> r = ctrl(true, false).detail(ID);
        assertThat(r.getData()).isSameAs(detail);
        verify(expertService).detail(TENANT, USER, true, true, ID);

        List<AssistantExpertReviewVo> rows = List.of();
        when(expertService.listReviews(TENANT, USER, true, ID)).thenReturn(rows);
        R<List<AssistantExpertReviewVo>> rv = ctrl(false, true).reviews(ID);
        assertThat(rv.getData()).isSameAs(rows);
        verify(expertService).listReviews(TENANT, USER, true, ID);
    }

    @Test
    void 只读管理员_详情透传canEdit为false且canViewAll为true() {
        AssistantExpertDetailVo detail = mock(AssistantExpertDetailVo.class);
        when(expertService.detail(TENANT, USER, false, true, ID)).thenReturn(detail);

        R<AssistantExpertDetailVo> r = ctrl(false, false, true).detail(ID);

        assertThat(r.getData()).isSameAs(detail);
        verify(expertService).detail(TENANT, USER, false, true, ID);
    }

    @Test
    void 委托服务_写接口全部透传租户用户与canEdit() throws Exception {
        AssistantExpertBo bo = new AssistantExpertBo("名字", null, null, null, null, "人设", null, null,
            "all", null, null, null, null, null);
        AssistantExpertDetailVo vo = mock(AssistantExpertDetailVo.class);
        when(writeService.create(TENANT, USER, true, bo)).thenReturn(vo);
        assertThat(ctrl(true, false).create(bo).getData()).isSameAs(vo);
        verify(writeService).create(TENANT, USER, true, bo);

        JsonNode body = new ObjectMapper().valueToTree(bo);
        when(writeService.updateFromJson(TENANT, USER, true, ID, body)).thenReturn(vo);
        assertThat(ctrl(true, false).update(ID, body).getData()).isSameAs(vo);
        verify(writeService).updateFromJson(TENANT, USER, true, ID, body);

        // 旧版请求体缺失 icon / kbBinding 键：原样交给服务层，由服务层判存在标记
        JsonNode legacyBody = new ObjectMapper().readTree("{\"name\":\"名字\",\"systemPrompt\":\"人设\","
            + "\"toolsMode\":\"all\",\"lockVersion\":3}");
        when(writeService.updateFromJson(TENANT, USER, true, ID, legacyBody)).thenReturn(vo);
        assertThat(ctrl(true, false).update(ID, legacyBody).getData()).isSameAs(vo);
        verify(writeService).updateFromJson(TENANT, USER, true, ID, legacyBody);

        when(writeService.submit(TENANT, USER, true, ID)).thenReturn(vo);
        assertThat(ctrl(true, false).submit(ID).getData()).isSameAs(vo);
        verify(writeService).submit(TENANT, USER, true, ID);

        when(writeService.withdraw(TENANT, USER, true, ID)).thenReturn(vo);
        assertThat(ctrl(true, false).withdraw(ID).getData()).isSameAs(vo);
        verify(writeService).withdraw(TENANT, USER, true, ID);

        when(writeService.toggle(TENANT, USER, true, ID, false)).thenReturn(vo);
        assertThat(ctrl(true, false).toggle(ID, new AssistantExpertToggleBo(false)).getData()).isSameAs(vo);
        verify(writeService).toggle(TENANT, USER, true, ID, false);

        AssistantExpertReviewBo reviewBo = new AssistantExpertReviewBo("approve", null, 3);
        when(writeService.review(TENANT, USER, false, ID, reviewBo)).thenReturn(vo);
        assertThat(ctrl(false, true).review(ID, reviewBo).getData()).isSameAs(vo);
        verify(writeService).review(TENANT, USER, false, ID, reviewBo);

        AssistantExpertBatchToggleBo batchBo = new AssistantExpertBatchToggleBo(List.of(1L), true);
        AssistantExpertBatchToggleVo batchVo = new AssistantExpertBatchToggleVo(List.of("1"), List.of());
        when(batchService.batchToggle(TENANT, USER, true, batchBo)).thenReturn(batchVo);
        assertThat(ctrl(true, false).batchToggle(batchBo).getData()).isSameAs(batchVo);
        verify(batchService).batchToggle(TENANT, USER, true, batchBo);

        ctrl(true, false).delete(ID);
        verify(writeService).delete(TENANT, USER, true, ID);
    }

    @Test
    void 审核权限判定_平台管理员为真_否则无SaToken上下文按无权处理() {
        when(adminResolver.isPlatformAdmin(USER)).thenReturn(true);
        AssistantExpertController admin = new AssistantExpertController(expertService, writeService,
            batchService, adminResolver);
        assertThat(admin.canReview(USER)).isTrue();
        assertThat(admin.canEdit(USER)).isTrue();
        assertThat(admin.canViewAll(USER)).isTrue();

        when(adminResolver.isPlatformAdmin(USER)).thenReturn(false);
        assertThat(admin.canReview(USER)).isFalse();
        assertThat(admin.canEdit(USER)).isFalse();
        assertThat(admin.canViewAll(USER)).isFalse();
        assertThat(admin.canReview(null)).isFalse();
        assertThat(admin.canEdit(null)).isFalse();
        assertThat(admin.canViewAll(null)).isFalse();
    }

    @Test
    void canViewAll_审核权为真即可见全部_与编辑权无关() {
        // 真实 canViewAll：canEdit=false、canReview=true → 可见全部（不再覆写 canViewAll 自证）
        AssistantExpertController reviewerOnly = new AssistantExpertController(expertService, writeService,
            batchService, adminResolver) {
            @Override
            protected boolean canEdit(Long userId) {
                return false;
            }

            @Override
            protected boolean canReview(Long userId) {
                return true;
            }
        };
        assertThat(reviewerOnly.canViewAll(USER)).isTrue();
    }

    @Test
    void canViewAll_只读管理员按config权限串放行_权限串与判定异常处理() {
        AssistantExpertController readOnlyAdmin = new AssistantExpertController(expertService, writeService,
            batchService, adminResolver) {
            @Override
            protected boolean canEdit(Long userId) {
                return false;
            }

            @Override
            protected boolean canReview(Long userId) {
                return false;
            }
        };
        // 无 SaToken 上下文时 assistant:config 权限判定按异常吞掉为 false
        assertThat(readOnlyAdmin.canViewAll(USER)).isFalse();
        assertThat(readOnlyAdmin.canViewAll(null)).isFalse();

        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:config")).thenReturn(true);
            assertThat(readOnlyAdmin.canViewAll(USER)).isTrue();
        }
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:expert:review")).thenReturn(true);
            AssistantExpertController reviewer = new AssistantExpertController(expertService, writeService,
                batchService, adminResolver);
            assertThat(reviewer.canViewAll(USER)).isTrue();
        }
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(() -> StpUtil.hasPermission("smartdock:assistant:subagent:edit")).thenReturn(true);
            AssistantExpertController editor = new AssistantExpertController(expertService, writeService,
                batchService, adminResolver);
            assertThat(editor.canViewAll(USER)).isTrue();
        }
    }

    @Test
    void 空请求体toggle与batch不炸() {
        when(writeService.toggle(eq(TENANT), eq(USER), eq(true), eq(ID), eq(null))).thenReturn(null);
        ctrl(true, false).toggle(ID, null);
        verify(writeService).toggle(TENANT, USER, true, ID, null);

        AssistantExpertBatchToggleBo batchBo = new AssistantExpertBatchToggleBo(List.of(), false);
        when(batchService.batchToggle(eq(TENANT), eq(USER), eq(true), any())).thenReturn(
            new AssistantExpertBatchToggleVo(List.of(), List.of()));
        assertThat(ctrl(true, false).batchToggle(batchBo).getData().ok()).isEmpty();
    }
}
