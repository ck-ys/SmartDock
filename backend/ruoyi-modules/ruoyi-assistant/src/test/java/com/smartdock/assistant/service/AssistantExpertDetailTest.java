package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.domain.vo.AssistantExpertReviewVo;
import com.smartdock.assistant.domain.vo.AssistantExpertVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家详情 / 列表归属字段 / 审核记录可见性（专家模式一期）：
 * 成员只见 shared 且私有字段一律 null，但能拿到 toolsMode / toolCount；
 * 作者与管理员见全量 + ownerId / ownerName / lockVersion / publishedAt / lastRejectReason；
 * 列表 ownerId / ownerName 只回给有编辑权者（一次 IN 批量取昵称）。
 */
@Tag("local")
class AssistantExpertDetailTest {

    private static final String TENANT = "t1";
    private static final String OTHER_TENANT = "t2";
    private static final Long MEMBER = 7L;
    private static final Long AUTHOR = 8L;
    private static final Long REVIEWER = 9L;
    private static final Long EXPERT_ID = 88L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final AssistantExpertService service = new AssistantExpertService(defMapper, reviewMapper);

    private static AssistantSubagentDef row(String status) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("weekly-report");
        d.setName("周报助手");
        d.setColor("#2f5fd0");
        d.setCategory("办公效率");
        d.setTags("[\"周报\",\"总结\"]");
        d.setQuickPrompts("[\"帮我写周报\"]");
        d.setDescription("把工作记录整理成周报");
        d.setPublishStatus(status);
        d.setSourceKind("manual");
        d.setBuiltin("0");
        d.setEnabled("disabled".equals(status) ? "0" : "1");
        d.setOwnerId(AUTHOR);
        d.setLockVersion(4);
        d.setVersion(2);
        d.setPublishedAt(LocalDateTime.of(2026, 12, 20, 9, 30));
        d.setPublishedSnapshot("{\"slug\":\"weekly-report\"}");
        d.setSnapshotSha256("sha");
        d.setSystemPrompt("完整人设正文");
        d.setModelConfigId(55L);
        d.setThinkTier("balanced");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\",\"grep_files\",\"list_files\"]");
        d.setInjectConventions("1");
        d.setDelFlag("0");
        return d;
    }

    private static void assertServiceError(Throwable t, int code, String message) {
        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).as("code of: %s", e.getMessage()).isEqualTo(code);
        if (message != null) {
            assertThat(e.getMessage()).isEqualTo(message);
        }
    }

    private static ServiceException catchService(Runnable r) {
        try {
            r.run();
        } catch (ServiceException e) {
            return e;
        }
        throw new AssertionError("预期抛出 ServiceException");
    }

    // ------------------------------------------------------------------
    // 详情 GET /{id}
    // ------------------------------------------------------------------

    @Test
    void 成员看shared详情_私有字段一律null_但能拿到toolsMode与toolCount() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("shared"));

        AssistantExpertDetailVo vo = service.detail(TENANT, MEMBER, false, EXPERT_ID);

        assertThat(vo.id()).isEqualTo(EXPERT_ID);
        assertThat(vo.slug()).isEqualTo("weekly-report");
        assertThat(vo.name()).isEqualTo("周报助手");
        assertThat(vo.color()).isEqualTo("#2f5fd0");
        assertThat(vo.category()).isEqualTo("办公效率");
        assertThat(vo.tags()).containsExactly("周报", "总结");
        assertThat(vo.quickPrompts()).containsExactly("帮我写周报");
        assertThat(vo.description()).isEqualTo("把工作记录整理成周报");
        assertThat(vo.publishStatus()).isEqualTo("shared");
        assertThat(vo.sourceKind()).isEqualTo("manual");
        assertThat(vo.builtin()).isFalse();
        assertThat(vo.enabled()).isTrue();
        assertThat(vo.canEdit()).isFalse();
        assertThat(vo.toolsMode()).isEqualTo("custom");
        assertThat(vo.toolCount()).isEqualTo(3);
        // 私有字段一律 null
        assertThat(vo.systemPrompt()).isNull();
        assertThat(vo.modelConfigId()).isNull();
        assertThat(vo.thinkTier()).isNull();
        assertThat(vo.allowedTools()).isNull();
        assertThat(vo.injectConventions()).isNull();
        // 审核 / 归属字段成员也拿不到
        assertThat(vo.ownerId()).isNull();
        assertThat(vo.ownerName()).isNull();
        assertThat(vo.lockVersion()).isNull();
        assertThat(vo.publishedAt()).isNull();
        assertThat(vo.lastRejectReason()).isNull();
        verify(defMapper, never()).selectUserNicknames(anyString(), any());
        verify(reviewMapper, never()).selectLastRejectReason(anyString(), any());
    }

    @Test
    void 成员看非shared详情一律按不存在404() {
        for (String status : new String[] {"draft", "pending", "rejected", "disabled", null}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row(status));
            ServiceException e = catchService(() -> service.detail(TENANT, MEMBER, false, EXPERT_ID));
            assertServiceError(e, 404, "专家不存在");
        }
        verify(defMapper, never()).selectUserNicknames(anyString(), any());
        verify(reviewMapper, never()).selectLastRejectReason(anyString(), any());
    }

    @Test
    void 详情_跨租户或已删除或不存在按404() {
        AssistantSubagentDef cross = row("shared");
        cross.setTenantId(OTHER_TENANT);
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(cross);
        AssistantSubagentDef deleted = row("shared");
        deleted.setDelFlag("1");
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(deleted);
        when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(null);
        for (long id = 1L; id <= 3L; id++) {
            long target = id;
            assertServiceError(catchService(() -> service.detail(TENANT, AUTHOR, true, target)), 404, "专家不存在");
        }
    }

    @Test
    void 作者看草稿详情_全量字段与归属审核字段() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("draft"));
        when(defMapper.selectUserNicknames(TENANT, List.of(AUTHOR)))
            .thenReturn(List.of(Map.of("userid", AUTHOR, "nickname", "张三")));
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn("人设不够清晰");

        AssistantExpertDetailVo vo = service.detail(TENANT, AUTHOR, false, EXPERT_ID);

        assertThat(vo.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(vo.modelConfigId()).isEqualTo(55L);
        assertThat(vo.thinkTier()).isEqualTo("balanced");
        assertThat(vo.allowedTools()).containsExactly("read_file", "grep_files", "list_files");
        assertThat(vo.injectConventions()).isTrue();
        assertThat(vo.toolsMode()).isEqualTo("custom");
        assertThat(vo.toolCount()).isEqualTo(3);
        assertThat(vo.ownerId()).isEqualTo(AUTHOR);
        assertThat(vo.ownerName()).isEqualTo("张三");
        assertThat(vo.lockVersion()).isEqualTo(4);
        assertThat(vo.publishedAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 9, 30));
        assertThat(vo.lastRejectReason()).isEqualTo("人设不够清晰");
        assertThat(vo.canEdit()).isFalse();
        verify(defMapper).selectUserNicknames(TENANT, List.of(AUTHOR));
        verify(reviewMapper).selectLastRejectReason(TENANT, EXPERT_ID);
    }

    @Test
    void 管理员看任意状态详情_全量_昵称批量查一次() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("pending"));
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of(
            Map.of("userid", AUTHOR, "nickname", "张三")));
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn(null);

        AssistantExpertDetailVo vo = service.detail(TENANT, MEMBER, true, EXPERT_ID);

        assertThat(vo.canEdit()).isTrue();
        assertThat(vo.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(vo.ownerId()).isEqualTo(AUTHOR);
        assertThat(vo.ownerName()).isEqualTo("张三");
        assertThat(vo.lockVersion()).isEqualTo(4);
        assertThat(vo.lastRejectReason()).isNull();
        verify(defMapper, times(1)).selectUserNicknames(eq(TENANT), any());
    }

    @Test
    void 详情_toolsMode与toolCount口径_all与readonly的toolCount为null_custom为白名单个数() {
        AssistantSubagentDef all = row("shared");
        all.setToolsMode("all");
        all.setAllowedTools("[\"read_file\"]");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(all);
        AssistantExpertDetailVo vAll = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(vAll.toolsMode()).isEqualTo("all");
        assertThat(vAll.toolCount()).isNull();

        AssistantSubagentDef readonly = row("shared");
        readonly.setToolsMode("readonly");
        readonly.setAllowedTools("[\"read_file\",\"grep_files\"]");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(readonly);
        AssistantExpertDetailVo vReadonly = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(vReadonly.toolsMode()).isEqualTo("readonly");
        assertThat(vReadonly.toolCount()).isNull();

        AssistantSubagentDef empty = row("shared");
        empty.setToolsMode("custom");
        empty.setAllowedTools("[]");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(empty);
        AssistantExpertDetailVo vEmpty = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(vEmpty.toolsMode()).isEqualTo("custom");
        assertThat(vEmpty.toolCount()).isZero();

        AssistantSubagentDef nullMode = row("shared");
        nullMode.setToolsMode(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(nullMode);
        AssistantExpertDetailVo vNull = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(vNull.toolsMode()).isEqualTo("all");
        assertThat(vNull.toolCount()).isNull();
    }

    // ------------------------------------------------------------------
    // 列表 ownerId / ownerName
    // ------------------------------------------------------------------

    private static AssistantSubagentDef listRow(Long id, String slug, String status, Long ownerId) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setSlug(slug);
        d.setName(slug);
        d.setColor("#2f5fd0");
        d.setDescription("");
        d.setCategory("办公效率");
        d.setTags("[]");
        d.setQuickPrompts("[]");
        d.setPublishStatus(status);
        d.setBuiltin("0");
        d.setSourceKind("manual");
        d.setEnabled("1");
        d.setOwnerId(ownerId);
        d.setDelFlag("0");
        return d;
    }

    @Test
    void 列表_成员没有ownerId与ownerName_也不查昵称() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(row("shared"));
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(
            listRow(1L, "a", "shared", AUTHOR), listRow(2L, "b", "shared", 0L)));

        List<AssistantExpertVo> items = service.listExperts(TENANT, false, null, null, null).items();

        assertThat(items).hasSize(2);
        assertThat(items).allSatisfy(v -> {
            assertThat(v.ownerId()).isNull();
            assertThat(v.ownerName()).isNull();
            assertThat(v.canEdit()).isFalse();
        });
        verify(defMapper, never()).selectUserNicknames(anyString(), any());
    }

    @Test
    void 列表_管理员有ownerId与ownerName_一次IN批量取昵称_跳过0与空() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(row("shared"));
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(
            listRow(1L, "a", "draft", AUTHOR),
            listRow(2L, "b", "shared", 10L),
            listRow(3L, "c", "shared", 0L),
            listRow(4L, "d", "shared", null),
            listRow(5L, "e", "shared", AUTHOR)));
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of(
            Map.of("userid", AUTHOR, "nickname", "张三"),
            Map.of("userid", 10L, "nickname", "李四")));

        List<AssistantExpertVo> items = service.listExperts(TENANT, true, null, null, null).items();

        assertThat(items).hasSize(5);
        Map<Long, AssistantExpertVo> byId = new java.util.HashMap<>();
        for (AssistantExpertVo v : items) {
            byId.put(v.id(), v);
        }
        assertThat(byId.get(1L).ownerId()).isEqualTo(AUTHOR);
        assertThat(byId.get(1L).ownerName()).isEqualTo("张三");
        assertThat(byId.get(2L).ownerId()).isEqualTo(10L);
        assertThat(byId.get(2L).ownerName()).isEqualTo("李四");
        assertThat(byId.get(3L).ownerId()).isEqualTo(0L);
        assertThat(byId.get(3L).ownerName()).isNull();
        assertThat(byId.get(4L).ownerId()).isNull();
        assertThat(byId.get(4L).ownerName()).isNull();
        assertThat(byId.get(5L).ownerName()).isEqualTo("张三");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> idsCap = ArgumentCaptor.forClass(Collection.class);
        verify(defMapper, times(1)).selectUserNicknames(eq(TENANT), idsCap.capture());
        assertThat(idsCap.getValue()).containsExactlyInAnyOrder(AUTHOR, 10L);
    }

    // ------------------------------------------------------------------
    // 审核记录 GET /{id}/reviews
    // ------------------------------------------------------------------

    private static AssistantExpertReview review(String action, String reason, Long operatorId, LocalDateTime time) {
        AssistantExpertReview r = new AssistantExpertReview();
        r.setId(System.nanoTime());
        r.setTenantId(TENANT);
        r.setExpertId(EXPERT_ID);
        r.setAction(action);
        r.setReason(reason);
        r.setOperatorId(operatorId);
        r.setCreateTime(time);
        return r;
    }

    @Test
    void 审核记录_审核人可看_按服务层返回顺序映射昵称_一次批量查询() {
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 20, 10, 0);
        LocalDateTime t2 = LocalDateTime.of(2026, 12, 20, 11, 0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("pending"));
        when(reviewMapper.selectByExpert(TENANT, EXPERT_ID)).thenReturn(List.of(
            review("reject", "太短", REVIEWER, t2),
            review("submit", null, AUTHOR, t1)));
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of(
            Map.of("userid", REVIEWER, "nickname", "王审"),
            Map.of("userid", AUTHOR, "nickname", "张三")));

        List<AssistantExpertReviewVo> out = service.listReviews(TENANT, REVIEWER, true, EXPERT_ID);

        assertThat(out).hasSize(2);
        assertThat(out.get(0).action()).isEqualTo("reject");
        assertThat(out.get(0).reason()).isEqualTo("太短");
        assertThat(out.get(0).operatorName()).isEqualTo("王审");
        assertThat(out.get(0).createTime()).isEqualTo(t2);
        assertThat(out.get(1).action()).isEqualTo("submit");
        assertThat(out.get(1).reason()).isNull();
        assertThat(out.get(1).operatorName()).isEqualTo("张三");
        verify(defMapper, times(1)).selectUserNicknames(eq(TENANT), any());
    }

    @Test
    void 审核记录_作者可看自己的草稿() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("draft"));
        when(reviewMapper.selectByExpert(TENANT, EXPERT_ID)).thenReturn(List.of(
            review("submit", null, AUTHOR, LocalDateTime.now())));

        List<AssistantExpertReviewVo> out = service.listReviews(TENANT, AUTHOR, false, EXPERT_ID);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).action()).isEqualTo("submit");
    }

    @Test
    void 审核记录_非作者非审核人看shared回403_看非shared回404() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("shared"));
        assertServiceError(catchService(() -> service.listReviews(TENANT, MEMBER, false, EXPERT_ID)), 403, "无权查看审核记录");

        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("pending"));
        assertServiceError(catchService(() -> service.listReviews(TENANT, MEMBER, false, EXPERT_ID)), 404, "专家不存在");

        verify(reviewMapper, never()).selectByExpert(anyString(), any());
    }

    @Test
    void 审核记录_跨租户或纯派活行按不存在404() {
        AssistantSubagentDef cross = row("shared");
        cross.setTenantId(OTHER_TENANT);
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(cross);
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row(null));
        for (long id = 1L; id <= 2L; id++) {
            long target = id;
            assertServiceError(catchService(() -> service.listReviews(TENANT, REVIEWER, true, target)),
                404, "专家不存在");
        }
        verify(reviewMapper, never()).selectByExpert(anyString(), any());
    }

    // ---- 2026-12-22 补：可见性四象限 / 参数边界 / toolsMode 归一化 / 审核人全量 ----

    @Test
    void 成员与作者看跨租户详情或审核记录一律按不存在404() {
        AssistantSubagentDef cross = row("shared");
        cross.setTenantId(OTHER_TENANT);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(cross);

        assertServiceError(catchService(() -> service.detail(TENANT, MEMBER, false, EXPERT_ID)),
            404, "专家不存在");
        assertServiceError(catchService(() -> service.detail(TENANT, AUTHOR, false, EXPERT_ID)),
            404, "专家不存在");
        assertServiceError(catchService(() -> service.listReviews(TENANT, MEMBER, false, EXPERT_ID)),
            404, "专家不存在");
        assertServiceError(catchService(() -> service.listReviews(TENANT, AUTHOR, false, EXPERT_ID)),
            404, "专家不存在");
        verify(reviewMapper, never()).selectByExpert(anyString(), any());
        verify(reviewMapper, never()).selectLastRejectReason(anyString(), any());
    }

    @Test
    void 详情与审核记录_租户缺失403_id为空400() {
        for (String t : new String[] {null, "", "  "}) {
            assertServiceError(catchService(() -> service.detail(t, MEMBER, false, EXPERT_ID)),
                403, "当前登录租户无效");
            assertServiceError(catchService(() -> service.listReviews(t, MEMBER, true, EXPERT_ID)),
                403, "当前登录租户无效");
        }
        assertServiceError(catchService(() -> service.detail(TENANT, MEMBER, false, null)),
            400, "专家 id 不能为空");
        assertServiceError(catchService(() -> service.listReviews(TENANT, MEMBER, true, null)),
            400, "专家 id 不能为空");
        org.mockito.Mockito.verifyNoInteractions(defMapper, reviewMapper);
    }

    @Test
    void 审核接口回包reviewerFull_非作者非管理员看非shared也回全量_canEdit仍按真实编辑权() {
        AssistantSubagentDef row = row("pending");
        row.setIcon("lucide:file-text");
        AssistantExpertDetailVo vo = AssistantExpertService.toDetailVo(row, MEMBER, false,
            "张三", "上次驳回", true);

        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.icon()).isEqualTo("lucide:file-text");
        assertThat(vo.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(vo.modelConfigId()).isEqualTo(55L);
        assertThat(vo.thinkTier()).isEqualTo("balanced");
        assertThat(vo.allowedTools()).containsExactly("read_file", "grep_files", "list_files");
        assertThat(vo.injectConventions()).isTrue();
        assertThat(vo.ownerId()).isEqualTo(AUTHOR);
        assertThat(vo.ownerName()).isEqualTo("张三");
        assertThat(vo.lockVersion()).isEqualTo(4);
        assertThat(vo.lastRejectReason()).isEqualTo("上次驳回");
        assertThat(vo.toolsMode()).isEqualTo("custom");
        assertThat(vo.toolCount()).isEqualTo(3);
        assertThat(vo.canEdit()).isFalse();
    }

    @Test
    void 审核接口回包_审核人非作者非管理员驳回后仍回全量_canEdit按真实编辑权为false() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("pending"));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.rejectExpert(any(), eq(4))).thenReturn(1);
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of());
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn("资料不完整");
        AssistantExpertWriteService write = new AssistantExpertWriteService(defMapper, reviewMapper,
            mock(AiConfigMapper.class), null, null);

        AssistantExpertDetailVo vo = write.review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("reject", "资料不完整", 4));

        assertThat(vo.publishStatus()).isEqualTo("rejected");
        assertThat(vo.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(vo.modelConfigId()).isEqualTo(55L);
        assertThat(vo.thinkTier()).isEqualTo("balanced");
        assertThat(vo.allowedTools()).containsExactly("read_file", "grep_files", "list_files");
        assertThat(vo.lastRejectReason()).isEqualTo("资料不完整");
        assertThat(vo.canEdit()).isFalse();
    }

    @Test
    void 详情_toolsMode大小写与空白归一_custom按白名单个数_其它模式toolCount为null() {
        AssistantSubagentDef upper = row("shared");
        upper.setToolsMode(" CUSTOM ");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(upper);
        AssistantExpertDetailVo v1 = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(v1.toolsMode()).isEqualTo("custom");
        assertThat(v1.toolCount()).isEqualTo(3);

        AssistantSubagentDef all = row("shared");
        all.setToolsMode(" ALL ");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(all);
        AssistantExpertDetailVo v2 = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(v2.toolsMode()).isEqualTo("all");
        assertThat(v2.toolCount()).isNull();

        AssistantSubagentDef blank = row("shared");
        blank.setToolsMode("   ");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(blank);
        AssistantExpertDetailVo v3 = service.detail(TENANT, MEMBER, false, EXPERT_ID);
        assertThat(v3.toolsMode()).isEqualTo("all");
        assertThat(v3.toolCount()).isNull();
    }

    @Test
    void 详情_sourceKind缺失或空白时按builtin回填_builtin与manual() {
        AssistantSubagentDef builtin = row("shared");
        builtin.setSourceKind(null);
        builtin.setBuiltin("1");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(builtin);
        assertThat(service.detail(TENANT, MEMBER, false, EXPERT_ID).sourceKind()).isEqualTo("builtin");

        AssistantSubagentDef manual = row("shared");
        manual.setSourceKind("  ");
        manual.setBuiltin("0");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(manual);
        assertThat(service.detail(TENANT, MEMBER, false, EXPERT_ID).sourceKind()).isEqualTo("manual");
    }

    // ---- 2026-12-22 只读管理员可见全部详情 + 图标原样回显 ----

    @Test
    void 只读管理员看pending详情_全量字段且canEdit为false() {
        AssistantSubagentDef row = row("pending");
        row.setIcon("lucide:file-text");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of(
            Map.of("userid", AUTHOR, "nickname", "张三")));
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn("上次驳回");

        AssistantExpertDetailVo vo = service.detail(TENANT, MEMBER, false, true, EXPERT_ID);

        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.canEdit()).isFalse();
        assertThat(vo.icon()).isEqualTo("lucide:file-text");
        assertThat(vo.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(vo.modelConfigId()).isEqualTo(55L);
        assertThat(vo.thinkTier()).isEqualTo("balanced");
        assertThat(vo.allowedTools()).containsExactly("read_file", "grep_files", "list_files");
        assertThat(vo.injectConventions()).isTrue();
        assertThat(vo.ownerId()).isEqualTo(AUTHOR);
        assertThat(vo.ownerName()).isEqualTo("张三");
        assertThat(vo.lockVersion()).isEqualTo(4);
        assertThat(vo.publishedAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 9, 30));
        assertThat(vo.lastRejectReason()).isEqualTo("上次驳回");
        verify(defMapper, times(1)).selectUserNicknames(eq(TENANT), any());
        verify(reviewMapper, times(1)).selectLastRejectReason(TENANT, EXPERT_ID);
    }

    @Test
    void 成员canViewAll为false看pending详情仍按不存在404() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row("pending"));

        assertServiceError(catchService(() -> service.detail(TENANT, MEMBER, false, false, EXPERT_ID)),
            404, "专家不存在");
        verify(defMapper, never()).selectUserNicknames(anyString(), any());
        verify(reviewMapper, never()).selectLastRejectReason(anyString(), any());
    }

    @Test
    void 旧4参详情重载行为不变_编辑权决定可见全部() {
        AssistantSubagentDef row = row("pending");
        row.setIcon("lucide:shield");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of(
            Map.of("userid", AUTHOR, "nickname", "张三")));
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn(null);

        AssistantExpertDetailVo admin = service.detail(TENANT, MEMBER, true, EXPERT_ID);
        assertThat(admin.canEdit()).isTrue();
        assertThat(admin.systemPrompt()).isEqualTo("完整人设正文");
        assertThat(admin.icon()).isEqualTo("lucide:shield");

        assertServiceError(catchService(() -> service.detail(TENANT, MEMBER, false, EXPERT_ID)),
            404, "专家不存在");
    }

    @Test
    void 详情_无图标保持null不回落默认值_成员看shared也回图标() {
        AssistantSubagentDef row = row("shared");
        row.setIcon(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        assertThat(service.detail(TENANT, MEMBER, false, EXPERT_ID).icon()).isNull();

        row.setIcon("📄");
        assertThat(service.detail(TENANT, MEMBER, false, EXPERT_ID).icon()).isEqualTo("📄");
    }
}
