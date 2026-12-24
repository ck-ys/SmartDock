package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 专家列表可见性纯单测（专家模式一期）：成员只见 shared；管理员（编辑权/超管）见全部
 * 非 NULL 状态；publish_status IS NULL 的纯派活定义不回；跨租户按不存在处理；
 * 预置优先再按 sort、id；q 匹配名称/简介/标签；status/category 过滤。
 */
@Tag("local")
class AssistantExpertVisibilityTest {

    private static final String TENANT = "t1";
    private static final String OTHER_TENANT = "t2";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertService service =
        new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class));

    private static AssistantSubagentDef row(Long id, String tenantId, String slug, String name,
                                            String publishStatus, String builtin, String category,
                                            String tags, String description, int sort) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(tenantId);
        d.setSlug(slug);
        d.setName(name);
        d.setColor("#2f5fd0");
        d.setDescription(description);
        d.setCategory(category);
        d.setTags(tags);
        d.setQuickPrompts("[\"问法一\"]");
        d.setPublishStatus(publishStatus);
        d.setBuiltin(builtin);
        d.setSourceKind("1".equals(builtin) ? "builtin" : "manual");
        d.setEnabled("1");
        d.setDelFlag("0");
        d.setSort(sort);
        return d;
    }

    private List<AssistantSubagentDef> sampleRows() {
        return List.of(
            row(1L, TENANT, "contract-review", "合同审阅", "shared", "1", "法务合规",
                "[\"合同\",\"风险审查\"]", "合同条款风险识别", 10),
            row(2L, TENANT, "draft-one", "草稿", "draft", "0", "办公效率",
                "[\"周报\"]", "还没发布", 0),
            row(3L, TENANT, "pending-one", "待审", "pending", "0", "办公效率",
                "[\"制度\"]", "等待审核", 1),
            row(4L, TENANT, "rejected-one", "驳回", "rejected", "0", "办公效率",
                "[\"制度\"]", "被驳回", 2),
            row(5L, TENANT, "disabled-one", "停用", "disabled", "0", "办公效率",
                "[\"制度\"]", "已停用", 3),
            row(6L, TENANT, "null-one", "纯派活", null, "0", null,
                null, "纯派活定义", 0),
            row(7L, TENANT, "weekly-report", "周报助手", "shared", "1", "办公效率",
                "[\"周报\",\"办公\"]", "把工作记录整理成周报", 0),
            row(8L, TENANT, "custom-shared", "共享自建", "shared", "0", "办公效率",
                "[\"自查\"]", "管理员发布的共享专家", 1),
            row(9L, OTHER_TENANT, "other-tenant", "别家专家", "shared", "0", "办公效率",
                "[\"合同\"]", "另一个租户的行", 0)
        );
    }

    @Test
    void 成员只见shared_不看草稿待审驳回停用与null() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        List<AssistantExpertVo> out = service.listExperts(TENANT, false, null, null, null).items();

        assertThat(out).extracting(AssistantExpertVo::slug)
            .containsExactly("weekly-report", "contract-review", "custom-shared");
        assertThat(out).extracting(AssistantExpertVo::publishStatus).containsOnly("shared");
        assertThat(out).extracting(AssistantExpertVo::canEdit).containsOnly(false);
        assertThat(out).extracting(AssistantExpertVo::name)
            .doesNotContain("草稿", "待审", "驳回", "停用", "纯派活", "别家专家");
    }

    @Test
    void 管理员见本租户全部非null状态_含草稿待审驳回停用() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        List<AssistantExpertVo> out = service.listExperts(TENANT, true, null, null, null).items();

        assertThat(out).extracting(AssistantExpertVo::slug)
            .containsExactly("weekly-report", "contract-review", "draft-one", "pending-one",
                "custom-shared", "rejected-one", "disabled-one");
        assertThat(out).extracting(AssistantExpertVo::publishStatus)
            .contains("draft", "pending", "rejected", "disabled", "shared")
            .doesNotContainNull();
        assertThat(out).extracting(AssistantExpertVo::slug).doesNotContain("null-one", "other-tenant");
        assertThat(out).extracting(AssistantExpertVo::canEdit).containsOnly(true);
    }

    @Test
    void 列表带包展示名_包已删或未归属为空() {
        AssistantExpertPackageMapper packageMapper = mock(AssistantExpertPackageMapper.class);
        AssistantExpertService withPackages = new AssistantExpertService(defMapper,
            mock(AssistantExpertReviewMapper.class), packageMapper);
        AssistantSubagentDef fromPack = row(1L, TENANT, "pack-expert", "包专家", "shared", "0",
            null, null, "来自专家包", 0);
        fromPack.setPackageId("demo-pack");
        AssistantSubagentDef orphan = row(2L, TENANT, "orphan-expert", "无包专家", "shared", "0",
            null, null, "包已删", 1);
        orphan.setPackageId("gone-pack");
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(fromPack, orphan));
        AssistantExpertPackage pkg = new AssistantExpertPackage();
        pkg.setPackageId("demo-pack");
        pkg.setDisplayName("演示专家包");
        when(packageMapper.selectByTenantAndPackage(TENANT, "demo-pack")).thenReturn(pkg);
        when(packageMapper.selectByTenantAndPackage(TENANT, "gone-pack")).thenReturn(null);

        List<AssistantExpertVo> out = withPackages.listExperts(TENANT, false, null, null, null).items();
        assertThat(out).filteredOn(v -> v.slug().equals("pack-expert")).singleElement()
            .extracting(AssistantExpertVo::packageDisplayName).isEqualTo("演示专家包");
        assertThat(out).filteredOn(v -> v.slug().equals("orphan-expert")).singleElement()
            .extracting(AssistantExpertVo::packageDisplayName).isNull();
    }

    @Test
    void 跨租户行按不存在处理_即使mapper误返回也不回给当前租户() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(
            row(20L, OTHER_TENANT, "cross", "别家", "shared", "0", null, null, null, 0)));

        assertThat(service.listExperts(TENANT, true, null, null, null).items()).isEmpty();
    }

    @Test
    void status与category过滤_成员传非shared状态恒空() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        assertThat(service.listExperts(TENANT, true, null, "draft", null).items())
            .extracting(AssistantExpertVo::slug).containsExactly("draft-one");
        assertThat(service.listExperts(TENANT, true, "法务合规", null, null).items())
            .extracting(AssistantExpertVo::slug).containsExactly("contract-review");
        assertThat(service.listExperts(TENANT, false, null, "draft", null).items()).isEmpty();
        assertThat(service.listExperts(TENANT, false, null, "shared", null).items())
            .extracting(AssistantExpertVo::slug)
            .containsExactly("weekly-report", "contract-review", "custom-shared");
    }

    @Test
    void q匹配名称简介标签_空串与空白视为不过滤() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        assertThat(service.listExperts(TENANT, true, null, null, "合同").items())
            .extracting(AssistantExpertVo::slug).containsExactly("contract-review");
        assertThat(service.listExperts(TENANT, true, null, null, "周报").items())
            .extracting(AssistantExpertVo::slug).containsExactly("weekly-report", "draft-one");
        assertThat(service.listExperts(TENANT, true, null, null, "自查").items())
            .extracting(AssistantExpertVo::slug).containsExactly("custom-shared");
        assertThat(service.listExperts(TENANT, true, null, null, "  ").items())
            .hasSize(7);
        assertThat(service.listExperts(TENANT, true, null, null, "不存在关键词").items()).isEmpty();
    }

    @Test
    void 出参不含systemPrompt_标签与示例问法按json数组解析() {
        AssistantSubagentDef row = row(1L, TENANT, "contract-review", "合同审阅", "shared", "1",
            "法务合规", "[\"合同\",\"风险审查\"]", "合同条款风险识别", 10);
        row.setSystemPrompt("这是一段完整人设不应下发");
        row.setQuickPrompts("[\"问法一\",\"问法二\",\"问法三\"]");
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(row));

        AssistantExpertVo vo = service.listExperts(TENANT, false, null, null, null).items().get(0);

        assertThat(vo.tags()).containsExactly("合同", "风险审查");
        assertThat(vo.quickPrompts()).containsExactly("问法一", "问法二", "问法三");
        assertThat(vo.builtin()).isTrue();
        assertThat(vo.sourceKind()).isEqualTo("builtin");
        assertThat(vo.description()).isEqualTo("合同条款风险识别");
        // 编译期已不可能带 systemPrompt：record 只有约定字段
        assertThat(AssistantExpertVo.class.getRecordComponents())
            .extracting(java.lang.reflect.RecordComponent::getName)
            .doesNotContain("systemPrompt");
    }

    // ---- 2026-12-22 补：空租户 / 过滤归一化 / 排序边界 ----

    @Test
    void 租户为空或空白_返回空列表且不查库不补种子() {
        assertThat(service.listExperts(null, true, null, null, null).items()).isEmpty();
        assertThat(service.listExperts("", false, null, null, null).items()).isEmpty();
        assertThat(service.listExperts("   ", true, "法务合规", "shared", "合同").items()).isEmpty();

        org.mockito.Mockito.verifyNoInteractions(defMapper);
    }

    @Test
    void status与category过滤大小写与空白归一() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        assertThat(service.listExperts(TENANT, true, null, " DRAFT ", null).items())
            .extracting(AssistantExpertVo::slug).containsExactly("draft-one");
        assertThat(service.listExperts(TENANT, true, null, "SHARED", null).items())
            .extracting(AssistantExpertVo::slug)
            .containsExactly("weekly-report", "contract-review", "custom-shared");
        assertThat(service.listExperts(TENANT, true, "  法务合规 ", null, null).items())
            .extracting(AssistantExpertVo::slug).containsExactly("contract-review");
        assertThat(service.listExperts(TENANT, true, "   ", "  ", "  ").items()).hasSize(7);
    }

    @Test
    void 排序_预置优先_再按sort与id_空sort按0排() {
        AssistantSubagentDef a = row(3L, TENANT, "c", "C", "shared", "0", null, null, null, 0);
        a.setSort(null);
        AssistantSubagentDef b = row(2L, TENANT, "b", "B", "shared", "0", null, null, null, 0);
        b.setSort(null);
        AssistantSubagentDef c = row(5L, TENANT, "e", "E", "shared", "0", null, null, null, 1);
        AssistantSubagentDef builtin = row(9L, TENANT, "z-builtin", "预置", "shared", "1", null, null, null, 99);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(a, b, c, builtin));

        List<AssistantExpertVo> out = service.listExperts(TENANT, false, null, null, null).items();

        assertThat(out).extracting(AssistantExpertVo::slug)
            .containsExactly("z-builtin", "b", "c", "e");
    }

    @Test
    void 软删与空白发布态即使同租户也不回列表() {
        AssistantSubagentDef deleted = row(1L, TENANT, "deleted", "已删", "shared", "0", null, null, null, 0);
        deleted.setDelFlag("1");
        AssistantSubagentDef blankStatus = row(2L, TENANT, "blank", "空白态", "  ", "0", null, null, null, 0);
        AssistantSubagentDef normal = row(3L, TENANT, "ok", "正常", "shared", "0", null, null, null, 0);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(deleted, blankStatus, normal));

        assertThat(service.listExperts(TENANT, true, null, null, null).items())
            .extracting(AssistantExpertVo::slug).containsExactly("ok");
    }

    // ---- 2026-12-22 只读管理员可见全部 + 图标原样回显 ----

    @Test
    void 只读管理员可见全部状态_canEdit为false_归属昵称有值() {
        AssistantSubagentDef pending = row(3L, TENANT, "pending-one", "待审", "pending", "0", "办公效率",
            "[\"制度\"]", "等待审核", 1);
        pending.setOwnerId(7L);
        AssistantSubagentDef draft = row(2L, TENANT, "draft-one", "草稿", "draft", "0", "办公效率",
            "[\"周报\"]", "还没发布", 0);
        draft.setOwnerId(8L);
        AssistantSubagentDef shared = row(1L, TENANT, "contract-review", "合同审阅", "shared", "1", "法务合规",
            "[\"合同\"]", "合同条款风险识别", 10);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(pending, draft, shared));
        when(defMapper.selectUserNicknames(org.mockito.ArgumentMatchers.eq(TENANT),
            org.mockito.ArgumentMatchers.any())).thenReturn(List.of(
            java.util.Map.of("userid", 7L, "nickname", "张三"),
            java.util.Map.of("userid", 8L, "nickname", "李四")));

        List<AssistantExpertVo> out = service.listExperts(TENANT, false, true, null, null, null).items();

        assertThat(out).extracting(AssistantExpertVo::slug)
            .containsExactly("contract-review", "draft-one", "pending-one");
        assertThat(out).extracting(AssistantExpertVo::publishStatus)
            .contains("shared", "draft", "pending");
        assertThat(out).extracting(AssistantExpertVo::canEdit).containsOnly(false);
        AssistantExpertVo pendingVo = out.stream().filter(v -> "pending-one".equals(v.slug())).findFirst().orElseThrow();
        assertThat(pendingVo.ownerId()).isEqualTo(7L);
        assertThat(pendingVo.ownerName()).isEqualTo("张三");
        AssistantExpertVo draftVo = out.stream().filter(v -> "draft-one".equals(v.slug())).findFirst().orElseThrow();
        assertThat(draftVo.ownerId()).isEqualTo(8L);
        assertThat(draftVo.ownerName()).isEqualTo("李四");
    }

    @Test
    void 普通成员canViewAll为false_看不到pending_也不查昵称() {
        when(defMapper.selectByTenant(TENANT)).thenReturn(sampleRows());

        List<AssistantExpertVo> out = service.listExperts(TENANT, false, false, null, null, null).items();

        assertThat(out).extracting(AssistantExpertVo::slug)
            .containsExactly("weekly-report", "contract-review", "custom-shared");
        assertThat(out).extracting(AssistantExpertVo::ownerId).containsOnlyNulls();
        assertThat(out).extracting(AssistantExpertVo::ownerName).containsOnlyNulls();
        org.mockito.Mockito.verify(defMapper, org.mockito.Mockito.never()).selectUserNicknames(
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void 图标原样回显_无图标保持null不回落默认值() {
        AssistantSubagentDef withIcon = row(1L, TENANT, "with-icon", "有图标", "shared", "0", null, null, null, 0);
        withIcon.setIcon("lucide:file-text");
        AssistantSubagentDef noIcon = row(2L, TENANT, "no-icon", "无图标", "shared", "0", null, null, null, 0);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(withIcon, noIcon));

        List<AssistantExpertVo> out = service.listExperts(TENANT, false, false, null, null, null).items();

        assertThat(out.get(0).icon()).isEqualTo("lucide:file-text");
        assertThat(out.get(1).icon()).isNull();
    }
}
