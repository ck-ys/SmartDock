package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 专家写路径服务纯单测（专家模式一期）：新建 / 编辑 / 提交 / 撤回 / 审核 / 启停 / 删除、
 * 归属与权限（非本人非管理员按不存在、跨租户按不存在）、乐观锁冲突、审核同事务冻结快照、
 * 审核日志写入失败不更新专家（回滚）、编辑已共享专家快照不变回 pending。
 */
@Tag("local")
class AssistantExpertWriteServiceTest {

    private static final String TENANT = "t1";
    private static final String OTHER_TENANT = "t2";
    private static final Long OWNER = 7L;
    private static final Long OTHER = 8L;
    private static final Long REVIEWER = 9L;
    private static final Long EXPERT_ID = 88L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AssistantExpertWriteService svc =
        new AssistantExpertWriteService(defMapper, reviewMapper, aiConfigMapper, null, null);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiConfig.class);
    }

    private static AssistantExpertBo bo(String name, String prompt, Integer lockVersion) {
        return new AssistantExpertBo(name, "办公效率", List.of("周报", " 总结 ", "周报"),
            List.of("问法一", " ", "问法二"), "一句话简介", prompt, null, "balanced", "custom",
            List.of("read_file", "grep_files", "read_file"), true, lockVersion, null, null);
    }

    private static AssistantExpertDefBuilder def(Long id) {
        return new AssistantExpertDefBuilder(id);
    }

    /** 行构造小工具：默认字段齐全，可按状态/归属/内置/锁版本改写 */
    private static final class AssistantExpertDefBuilder {
        private final AssistantSubagentDef d = new AssistantSubagentDef();

        AssistantExpertDefBuilder(Long id) {
            d.setId(id);
            d.setTenantId(TENANT);
            d.setSlug("helper");
            d.setName("旧名字");
            d.setColor("#2f5fd0");
            d.setCategory("办公效率");
            d.setTags("[\"周报\"]");
            d.setQuickPrompts("[\"问法\"]");
            d.setDescription("旧简介");
            d.setModelConfigId(null);
            d.setThinkTier("fast");
            d.setToolsMode("custom");
            d.setAllowedTools("[\"read_file\",\"grep_files\"]");
            d.setSystemPrompt("旧人设");
            d.setInjectConventions("1");
            d.setEnabled("1");
            d.setBuiltin("0");
            d.setSort(0);
            d.setDelFlag("0");
            d.setPublishStatus("draft");
            d.setOwnerId(OWNER);
            d.setSourceKind("manual");
            d.setVersion(2);
            d.setLockVersion(3);
        }

        AssistantExpertDefBuilder status(String status) {
            d.setPublishStatus(status);
            d.setEnabled("disabled".equals(status) ? "0" : "1");
            return this;
        }

        AssistantExpertDefBuilder owner(Long ownerId) {
            d.setOwnerId(ownerId);
            return this;
        }

        AssistantExpertDefBuilder builtin(String builtin) {
            d.setBuiltin(builtin);
            return this;
        }

        AssistantExpertDefBuilder tenant(String tenantId) {
            d.setTenantId(tenantId);
            return this;
        }

        AssistantExpertDefBuilder lock(int lockVersion) {
            d.setLockVersion(lockVersion);
            return this;
        }

        AssistantExpertDefBuilder slug(String slug) {
            d.setSlug(slug);
            return this;
        }

        AssistantExpertDefBuilder name(String name) {
            d.setName(name);
            return this;
        }

        AssistantExpertDefBuilder icon(String icon) {
            d.setIcon(icon);
            return this;
        }

        AssistantExpertDefBuilder snapshot(String json, String sha) {
            d.setPublishedSnapshot(json);
            d.setSnapshotSha256(sha);
            d.setPublishedAt(LocalDateTime.of(2026, 12, 20, 10, 0));
            return this;
        }

        AssistantExpertDefBuilder version(int version) {
            d.setVersion(version);
            return this;
        }

        AssistantSubagentDef build() {
            return d;
        }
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
    // 新建 POST /
    // ------------------------------------------------------------------

    @Test
    void 新建_服务端写入固定字段_规范化输入_返回完整详情() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);

        AssistantExpertDetailVo vo = svc.create(TENANT, OWNER, true, bo("Helper", "新人设", null));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getId()).isNotNull();
        assertThat(d.getTenantId()).isEqualTo(TENANT);
        assertThat(d.getSlug()).isEqualTo("helper");
        assertThat(d.getName()).isEqualTo("Helper");
        assertThat(d.getCategory()).isEqualTo("办公效率");
        assertThat(d.getTags()).isEqualTo("[\"周报\",\"总结\"]");
        assertThat(d.getQuickPrompts()).isEqualTo("[\"问法一\",\"问法二\"]");
        assertThat(d.getDescription()).isEqualTo("一句话简介");
        assertThat(d.getSystemPrompt()).isEqualTo("新人设");
        assertThat(d.getThinkTier()).isEqualTo("balanced");
        assertThat(d.getToolsMode()).isEqualTo("custom");
        assertThat(d.getAllowedTools()).isEqualTo("[\"read_file\",\"grep_files\"]");
        assertThat(d.getInjectConventions()).isEqualTo("1");
        // 服务端固定字段：不信请求体
        assertThat(d.getOwnerId()).isEqualTo(OWNER);
        assertThat(d.getSourceKind()).isEqualTo("manual");
        assertThat(d.getVersion()).isEqualTo(1);
        assertThat(d.getPublishStatus()).isEqualTo("draft");
        assertThat(d.getLockVersion()).isZero();
        assertThat(d.getEnabled()).isEqualTo("1");
        assertThat(d.getBuiltin()).isEqualTo("0");
        assertThat(d.getDelFlag()).isEqualTo("0");
        assertThat(d.getColor()).isNotBlank();
        assertThat(d.getPublishedSnapshot()).isNull();
        assertThat(d.getSnapshotSha256()).isNull();
        assertThat(d.getPublishedAt()).isNull();
        assertThat(d.getCreateBy()).isEqualTo(OWNER);
        assertThat(d.getUpdateBy()).isEqualTo(OWNER);

        assertThat(vo.id()).isEqualTo(d.getId());
        assertThat(vo.slug()).isEqualTo("helper");
        assertThat(vo.publishStatus()).isEqualTo("draft");
        assertThat(vo.ownerId()).isEqualTo(OWNER);
        assertThat(vo.lockVersion()).isZero();
        assertThat(vo.toolsMode()).isEqualTo("custom");
        assertThat(vo.toolCount()).isEqualTo(2);
        assertThat(vo.systemPrompt()).isEqualTo("新人设");
        assertThat(vo.allowedTools()).containsExactly("read_file", "grep_files");
        assertThat(vo.injectConventions()).isTrue();
        assertThat(vo.canEdit()).isTrue();
    }

    @Test
    void 新建与编辑_允许专家勾选文档工具箱_与预置专家白名单同口径() {
        // 2026-12-22 复核：预置专家种子带 doc_toolbox，但写入口曾按子体清单校验 → 预置专家走接口保存必 400
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);
        AssistantExpertBo withDoc = new AssistantExpertBo("Helper", "办公效率", List.of(), List.of(), "简介", "人设",
            null, null, "custom", List.of("read_file", "doc_toolbox"), false, null, null, null);
        AssistantExpertDetailVo created = svc.create(TENANT, OWNER, true, withDoc);
        assertThat(created.allowedTools()).containsExactly("read_file", "doc_toolbox");

        AssistantSubagentDef row = def(EXPERT_ID).status("draft").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);
        AssistantExpertDetailVo edited = svc.update(TENANT, OWNER, false, EXPERT_ID,
            new AssistantExpertBo("合同助手", "法务合规", List.of(), List.of(), "简介", "人设",
                null, null, "custom", List.of("read_file", "doc_toolbox"), false, 3, null, null));
        assertThat(edited.allowedTools()).containsExactly("read_file", "doc_toolbox");
    }

    @Test
    void 新建_请求体不接收归属与发布状态字段() {
        List<String> components = java.util.Arrays.stream(AssistantExpertBo.class.getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName).toList();
        assertThat(components).doesNotContain("ownerId", "sourceKind", "publishStatus", "version",
            "builtin", "enabled", "lockVersion0", "delFlag", "slug");
        // 头像颜色是用户可选的（表单 8 个预设色块），2026-12-22 前后端终审后才进请求体
        assertThat(components).contains("color", "icon");
    }

    @Test
    void 新建_头像颜色_带则落库并转小写_不带用默认色() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);
        AssistantExpertBo withColor = new AssistantExpertBo("Helper", null, null, null, null, "人设", null, null,
            "all", null, null, null, " #AA3366 ", null);

        AssistantExpertDetailVo vo = svc.create(TENANT, OWNER, true, withColor);

        assertThat(vo.color()).isEqualTo("#aa3366");

        // 不带颜色：用默认色（不是 null，也不是把上一条的值串过来）
        AssistantExpertDetailVo vo2 = svc.create(TENANT, OWNER, true, bo("Helper Two", "人设", null));
        assertThat(vo2.color()).isEqualTo("#2f5fd0");

        // 两次落库的值一起取（同一个 captor 第二次 verify 会把之前的调用再收一遍，不能分两次取下标）
        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(2)).insertExpert(cap.capture());
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getColor)
            .containsExactly("#aa3366", "#2f5fd0");
    }

    @Test
    void 新建_头像颜色不是六位十六进制回400且不落库() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        for (String bad : List.of("#fff", "red", "#gggggg", "#1234567", "url(x)", "aa3366")) {
            AssistantExpertBo b = new AssistantExpertBo("Helper", null, null, null, null, "人设", null, null,
                "all", null, null, null, bad, null);
            ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, b));
            assertThat(e.getCode()).as("颜色=%s", bad).isEqualTo(400);
        }
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 编辑_头像颜色_带则更新并回显_不带保留原色() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(EXPERT_ID).status("draft").lock(3).build());
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);
        AssistantExpertBo withColor = new AssistantExpertBo("Helper", null, null, null, null, "人设", null, null,
            "all", null, null, 3, "#1F8A5B", null);

        AssistantExpertDetailVo vo = svc.update(TENANT, OWNER, false, EXPERT_ID, withColor);

        assertThat(vo.color()).isEqualTo("#1f8a5b");

        // 不带颜色：保留库里的原色（库里是默认蓝就还是默认蓝）
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(EXPERT_ID).status("draft").lock(4).build());
        when(defMapper.updateExpert(any(), eq(4))).thenReturn(1);
        AssistantExpertDetailVo vo2 = svc.update(TENANT, OWNER, false, EXPERT_ID, bo("Helper", "人设", 4));
        assertThat(vo2.color()).isEqualTo("#2f5fd0");

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(2)).updateExpert(cap.capture(), org.mockito.ArgumentMatchers.anyInt());
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getColor)
            .containsExactly("#1f8a5b", "#2f5fd0");
    }

    @Test
    void 新建_中文名称回落随机agent前缀slug() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);

        svc.create(TENANT, OWNER, false, bo("合同审阅", "人设", null));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getSlug()).matches("^agent-[0-9a-f]{6}$");
    }

    @Test
    void 新建_slug租户内冲突回业务错误409且不落库() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(def(1L).build());

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, bo("Helper", "人设", null)));

        assertServiceError(e, 409, null);
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_撞内置子智能体slug回409() {
        when(defMapper.selectBySlug(TENANT, "general-purpose")).thenReturn(null);

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, bo("General Purpose", "人设", null)));

        assertServiceError(e, 409, null);
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_数据库唯一冲突回409() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenThrow(new DuplicateKeyException("dup"));

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, bo("Helper", "人设", null)));

        assertServiceError(e, 409, null);
    }

    @Test
    void 新建_校验失败一律400且不写库() {
        List<AssistantExpertBo> bad = List.of(
            new AssistantExpertBo("", null, null, null, null, "人设", null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("   ", null, null, null, null, "人设", null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("名".repeat(31), null, null, null, null, "人设", null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("好", "类".repeat(33), null, null, null, "人设", null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("好", null, List.of("1", "2", "3", "4", "5", "6", "7"), null, null, "人设",
                null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("好", null, List.of("标".repeat(13)), null, null, "人设", null, null, "all",
                null, null, null, null, null),
            new AssistantExpertBo("好", null, null, List.of("1", "2", "3", "4", "5", "6"), null, "人设",
                null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("好", null, null, null, "简".repeat(121), "人设", null, null, "all",
                null, null, null, null, null),
            new AssistantExpertBo("好", null, null, null, null, "", null, null, "all", null, null, null, null, null),
            new AssistantExpertBo("好", null, null, null, null, "人".repeat(4001), null, null, "all",
                null, null, null, null, null),
            new AssistantExpertBo("好", null, null, null, null, "人设", null, null, "bogus", null, null, null, null, null),
            new AssistantExpertBo("好", null, null, null, null, "人设", null, null, "custom",
                List.of("rm_rf"), null, null, null, null)
        );
        for (AssistantExpertBo b : bad) {
            ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, b));
            assertThat(e.getCode()).as("输入=%s", b).isEqualTo(400);
        }
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_模型不属于本租户可用CHAT模型回400() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(aiConfigMapper.selectCount(any())).thenReturn(0L);
        AssistantExpertBo b = new AssistantExpertBo("Helper", null, null, null, null, "人设", 55L, null,
            "all", null, null, null, null, null);

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, b));

        assertServiceError(e, 400, null);
        verify(defMapper, never()).insertExpert(any());
    }

    // ------------------------------------------------------------------
    // 编辑 PUT /{id}
    // ------------------------------------------------------------------

    @Test
    void 编辑_非本人非管理员按不存在404() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).owner(OTHER).build());

        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("Helper", "人设", 3)));

        assertServiceError(e, 404, "专家不存在");
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 编辑_跨租户与纯派活行按不存在404() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(def(1L).tenant(OTHER_TENANT).build());
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(def(2L).status(null).build());
        when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(null);

        for (long id = 1L; id <= 3L; id++) {
            long target = id;
            ServiceException e = catchService(() -> svc.update(TENANT, OWNER, true, target,
                bo("Helper", "人设", 3)));
            assertServiceError(e, 404, "专家不存在");
        }
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 编辑_已共享专家保存后回pending_已发布快照与版本不动() {
        LocalDateTime published = LocalDateTime.of(2026, 12, 20, 10, 0);
        AssistantSubagentDef row = def(EXPERT_ID).status("shared").snapshot("{\"slug\":\"old\"}", "oldsha")
            .version(2).lock(3).build();
        row.setPublishedAt(published);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("合同助手", "新的人设正文", 3));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getPublishStatus()).isEqualTo("pending");
        assertThat(d.getPublishedSnapshot()).isEqualTo("{\"slug\":\"old\"}");
        assertThat(d.getSnapshotSha256()).isEqualTo("oldsha");
        assertThat(d.getVersion()).isEqualTo(2);
        assertThat(d.getPublishedAt()).isEqualTo(published);
        assertThat(d.getEnabled()).isEqualTo("1");
        assertThat(d.getLockVersion()).isEqualTo(4);
        assertThat(d.getName()).isEqualTo("合同助手");
        assertThat(d.getSystemPrompt()).isEqualTo("新的人设正文");
        assertThat(d.getUpdateBy()).isEqualTo(OWNER);
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.lockVersion()).isEqualTo(4);
    }

    @Test
    void 编辑_已停用专家保存后回pending() {
        AssistantSubagentDef row = def(EXPERT_ID).status("disabled").snapshot("{\"slug\":\"old\"}", "oldsha")
            .lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        svc.update(TENANT, OWNER, false, EXPERT_ID, bo("合同助手", "人设", 3));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("pending");
        assertThat(cap.getValue().getEnabled()).isEqualTo("0");
        assertThat(cap.getValue().getPublishedSnapshot()).isEqualTo("{\"slug\":\"old\"}");
    }

    @Test
    void 编辑_draft_pending_rejected保存后状态保持原样() {
        for (String status : new String[] {"draft", "pending", "rejected"}) {
            AssistantSubagentDef row = def(EXPERT_ID).status(status).lock(3).build();
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
            when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

            svc.update(TENANT, OWNER, false, EXPERT_ID, bo("合同助手", "人设", 3));

            ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
            verify(defMapper).updateExpert(cap.capture(), eq(3));
            assertThat(cap.getValue().getPublishStatus()).as("status=%s", status).isEqualTo(status);
            org.mockito.Mockito.clearInvocations(defMapper);
        }
    }

    @Test
    void 编辑_乐观锁过期回409且不落库() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).lock(3).build());

        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("合同助手", "人设", 2)));

        assertServiceError(e, 409, null);
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 编辑_缺lockVersion回400() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).lock(3).build());

        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("合同助手", "人设", null)));

        assertServiceError(e, 400, null);
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 编辑_条件更新0行按并发冲突409() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).lock(3).build());
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(0);

        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("合同助手", "人设", 3)));

        assertServiceError(e, 409, null);
    }

    @Test
    void 编辑_预置专家只有管理员能改_且slug保持不变() {
        AssistantSubagentDef builtin = def(EXPERT_ID).builtin("1").owner(0L).status("shared")
            .slug("contract-review").name("合同审阅").lock(3).snapshot("{\"slug\":\"contract-review\"}", "s")
            .build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(builtin);

        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("Contract Review", "人设", 3)));
        assertServiceError(e, 404, "专家不存在");
        verify(defMapper, never()).updateExpert(any(), any());

        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);
        svc.update(TENANT, OWNER, true, EXPERT_ID, bo("Contract Review", "人设", 3));
        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getSlug()).isEqualTo("contract-review");
        assertThat(cap.getValue().getBuiltin()).isEqualTo("1");
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("pending");
    }

    @Test
    void 编辑_自定义英文改名按新名称重算slug_冲突回409() {
        AssistantSubagentDef row = def(EXPERT_ID).slug("old-helper").name("Old Helper").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.selectBySlug(TENANT, "new-helper")).thenReturn(null);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        svc.update(TENANT, OWNER, false, EXPERT_ID, bo("New Helper", "人设", 3));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getSlug()).isEqualTo("new-helper");

        org.mockito.Mockito.clearInvocations(defMapper);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.selectBySlug(TENANT, "new-helper")).thenReturn(def(999L).slug("new-helper").build());
        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("New Helper", "人设", 3)));
        assertServiceError(e, 409, null);
        verify(defMapper, never()).updateExpert(any(), any());
    }

    // ------------------------------------------------------------------
    // 提交 / 撤回
    // ------------------------------------------------------------------

    @Test
    void 提交_draft到pending_先写审核日志再条件更新() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("draft").lock(3).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.submitExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.submit(TENANT, OWNER, false, EXPERT_ID);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).submitExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("pending");
        assertThat(cap.getValue().getLockVersion()).isEqualTo(4);
        assertThat(cap.getValue().getUpdateBy()).isEqualTo(OWNER);
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getId()).isNotNull();
        assertThat(rc.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(rc.getValue().getExpertId()).isEqualTo(EXPERT_ID);
        assertThat(rc.getValue().getAction()).isEqualTo("submit");
        assertThat(rc.getValue().getOperatorId()).isEqualTo(OWNER);
        assertThat(rc.getValue().getReason()).isNull();
        assertThat(rc.getValue().getCreateTime()).isNotNull();
        InOrder order = inOrder(reviewMapper, defMapper);
        order.verify(reviewMapper).insertReview(any());
        order.verify(defMapper).submitExpert(any(), eq(3));
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.lockVersion()).isEqualTo(4);
    }

    @Test
    void 提交_rejected可重新提交到pending() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("rejected").lock(3).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.submitExpert(any(), eq(3))).thenReturn(1);

        svc.submit(TENANT, OWNER, false, EXPERT_ID);

        verify(defMapper).submitExpert(any(), eq(3));
    }

    @Test
    void 提交_非法状态409且不写日志不更新() {
        for (String status : new String[] {"pending", "shared", "disabled"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).build());
            ServiceException e = catchService(() -> svc.submit(TENANT, OWNER, false, EXPERT_ID));
            assertServiceError(e, 409, null);
        }
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).submitExpert(any(), any());
    }

    @Test
    void 提交撤回启停删除_非本人非管理员一律404() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).owner(OTHER).status("draft").build());
        assertServiceError(catchService(() -> svc.submit(TENANT, OWNER, false, EXPERT_ID)), 404, "专家不存在");
        assertServiceError(catchService(() -> svc.withdraw(TENANT, OWNER, false, EXPERT_ID)), 404, "专家不存在");
        assertServiceError(catchService(() -> svc.toggle(TENANT, OWNER, false, EXPERT_ID, true)), 404, "专家不存在");
        assertServiceError(catchService(() -> svc.delete(TENANT, OWNER, false, EXPERT_ID)), 404, "专家不存在");
        verifyNoInteractions(reviewMapper);
        verify(defMapper, never()).updateExpert(any(), any());
        verify(defMapper, never()).softDeleteExpert(any(), any(), any());
    }

    @Test
    void 撤回_仅pending到draft_先写日志() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(3).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.withdrawExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.withdraw(TENANT, OWNER, false, EXPERT_ID);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).withdrawExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("draft");
        assertThat(cap.getValue().getLockVersion()).isEqualTo(4);
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getAction()).isEqualTo("withdraw");
        assertThat(rc.getValue().getOperatorId()).isEqualTo(OWNER);
        assertThat(vo.publishStatus()).isEqualTo("draft");
    }

    @Test
    void 撤回_非pending一律409() {
        for (String status : new String[] {"draft", "shared", "rejected", "disabled"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).build());
            assertServiceError(catchService(() -> svc.withdraw(TENANT, OWNER, false, EXPERT_ID)), 409, null);
        }
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).withdrawExpert(any(), any());
    }

    // ------------------------------------------------------------------
    // 审核 POST /{id}/review
    // ------------------------------------------------------------------

    @Test
    void 审核通过_同事务冻结快照_sha256与ExpertSnapshotCodec重算一致_版本加一() {
        AssistantSubagentDef row = def(EXPERT_ID).status("pending").lock(5).version(1).build();
        row.setModelConfigId(55L);
        row.setThinkTier("deep");
        row.setToolsMode("custom");
        row.setAllowedTools("[\"read_file\",\"grep_files\"]");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);
        String expectedSha = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(row));

        AssistantExpertDetailVo vo = svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(cap.capture(), eq(5));
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getPublishStatus()).isEqualTo("shared");
        assertThat(d.getEnabled()).isEqualTo("1");
        assertThat(d.getVersion()).isEqualTo(2);
        assertThat(d.getLockVersion()).isEqualTo(6);
        assertThat(d.getUpdateBy()).isEqualTo(REVIEWER);
        assertThat(d.getPublishedAt()).isNotNull();
        assertThat(d.getPublishedSnapshot()).isNotBlank();
        assertThat(d.getSnapshotSha256()).isEqualTo(expectedSha)
            .isEqualTo(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(d.getPublishedSnapshot())));
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(d.getPublishedSnapshot(), d.getSnapshotSha256());
        assertThat(snap.slug()).isEqualTo(row.getSlug());
        assertThat(snap.name()).isEqualTo(row.getName());
        assertThat(snap.color()).isEqualTo(row.getColor());
        assertThat(snap.description()).isEqualTo(row.getDescription());
        assertThat(snap.category()).isEqualTo(row.getCategory());
        assertThat(snap.tags()).containsExactly("周报");
        assertThat(snap.quickPrompts()).containsExactly("问法");
        assertThat(snap.modelConfigId()).isEqualTo(55L);
        assertThat(snap.thinkTier()).isEqualTo("deep");
        assertThat(snap.toolsMode()).isEqualTo("custom");
        assertThat(snap.allowedTools()).containsExactly("read_file", "grep_files");
        assertThat(snap.systemPrompt()).isEqualTo(row.getSystemPrompt());
        assertThat(snap.injectConventions()).isEqualTo(row.getInjectConventions());

        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getAction()).isEqualTo("approve");
        assertThat(rc.getValue().getOperatorId()).isEqualTo(REVIEWER);
        assertThat(rc.getValue().getSnapshotSha256()).isEqualTo(expectedSha);
        assertThat(rc.getValue().getReason()).isNull();
        InOrder order = inOrder(reviewMapper, defMapper);
        order.verify(reviewMapper).insertReview(any());
        order.verify(defMapper).approveExpert(any(), eq(5));
        assertThat(vo.publishStatus()).isEqualTo("shared");
        assertThat(vo.lockVersion()).isEqualTo(6);
    }

    @Test
    void 审核通过_审核日志写入失败_不更新专家且事务声明回滚() throws Exception {
        AssistantSubagentDef row = def(EXPERT_ID).status("pending").lock(5).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenThrow(new RuntimeException("review log db fail"));

        assertThatThrownBy(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("review log db fail");

        verify(defMapper, never()).approveExpert(any(), any());
        Method m = AssistantExpertWriteService.class.getMethod("review", String.class, Long.class,
            Long.class, AssistantExpertReviewBo.class);
        Transactional tx = m.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.rollbackFor()).contains(Exception.class);
    }

    @Test
    void 审核驳回_必填原因_快照与版本不动() {
        AssistantSubagentDef row = def(EXPERT_ID).status("pending").lock(5).version(1).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.rejectExpert(any(), eq(5))).thenReturn(1);
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn("人设太短");

        AssistantExpertDetailVo vo = svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("reject", " 人设太短 ", 5));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).rejectExpert(cap.capture(), eq(5));
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getPublishStatus()).isEqualTo("rejected");
        assertThat(d.getLockVersion()).isEqualTo(6);
        assertThat(d.getVersion()).isEqualTo(1);
        assertThat(d.getPublishedSnapshot()).isNull();
        assertThat(d.getSnapshotSha256()).isNull();
        assertThat(d.getPublishedAt()).isNull();
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getAction()).isEqualTo("reject");
        assertThat(rc.getValue().getReason()).isEqualTo("人设太短");
        // 驳回不冻结快照，所以审核日志这一行的快照哈希就是空（只有通过才写）——2026-12-22 R3-P2-02 钉住
        assertThat(rc.getValue().getSnapshotSha256()).isNull();
        assertThat(vo.publishStatus()).isEqualTo("rejected");
        assertThat(vo.lastRejectReason()).isEqualTo("人设太短");
    }

    @Test
    void 审核驳回_缺原因或超长400_非法decision400() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(5).build());
        for (String reason : new String[] {null, "", "   ", "原".repeat(501)}) {
            ServiceException e = catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
                new AssistantExpertReviewBo("reject", reason, 5)));
            assertServiceError(e, 400, null);
        }
        ServiceException bad = catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("pass", null, 5)));
        assertServiceError(bad, 400, null);
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).rejectExpert(any(), any());
        verify(defMapper, never()).approveExpert(any(), any());
    }

    @Test
    void 审核_非pending一律409_乐观锁过期409_缺lockVersion400() {
        for (String status : new String[] {"draft", "shared", "rejected", "disabled"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).lock(5).build());
            assertServiceError(catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
                new AssistantExpertReviewBo("approve", null, 5))), 409, null);
        }
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(5).build());
        assertServiceError(catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 4))), 409, null);
        assertServiceError(catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, null))), 400, null);
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).approveExpert(any(), any());
        verify(defMapper, never()).rejectExpert(any(), any());
    }

    @Test
    void 审核_跨租户或纯派活行按不存在404() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(def(1L).tenant(OTHER_TENANT).status("pending").build());
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(def(2L).status(null).build());
        for (long id = 1L; id <= 2L; id++) {
            long target = id;
            assertServiceError(catchService(() -> svc.review(TENANT, REVIEWER, target,
                new AssistantExpertReviewBo("approve", null, 3))), 404, "专家不存在");
        }
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 审核_条件更新0行按并发冲突409() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(5).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(0);

        ServiceException e = catchService(() -> svc.review(TENANT, REVIEWER, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)));

        assertServiceError(e, 409, null);
    }

    // ------------------------------------------------------------------
    // 启停 POST /{id}/toggle
    // ------------------------------------------------------------------

    @Test
    void 停用_shared到disabled_enabled同步0_保留快照_写disable日志() {
        AssistantSubagentDef row = def(EXPERT_ID).status("shared").snapshot("{\"slug\":\"x\"}", "sha-x").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.toggle(TENANT, OWNER, false, EXPERT_ID, false);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).disableExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("disabled");
        assertThat(cap.getValue().getEnabled()).isEqualTo("0");
        assertThat(cap.getValue().getLockVersion()).isEqualTo(4);
        assertThat(cap.getValue().getPublishedSnapshot()).isEqualTo("{\"slug\":\"x\"}");
        assertThat(cap.getValue().getSnapshotSha256()).isEqualTo("sha-x");
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getAction()).isEqualTo("disable");
        assertThat(rc.getValue().getOperatorId()).isEqualTo(OWNER);
        assertThat(vo.publishStatus()).isEqualTo("disabled");
        assertThat(vo.enabled()).isFalse();
    }

    @Test
    void 启用_disabled到shared_enabled同步1_不重审快照不变_写enable日志() {
        AssistantSubagentDef row = def(EXPERT_ID).status("disabled").snapshot("{\"slug\":\"x\"}", "sha-x").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.enableExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.toggle(TENANT, OWNER, false, EXPERT_ID, true);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).enableExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("shared");
        assertThat(cap.getValue().getEnabled()).isEqualTo("1");
        assertThat(cap.getValue().getLockVersion()).isEqualTo(4);
        assertThat(cap.getValue().getPublishedSnapshot()).isEqualTo("{\"slug\":\"x\"}");
        assertThat(cap.getValue().getSnapshotSha256()).isEqualTo("sha-x");
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getAction()).isEqualTo("enable");
        assertThat(vo.publishStatus()).isEqualTo("shared");
        assertThat(vo.enabled()).isTrue();
    }

    @Test
    void 启停_draft_pending_rejected一律业务错误_不写日志不更新() {
        for (String status : new String[] {"draft", "pending", "rejected"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).build());
            for (boolean enabled : new boolean[] {true, false}) {
                ServiceException e = catchService(() -> svc.toggle(TENANT, OWNER, false, EXPERT_ID, enabled));
                assertThat(e.getCode()).as("status=%s enabled=%s", status, enabled).isEqualTo(409);
            }
        }
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).disableExpert(any(), any());
        verify(defMapper, never()).enableExpert(any(), any());
    }

    @Test
    void 启停_缺enabled回400_预置专家管理员可启停() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("shared").build());
        assertServiceError(catchService(() -> svc.toggle(TENANT, OWNER, true, EXPERT_ID, null)), 400, null);

        AssistantSubagentDef builtin = def(EXPERT_ID).builtin("1").owner(0L).status("shared").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(builtin);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(3))).thenReturn(1);
        svc.toggle(TENANT, OWNER, true, EXPERT_ID, false);
        verify(defMapper).disableExpert(any(), eq(3));
    }

    @Test
    void 启停_条件更新0行按并发冲突409() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("shared").lock(3).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(3))).thenReturn(0);

        assertServiceError(catchService(() -> svc.toggle(TENANT, OWNER, false, EXPERT_ID, false)), 409, null);
    }

    // ------------------------------------------------------------------
    // 删除 DELETE /{id}
    // ------------------------------------------------------------------

    @Test
    void 删除_draft与rejected本人可删_软删不写审核日志() {
        for (String status : new String[] {"draft", "rejected"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).build());
            when(defMapper.softDeleteExpert(TENANT, EXPERT_ID, OWNER)).thenReturn(1);

            svc.delete(TENANT, OWNER, false, EXPERT_ID);

            verify(defMapper).softDeleteExpert(TENANT, EXPERT_ID, OWNER);
            org.mockito.Mockito.clearInvocations(defMapper);
        }
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 删除_非draft或rejected状态409_预置400() {
        for (String status : new String[] {"pending", "shared", "disabled"}) {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status(status).build());
            assertServiceError(catchService(() -> svc.delete(TENANT, OWNER, false, EXPERT_ID)), 409, null);
        }
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).builtin("1").owner(0L)
            .status("draft").build());
        ServiceException e = catchService(() -> svc.delete(TENANT, OWNER, true, EXPERT_ID));
        assertServiceError(e, 400, "预置专家不能删除");
        verify(defMapper, never()).softDeleteExpert(any(), any(), any());
    }

    @Test
    void 删除_条件更新0行按状态已变化409() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("draft").build());
        when(defMapper.softDeleteExpert(TENANT, EXPERT_ID, OWNER)).thenReturn(0);

        assertServiceError(catchService(() -> svc.delete(TENANT, OWNER, false, EXPERT_ID)), 409, null);
    }

    // ------------------------------------------------------------------
    // 写动作事务声明
    // ------------------------------------------------------------------

    @Test
    void 写方法全部声明事务且rollbackFor覆盖Exception() throws Exception {
        for (String name : new String[] {"create", "update", "submit", "withdraw", "review", "toggle", "delete"}) {
            Method m = java.util.Arrays.stream(AssistantExpertWriteService.class.getDeclaredMethods())
                .filter(x -> x.getName().equals(name)).findFirst().orElseThrow();
            Transactional tx = m.getAnnotation(Transactional.class);
            assertThat(tx).as("%s 需 @Transactional", name).isNotNull();
            assertThat(tx.rollbackFor()).as("%s rollbackFor", name).contains(Exception.class);
        }
    }

    @Test
    void 昵称批量查询_解析userid与nickname_容忍null() {
        assertThat(AssistantExpertService.parseUserNicknames(null)).isEmpty();
        assertThat(AssistantExpertService.parseUserNicknames(List.of(
            Map.of("userid", 7L, "nickname", "张三"),
            Map.of("userid", 8L, "nickname", "李四"))))
            .containsEntry(7L, "张三").containsEntry(8L, "李四");
        assertThat(AssistantExpertService.parseUserNicknames(List.of(
            Map.of("userid", 7L)))).isEmpty();
    }

    // ---- 2026-12-22 补缺口：CAS 0 行 / 并发编辑 / 跨租户写入口 / 边界值 / 归一化 ----

    @Test
    void 提交与撤回_条件更新0行按并发冲突409() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("draft").lock(3).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.submitExpert(any(), eq(3))).thenReturn(0);

        ServiceException submitErr = catchService(() -> svc.submit(TENANT, OWNER, false, EXPERT_ID));
        assertServiceError(submitErr, 409, "专家已被其他人修改，请刷新后重试");

        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(3).build());
        when(defMapper.withdrawExpert(any(), eq(3))).thenReturn(0);

        ServiceException withdrawErr = catchService(() -> svc.withdraw(TENANT, OWNER, false, EXPERT_ID));
        assertServiceError(withdrawErr, 409, "专家已被其他人修改，请刷新后重试");
    }

    @Test
    void 并发两人同时编辑_只有一人成功_另一人条件更新0行409() {
        AssistantSubagentDef firstRow = def(EXPERT_ID).status("shared").lock(3).build();
        AssistantSubagentDef staleRow = def(EXPERT_ID).status("shared").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(firstRow, staleRow);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1, 0);

        AssistantExpertDetailVo first = svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("Helper", "第一版", 3));
        assertThat(first.lockVersion()).isEqualTo(4);

        ServiceException second = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo("Helper", "第二版", 3)));
        assertServiceError(second, 409, "专家已被其他人修改，请刷新后重试");
        verify(defMapper, org.mockito.Mockito.times(2)).updateExpert(any(), eq(3));
    }

    @Test
    void 写动作_跨租户或已删除一律按不存在404() {
        AssistantSubagentDef cross = def(EXPERT_ID).tenant(OTHER_TENANT).status("pending").build();
        AssistantSubagentDef deleted = def(EXPERT_ID).status("pending").build();
        deleted.setDelFlag("1");
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(cross);
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(deleted);
        for (long id = 1L; id <= 2L; id++) {
            long target = id;
            assertServiceError(catchService(() -> svc.submit(TENANT, OWNER, false, target)), 404, "专家不存在");
            assertServiceError(catchService(() -> svc.withdraw(TENANT, OWNER, false, target)), 404, "专家不存在");
            assertServiceError(catchService(() -> svc.toggle(TENANT, OWNER, false, target, true)), 404, "专家不存在");
            assertServiceError(catchService(() -> svc.delete(TENANT, OWNER, false, target)), 404, "专家不存在");
            assertServiceError(catchService(() -> svc.review(TENANT, REVIEWER, target,
                new AssistantExpertReviewBo("approve", null, 3))), 404, "专家不存在");
        }
        verifyNoInteractions(reviewMapper);
        verify(defMapper, never()).submitExpert(any(), any());
        verify(defMapper, never()).withdrawExpert(any(), any());
        verify(defMapper, never()).enableExpert(any(), any());
        verify(defMapper, never()).disableExpert(any(), any());
        verify(defMapper, never()).softDeleteExpert(any(), any(), any());
        verify(defMapper, never()).approveExpert(any(), any());
    }

    @Test
    void 写入口_租户缺失403_未登录401() {
        AssistantExpertBo b = bo("Helper", "人设", null);
        for (String t : new String[] {null, "", "   "}) {
            assertServiceError(catchService(() -> svc.create(t, OWNER, true, b)), 403, "当前登录租户无效");
        }
        assertServiceError(catchService(() -> svc.create(TENANT, null, true, b)), 401, "未登录");
        assertServiceError(catchService(() -> svc.update(TENANT, null, true, EXPERT_ID, b)), 401, "未登录");
        assertServiceError(catchService(() -> svc.submit(TENANT, null, true, EXPERT_ID)), 401, "未登录");
        assertServiceError(catchService(() -> svc.withdraw(TENANT, null, true, EXPERT_ID)), 401, "未登录");
        assertServiceError(catchService(() -> svc.toggle(TENANT, null, true, EXPERT_ID, true)), 401, "未登录");
        assertServiceError(catchService(() -> svc.delete(TENANT, null, true, EXPERT_ID)), 401, "未登录");
        assertServiceError(catchService(() -> svc.review(TENANT, null, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 1))), 401, "未登录");
        verifyNoInteractions(defMapper, reviewMapper);
    }

    @Test
    void 入参边界值_恰好上限可保存_超一个才400() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);
        AssistantExpertBo max = new AssistantExpertBo(
            "名".repeat(30), "类".repeat(32),
            List.of("标".repeat(12), "2", "3", "4", "5", "6"),
            List.of("问1", "问2", "问3", "问4", "问5"),
            "简".repeat(120), "人".repeat(4000), null, "fast", "all", null, false, null, null, null);

        AssistantExpertDetailVo vo = svc.create(TENANT, OWNER, false, max);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        AssistantSubagentDef d = cap.getValue();
        assertThat(d.getName()).hasSize(30);
        assertThat(d.getCategory()).hasSize(32);
        assertThat(d.getDescription()).hasSize(120);
        assertThat(d.getSystemPrompt()).hasSize(4000);
        assertThat(ExpertSnapshotCodec.parseStringList(d.getTags())).hasSize(6).contains("标".repeat(12));
        assertThat(ExpertSnapshotCodec.parseStringList(d.getQuickPrompts())).hasSize(5);
        assertThat(vo.name()).hasSize(30);

        // 审核驳回原因恰好 500 字可接受（501 字已由既有用例覆盖）
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).status("pending").lock(5).build());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.rejectExpert(any(), eq(5))).thenReturn(1);
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn("原".repeat(500));
        svc.review(TENANT, REVIEWER, EXPERT_ID, new AssistantExpertReviewBo("reject", "原".repeat(500), 5));
        ArgumentCaptor<AssistantExpertReview> rc = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(rc.capture());
        assertThat(rc.getValue().getReason()).hasSize(500);
        assertThat(rc.getValue().getAction()).isEqualTo("reject");
    }

    @Test
    void 工具模式大小写与空白归一_写入口存储为小写去空白() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);
        AssistantExpertBo createBo = new AssistantExpertBo("Helper", null, null, null, null, "人设",
            null, null, " READONLY ", List.of("read_file"), null, null, null, null);

        svc.create(TENANT, OWNER, false, createBo);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getToolsMode()).isEqualTo("readonly");
        assertThat(ExpertSnapshotCodec.parseStringList(cap.getValue().getAllowedTools())).isEmpty();

        // 编辑：空白模式沿用原模式；非 custom 不保留白名单；injectConventions 为 null 沿用原值
        AssistantSubagentDef row = def(EXPERT_ID).status("draft").lock(3).build();
        row.setToolsMode("readonly");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);
        AssistantExpertBo edit1 = new AssistantExpertBo("Helper", null, null, null, null, "人设",
            null, null, "  ", List.of("write_file"), null, 3, null, null);
        svc.update(TENANT, OWNER, false, EXPERT_ID, edit1);
        ArgumentCaptor<AssistantSubagentDef> cap2 = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap2.capture(), eq(3));
        assertThat(cap2.getValue().getToolsMode()).isEqualTo("readonly");
        assertThat(cap2.getValue().getInjectConventions()).isEqualTo("1");
        assertThat(ExpertSnapshotCodec.parseStringList(cap2.getValue().getAllowedTools())).isEmpty();

        AssistantSubagentDef row2 = def(EXPERT_ID).status("draft").lock(3).build();
        row2.setToolsMode("all");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row2);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);
        org.mockito.Mockito.clearInvocations(defMapper);
        AssistantExpertBo edit2 = new AssistantExpertBo("Helper", null, null, null, null, "人设",
            null, null, " CUSTOM ", List.of("read_file", "read_file"), null, 3, null, null);
        svc.update(TENANT, OWNER, false, EXPERT_ID, edit2);
        ArgumentCaptor<AssistantSubagentDef> cap3 = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap3.capture(), eq(3));
        assertThat(cap3.getValue().getToolsMode()).isEqualTo("custom");
        assertThat(ExpertSnapshotCodec.parseStringList(cap3.getValue().getAllowedTools()))
            .containsExactly("read_file");
    }

    @Test
    void 编辑_自定义专家改名撞预置或内置slug回409() {
        AssistantSubagentDef row = def(EXPERT_ID).slug("old-helper").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        for (String name : new String[] {"General Purpose", "Contract Review"}) {
            ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
                bo(name, "人设", 3)));
            assertServiceError(e, 409, null);
        }
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 新建_中文名随机slug连续5次都撞号回409且不落库() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(def(1L).build());

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true,
            bo("合同助手", "人设", null)));

        assertServiceError(e, 409, "自动生成专家标识失败，请更换名称后重试");
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_条件插入0行按slug冲突409() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(0);

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, bo("Helper", "人设", null)));

        assertServiceError(e, 409, "专家标识「helper」已被占用，请更换名称");
    }

    @Test
    void 新建与编辑_模型配置校验通过可保存_不属于本租户可用CHAT模型回400() {
        when(defMapper.selectBySlug(TENANT, "helper")).thenReturn(null);
        when(aiConfigMapper.selectCount(any())).thenReturn(1L);
        when(defMapper.insertExpert(any())).thenReturn(1);
        AssistantExpertBo withModel = new AssistantExpertBo("Helper", null, null, null, null, "人设",
            55L, null, "all", null, null, null, null, null);

        svc.create(TENANT, OWNER, true, withModel);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getModelConfigId()).isEqualTo(55L);

        when(aiConfigMapper.selectCount(any())).thenReturn(0L);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(EXPERT_ID).lock(3).build());
        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            new AssistantExpertBo("Helper", null, null, null, null, "人设", 55L, null, "all", null, null, 3, null, null)));
        assertServiceError(e, 400, "所选模型不是本租户可用的 AI 调用模型，请重新选择");
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 审核_decision大小写与空白归一_版本为null按1起步加一() {
        AssistantSubagentDef row = def(EXPERT_ID).status("pending").lock(5).build();
        row.setVersion(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);

        svc.review(TENANT, REVIEWER, EXPERT_ID, new AssistantExpertReviewBo(" APPROVE ", null, 5));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(cap.capture(), eq(5));
        assertThat(cap.getValue().getVersion()).isEqualTo(2);
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("shared");
    }

    @Test
    void 编辑与审核_lockVersion为null按0处理() {
        AssistantSubagentDef row = def(EXPERT_ID).status("draft").lock(0).build();
        row.setLockVersion(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(0))).thenReturn(1);

        svc.update(TENANT, OWNER, false, EXPERT_ID, bo("Helper", "人设", 0));

        verify(defMapper).updateExpert(any(), eq(0));

        AssistantSubagentDef pending = def(EXPERT_ID).status("pending").lock(0).build();
        pending.setLockVersion(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pending);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(0))).thenReturn(1);

        svc.review(TENANT, REVIEWER, EXPERT_ID, new AssistantExpertReviewBo("approve", null, 0));

        verify(defMapper).approveExpert(any(), eq(0));
    }

    // ---- 2026-12-22 补：数据面审查席回修（编辑日志 / 中英混合名字的标识）----

    @Test
    void 编辑成功日志_新旧状态各打各的_不把新状态打两遍() {
        // 原先先把内存行的状态改成新状态、再拿它当旧状态打印，日志永远是 pending->pending
        ch.qos.logback.classic.Logger logger =
            (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AssistantExpertWriteService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> app =
            new ch.qos.logback.core.read.ListAppender<>();
        app.start();
        logger.addAppender(app);
        try {
            when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
                .thenReturn(def(EXPERT_ID).status("shared").lock(3).build());
            when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

            svc.update(TENANT, OWNER, false, EXPERT_ID, bo("合同助手", "人设", 3));

            assertThat(app.list).extracting(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                .anySatisfy(m -> assertThat(m).contains("status=shared->pending"));
        } finally {
            logger.detachAppender(app);
            app.stop();
        }
    }

    @Test
    void 新建_中英混合名字走随机slug_不从名字里剩下的几个字母推() {
        // 「周报v2助手」「合同v2助手」原先都从名字里剩下 "v2" 当标识，第二位直接 409「v2 已被占用，请更换名称」
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);

        svc.create(TENANT, OWNER, false, bo("周报v2助手", "人设", null));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getSlug()).matches("^agent-[0-9a-f]{6}$");
    }

    @Test
    void 编辑_改成中英混合名字_保持原标识不重算() {
        AssistantSubagentDef row = def(EXPERT_ID).slug("agent-1a2b3c").lock(3).build();
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        svc.update(TENANT, OWNER, false, EXPERT_ID, bo("周报v2助手", "人设", 3));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getSlug()).isEqualTo("agent-1a2b3c");
        verify(defMapper, never()).selectBySlug(any(), any());
    }

    @Test
    void 纯英文名字仍按名字推标识_中英混合的规则不误伤() {
        when(defMapper.selectBySlug(TENANT, "contract-helper")).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);

        svc.create(TENANT, OWNER, false, bo("Contract Helper", "人设", null));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getSlug()).isEqualTo("contract-helper");
    }

    // ---- 2026-12-22 专家图标：写路径（整值覆盖 / 非法 400 / 审核快照带 icon） ----

    private static AssistantExpertBo boWithIcon(String icon) {
        return new AssistantExpertBo("Helper", "办公效率", List.of("周报"), List.of("问法"),
            "一句话简介", "人设", null, "balanced", "custom", List.of("read_file"), true, 3, null, icon);
    }

    @Test
    void 新建_带合法图标落库并回显_lucide与emoji都接受() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);

        AssistantExpertDetailVo lucide = svc.create(TENANT, OWNER, true, boWithIcon("lucide:file-text"));
        assertThat(lucide.icon()).isEqualTo("lucide:file-text");

        AssistantExpertDetailVo emoji = svc.create(TENANT, OWNER, true, boWithIcon("📄"));
        assertThat(emoji.icon()).isEqualTo("📄");

        AssistantExpertDetailVo multiCodePoint = svc.create(TENANT, OWNER, true, boWithIcon("👨‍👩‍👧"));
        assertThat(multiCodePoint.icon()).isEqualTo("👨‍👩‍👧");

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(3)).insertExpert(cap.capture());
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getIcon)
            .containsExactly("lucide:file-text", "📄", "👨‍👩‍👧");
    }

    @Test
    void 新建_非法图标一律400且不写库() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        List<String> badIcons = List.of(
            "lucide:scale",
            "lucide:FILE-TEXT",
            "lucide:not-in-list",
            "lucide:" + "a".repeat(60),
            "a".repeat(65),
            "任意中文串",
            "<svg></svg>",
            "\u0001",
            "   ",
            "📄📄",
            " 📄",
            "👨‍👩‍👧\u200D");
        for (String bad : badIcons) {
            ServiceException e = catchService(() -> svc.create(TENANT, OWNER, true, boWithIcon(bad)));
            assertThat(e.getCode()).as("图标=%s", bad).isEqualTo(400);
        }
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 编辑_图标整值覆盖_改图标与清空_null与空串都清空() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(
            def(EXPERT_ID).status("draft").lock(3).icon("lucide:file-text").build(),
            def(EXPERT_ID).status("draft").lock(3).icon("lucide:file-text").build(),
            def(EXPERT_ID).status("draft").lock(3).icon("lucide:file-text").build());
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo set = svc.update(TENANT, OWNER, false, EXPERT_ID, boWithIcon("lucide:shield"));
        assertThat(set.icon()).isEqualTo("lucide:shield");

        AssistantExpertDetailVo clearedNull = svc.update(TENANT, OWNER, false, EXPERT_ID, boWithIcon(null));
        assertThat(clearedNull.icon()).isNull();

        AssistantExpertDetailVo clearedEmpty = svc.update(TENANT, OWNER, false, EXPERT_ID, boWithIcon(""));
        assertThat(clearedEmpty.icon()).isNull();

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(3)).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getIcon)
            .containsExactly("lucide:shield", null, null);
    }

    @Test
    void 编辑_非法图标400且不写库() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(EXPERT_ID).status("draft").lock(3).icon("lucide:file-text").build());

        for (String bad : List.of("lucide:scale", "lucide:FILE-TEXT", "lucide:" + "a".repeat(60),
            "a".repeat(65), "   ", "\u0001", "📄📄", "👨‍👩‍👧\u200D")) {
            ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
                boWithIcon(bad)));
            assertThat(e.getCode()).as("图标=%s", bad).isEqualTo(400);
        }
        verify(defMapper, never()).updateExpert(any(), any());
    }

    @Test
    void 编辑_已共享专家改图标后状态回pending() {
        AssistantSubagentDef row = def(EXPERT_ID).status("shared").lock(3).build();
        row.setIcon("lucide:file-text");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.update(TENANT, OWNER, false, EXPERT_ID, boWithIcon("lucide:shield"));

        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.icon()).isEqualTo("lucide:shield");
        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("pending");
        assertThat(cap.getValue().getIcon()).isEqualTo("lucide:shield");
    }

    @Test
    void 审核通过_快照JSON含icon且sha256与verify一致() {
        AssistantSubagentDef row = def(EXPERT_ID).status("pending").lock(5).version(1).build();
        row.setIcon("lucide:file-text");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);

        svc.review(TENANT, REVIEWER, EXPERT_ID, new AssistantExpertReviewBo("approve", null, 5));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(cap.capture(), eq(5));
        AssistantSubagentDef d = cap.getValue();
        String expectedJson = "{\"slug\":\"helper\",\"name\":\"旧名字\",\"color\":\"#2f5fd0\","
            + "\"description\":\"旧简介\",\"category\":\"办公效率\",\"tags\":[\"周报\"],"
            + "\"quickPrompts\":[\"问法\"],\"modelConfigId\":null,\"thinkTier\":\"fast\","
            + "\"toolsMode\":\"custom\",\"allowedTools\":[\"read_file\",\"grep_files\"],"
            + "\"systemPrompt\":\"旧人设\",\"injectConventions\":\"1\","
            + "\"icon\":\"lucide:file-text\"}";
        String expectedSha = "7cc03b180b06ad16b476c9f1ee59066d28fbd89a6f944e899f149e4fe2e3d6d2";
        assertThat(d.getPublishedSnapshot()).isEqualTo(expectedJson).contains("\"icon\":\"lucide:file-text\"");
        assertThat(d.getSnapshotSha256()).isEqualTo(expectedSha)
            .isEqualTo(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(d.getPublishedSnapshot())));
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(d.getPublishedSnapshot(), d.getSnapshotSha256());
        assertThat(snap.icon()).isEqualTo("lucide:file-text");
    }

    @Test
    void 审核通过_无icon专家保持旧格式规范JSON与旧sha256不变() {
        AssistantSubagentDef row = new AssistantSubagentDef();
        row.setId(EXPERT_ID);
        row.setTenantId(TENANT);
        row.setSlug("helper");
        row.setName("Helper");
        row.setColor("#2f5fd0");
        row.setDescription("desc");
        row.setCategory("cat");
        row.setTags("[\"t1\",\"t2\"]");
        row.setQuickPrompts("[\"q1\"]");
        row.setModelConfigId(21L);
        row.setThinkTier("deep");
        row.setToolsMode("custom");
        row.setAllowedTools("[\"read_file\"]");
        row.setSystemPrompt("你是助手");
        row.setInjectConventions("1");
        row.setPublishStatus("pending");
        row.setLockVersion(5);
        row.setVersion(1);
        row.setEnabled("1");
        row.setDelFlag("0");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(row);
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);

        svc.review(TENANT, REVIEWER, EXPERT_ID, new AssistantExpertReviewBo("approve", null, 5));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(cap.capture(), eq(5));
        String expectedJson = "{\"slug\":\"helper\",\"name\":\"Helper\",\"color\":\"#2f5fd0\","
            + "\"description\":\"desc\",\"category\":\"cat\",\"tags\":[\"t1\",\"t2\"],"
            + "\"quickPrompts\":[\"q1\"],\"modelConfigId\":21,\"thinkTier\":\"deep\","
            + "\"toolsMode\":\"custom\",\"allowedTools\":[\"read_file\"],"
            + "\"systemPrompt\":\"你是助手\",\"injectConventions\":\"1\"}";
        String expectedSha = "4810424c074dd2977c030d6ca675b100253c1eb594a94a5618f52e94f3d1d400";
        assertThat(cap.getValue().getPublishedSnapshot()).isEqualTo(expectedJson).doesNotContain("icon");
        assertThat(cap.getValue().getSnapshotSha256()).isEqualTo(expectedSha);
        assertThat(ExpertSnapshotCodec.verify(cap.getValue().getPublishedSnapshot(),
            cap.getValue().getSnapshotSha256()).icon()).isNull();
    }
}
