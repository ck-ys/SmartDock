package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.bo.AssistantSubagentDefBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentOverrideBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentToggleBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefListVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentOptionsVo;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 子智能体定义服务纯单测（WP-A，2026-12-19）：slug 校验、内置保护、工具白名单、
 * 模型归属校验、列表权限裁剪与选项契约。
 */
@Tag("local")
class AssistantSubagentDefServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 需要实体元数据；无 Spring 环境不自动建缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiConfig.class);
    }

    @BeforeEach
    void defaults() {
        when(aiConfigMapper.selectList(any())).thenReturn(List.of());
    }

    private AssistantSubagentDefService svc() {
        return new AssistantSubagentDefService(defMapper, aiConfigMapper);
    }

    private static AiConfig cfg(Long id, String modelName, String provider) {
        AiConfig c = new AiConfig();
        c.setConfigId(id);
        c.setTenantId(TENANT);
        c.setModelName(modelName);
        c.setProvider(provider);
        c.setEnabled("1");
        c.setUseType("CHAT");
        return c;
    }

    private static AssistantSubagentDef row(Long id, String slug, String name, String builtin,
                                            Long modelConfigId) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setSlug(slug);
        d.setName(name);
        d.setColor("#2f5fd0");
        d.setModelConfigId(modelConfigId);
        d.setThinkTier(null);
        d.setDescription("说明");
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setSystemPrompt("提示词正文");
        d.setInjectConventions("0");
        d.setEnabled("1");
        d.setBuiltin(builtin);
        d.setSort(0);
        d.setDelFlag("0");
        return d;
    }

    private static AssistantSubagentDefBo bo(String slug, String name, String thinkTier, Long modelConfigId,
                                             String toolsMode, List<String> allowedTools, String prompt) {
        return new AssistantSubagentDefBo(slug, name, "#2f5fd0", modelConfigId, thinkTier, "说明",
            toolsMode, allowedTools, prompt, false, true);
    }

    // ------------------------------------------------------------------

    @Test
    void slug正则与推导_合法与非法边界() {
        assertThat(AssistantSubagentDefService.isValidSlug("general-purpose")).isTrue();
        assertThat(AssistantSubagentDefService.isValidSlug("a_b-1")).isTrue();
        assertThat(AssistantSubagentDefService.isValidSlug("9abc")).isTrue();
        assertThat(AssistantSubagentDefService.isValidSlug("-bad")).isFalse();
        assertThat(AssistantSubagentDefService.isValidSlug("Bad")).isFalse();
        assertThat(AssistantSubagentDefService.isValidSlug("a b")).isFalse();
        assertThat(AssistantSubagentDefService.isValidSlug("a".repeat(49))).isFalse();
        assertThat(AssistantSubagentDefService.isValidSlug("")).isFalse();
        assertThat(AssistantSubagentDefService.isValidSlug(null)).isFalse();

        assertThat(AssistantSubagentDefService.suggestSlug("My Helper!!")).isEqualTo("my-helper");
        assertThat(AssistantSubagentDefService.suggestSlug("   ")).isNull();
        assertThat(AssistantSubagentDefService.suggestSlug("周报助手")).isNull();
        String longSlug = AssistantSubagentDefService.suggestSlug("A".repeat(60));
        assertThat(longSlug).hasSize(48);
        assertThat(AssistantSubagentDefService.isValidSlug(longSlug)).isTrue();

        String random = AssistantSubagentDefService.randomSlug();
        assertThat(random).startsWith("agent-");
        assertThat(AssistantSubagentDefService.isValidSlug(random)).isTrue();
    }

    @Test
    void 工具白名单_只放行安全带清单并去重_清单外拒绝() {
        assertThat(AssistantSubagentDefService.normalizeAllowedTools(
            List.of("read_file", "read_file", "web_search")))
            .containsExactly("read_file", "web_search");
        assertThat(AssistantSubagentDefService.normalizeAllowedTools(null)).isEmpty();
        for (String bad : List.of("execute", "doc_toolbox", "ask_user", "submit_plan", "save_memory",
            "convert_document", "dispatch_subagent")) {
            assertThatThrownBy(() -> AssistantSubagentDefService.normalizeAllowedTools(List.of(bad)))
                .as("工具 %s 不在子体安全带", bad)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        assertThat(AssistantSubagentDefService.parseAllowedTools("[\"read_file\",\"list_files\"]"))
            .containsExactly("read_file", "list_files");
        assertThat(AssistantSubagentDefService.parseAllowedTools("not-json")).isEmpty();
        assertThat(AssistantSubagentDefService.normalizeThinkTier(" balanced ")).isEqualTo("balanced");
        assertThat(AssistantSubagentDefService.normalizeThinkTier(" ")).isNull();
        assertThatThrownBy(() -> AssistantSubagentDefService.normalizeThinkTier("ultra"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void ensureBuiltins_缺哪个补哪个_已存在不覆盖() {
        when(defMapper.selectBySlug(TENANT, "general-purpose")).thenReturn(null);
        when(defMapper.selectBySlug(TENANT, "explore")).thenReturn(row(9L, "explore", "只读探索", "1", null));

        svc().ensureBuiltins(TENANT);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, times(1)).insertBuiltinIfAbsent(cap.capture());
        AssistantSubagentDef inserted = cap.getValue();
        assertThat(inserted.getSlug()).isEqualTo("general-purpose");
        assertThat(inserted.getTenantId()).isEqualTo(TENANT);
        assertThat(inserted.getBuiltin()).isEqualTo("1");
        assertThat(inserted.getSourceKind()).isEqualTo("builtin");
        assertThat(inserted.getEnabled()).isEqualTo("1");
        assertThat(inserted.getToolsMode()).isEqualTo("all");
        assertThat(inserted.getAllowedTools()).isEqualTo("[]");
        assertThat(inserted.getSystemPrompt()).isEqualTo("你是子智能体，只完成交给你的任务");
        assertThat(inserted.getId()).isNotNull();
        verify(defMapper, times(1)).insertBuiltinIfAbsent(any());
    }

    @Test
    void 内置保护_改名称等非允许字段400且不落库() {
        AssistantSubagentDef builtin = row(5L, "general-purpose", "通用执行", "1", null);
        when(defMapper.selectByIdTenant(TENANT, 5L)).thenReturn(builtin);

        AssistantSubagentDefBo changeName = new AssistantSubagentDefBo(null, "改名了", null, null, null,
            null, null, null, null, null, null);
        assertThatThrownBy(() -> svc().update(TENANT, USER, 5L, changeName))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(((ServiceException) e).getMessage()).isEqualTo(
                    "内置子智能体只能改模型、推理档和启用状态");
            });
        verify(defMapper, never()).updateDef(any());

        AssistantSubagentDefBo changePrompt = new AssistantSubagentDefBo(null, "通用执行", null, null,
            null, null, null, null, "新提示词", null, null);
        assertThatThrownBy(() -> svc().update(TENANT, USER, 5L, changePrompt))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        AssistantSubagentDefBo changeTools = new AssistantSubagentDefBo(null, "通用执行", null, null,
            null, null, "custom", List.of("read_file"), null, null, null);
        assertThatThrownBy(() -> svc().update(TENANT, USER, 5L, changeTools))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(defMapper, never()).updateDef(any());
    }

    @Test
    void 内置保护_仅允许改模型推理档启用_保存后返回完整Vo() {
        AssistantSubagentDef builtin = row(5L, "general-purpose", "通用执行", "1", null);
        when(defMapper.selectByIdTenant(TENANT, 5L)).thenReturn(builtin);
        when(aiConfigMapper.selectCount(any())).thenReturn(1L);
        when(defMapper.updateDef(any())).thenReturn(1);
        when(aiConfigMapper.selectList(any())).thenReturn(List.of(cfg(99L, "deepseek-v4", "DEEPSEEK")));

        AssistantSubagentDefBo allowed = new AssistantSubagentDefBo(null, "通用执行", null, 99L,
            "deep", null, null, null, null, null, false);
        AssistantSubagentDefVo vo = svc().update(TENANT, USER, 5L, allowed);

        assertThat(vo.id()).isEqualTo(5L);
        assertThat(vo.name()).isEqualTo("通用执行");
        assertThat(vo.modelConfigId()).isEqualTo(99L);
        assertThat(vo.modelName()).isEqualTo("deepseek-v4");
        assertThat(vo.thinkTier()).isEqualTo("deep");
        assertThat(vo.enabled()).isFalse();
        assertThat(vo.builtin()).isTrue();
        assertThat(vo.systemPrompt()).isEqualTo("提示词正文");
        verify(defMapper).updateDef(any());
    }

    @Test
    void 内置保护_删除400_自定义逻辑删() {
        when(defMapper.selectByIdTenant(TENANT, 5L)).thenReturn(row(5L, "general-purpose", "通用执行", "1", null));
        when(defMapper.selectByIdTenant(TENANT, 6L)).thenReturn(row(6L, "weekly", "周报", "0", null));

        assertThatThrownBy(() -> svc().delete(TENANT, USER, 5L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(((ServiceException) e).getMessage()).isEqualTo("内置子智能体不能删除");
            });
        verify(defMapper, never()).softDelete(eq(TENANT), eq(5L), any());

        when(defMapper.softDelete(TENANT, 6L, USER)).thenReturn(1);
        svc().delete(TENANT, USER, 6L);
        verify(defMapper).softDelete(TENANT, 6L, USER);
    }

    @Test
    void 新建_成功写入并返回完整DefVo() {
        when(defMapper.selectBySlug(TENANT, "weekly")).thenReturn(null);
        when(defMapper.insertDef(any())).thenReturn(1);
        AssistantSubagentDefBo bo = bo("weekly", "周报助手", "fast", null, "custom",
            List.of("read_file", "web_search"), "你负责写周报");
        AssistantSubagentDefVo vo = svc().create(TENANT, USER, bo);

        assertThat(vo.slug()).isEqualTo("weekly");
        assertThat(vo.name()).isEqualTo("周报助手");
        assertThat(vo.color()).isEqualTo("#2f5fd0");
        assertThat(vo.thinkTier()).isEqualTo("fast");
        assertThat(vo.toolsMode()).isEqualTo("custom");
        assertThat(vo.allowedTools()).containsExactly("read_file", "web_search");
        assertThat(vo.systemPrompt()).isEqualTo("你负责写周报");
        assertThat(vo.enabled()).isTrue();
        assertThat(vo.builtin()).isFalse();
        assertThat(vo.canEdit()).isTrue();
        assertThat(vo.sort()).isZero();

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertDef(cap.capture());
        AssistantSubagentDef saved = cap.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getBuiltin()).isEqualTo("0");
        assertThat(saved.getDelFlag()).isEqualTo("0");
        assertThat(saved.getAllowedTools()).isEqualTo("[\"read_file\",\"web_search\"]");
        assertThat(saved.getCreateBy()).isEqualTo(USER);
        assertThat(saved.getSort()).isZero();
    }

    @Test
    void 新建_显式内置slug一律409且不落库() {
        // 内置行还没被 ensureBuiltins 种下（selectBySlug 返回 null）时也必须挡住，否则自定义会抢占内置标识
        for (String builtin : List.of(AssistantSubagentDefService.BUILTIN_GENERAL_PURPOSE,
            AssistantSubagentDefService.BUILTIN_EXPLORE)) {
            assertThatThrownBy(() -> svc().create(TENANT, USER,
                bo(builtin, "冒名顶替", null, null, null, null, null)))
                .as("显式使用内置标识 %s 必须拒绝", builtin)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    ServiceException se = (ServiceException) e;
                    assertThat(se.getCode()).isEqualTo(409);
                    assertThat(se.getMessage()).contains("内置").contains(builtin);
                });
        }
        verify(defMapper, never()).insertDef(any());
    }

    @Test
    void 新建_按名称自动推导出内置slug时回落随机标识() {
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);
        when(defMapper.insertDef(any())).thenReturn(1);

        for (String name : List.of("Explore", "General Purpose")) {
            AssistantSubagentDefVo vo = svc().create(TENANT, USER,
                bo(null, name, null, null, null, null, null));
            assertThat(vo.slug())
                .as("名称 %s 推导出的内置 slug 不能占用", name)
                .isNotIn(AssistantSubagentDefService.BUILTIN_GENERAL_PURPOSE,
                    AssistantSubagentDefService.BUILTIN_EXPLORE)
                .startsWith("agent-");
        }
    }

    @Test
    void 更新自定义_改成内置slug一律409且不落库() {
        AssistantSubagentDef custom = row(11L, "weekly", "周报助手", "0", null);
        when(defMapper.selectByIdTenant(TENANT, 11L)).thenReturn(custom);
        for (String builtin : List.of(AssistantSubagentDefService.BUILTIN_EXPLORE,
            AssistantSubagentDefService.BUILTIN_GENERAL_PURPOSE)) {
            AssistantSubagentDefBo changeSlug = new AssistantSubagentDefBo(builtin, null, null, null, null,
                null, null, null, null, null, null);
            assertThatThrownBy(() -> svc().update(TENANT, USER, 11L, changeSlug))
                .as("更新为内置标识 %s 必须拒绝", builtin)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    ServiceException se = (ServiceException) e;
                    assertThat(se.getCode()).isEqualTo(409);
                    assertThat(se.getMessage()).contains("内置").contains(builtin);
                });
        }
        verify(defMapper, never()).updateDef(any());
    }

    @Test
    void 新建_缺省slug由名称推导_中文名回落随机agent前缀() {
        when(defMapper.selectBySlug(anyString(), anyString())).thenReturn(null);
        when(defMapper.insertDef(any())).thenReturn(1);

        AssistantSubagentDefVo derived = svc().create(TENANT, USER,
            bo(null, "Weekly Report", null, null, null, null, null));
        assertThat(derived.slug()).isEqualTo("weekly-report");
        assertThat(derived.toolsMode()).isEqualTo("all");
        assertThat(derived.allowedTools()).isEmpty();
        assertThat(derived.systemPrompt()).isEmpty();
        assertThat(derived.thinkTier()).isNull();

        AssistantSubagentDefVo random = svc().create(TENANT, USER,
            bo(null, "周报助手", null, null, null, null, null));
        assertThat(random.slug()).startsWith("agent-");
        assertThat(AssistantSubagentDefService.isValidSlug(random.slug())).isTrue();
    }

    @Test
    void 新建_校验失败一律400或409且不写库() {
        when(defMapper.selectBySlug(TENANT, "taken")).thenReturn(row(1L, "taken", "已存在", "0", null));
        when(defMapper.selectBySlug(TENANT, "ok")).thenReturn(null);

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("taken", "撞名", null, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("-bad", "坏标识", null, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "x".repeat(41), null, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", "ultra", null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", null, null, "weird", null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", null, null, null, List.of("execute"), null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", null, null, null, null, "x".repeat(8001))))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        // modelConfigId 非本租户可用 CHAT 行
        when(aiConfigMapper.selectCount(any())).thenReturn(0L);
        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", null, 77L, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(((ServiceException) e).getMessage()).contains("本租户可用");
            });
        verify(defMapper, never()).insertDef(any());

        // 并发撞唯一索引：insertDef 返回 0 → 409；DuplicateKey 也映射 409
        when(defMapper.insertDef(any())).thenReturn(0);
        assertThatThrownBy(() -> svc().create(TENANT, USER,
            bo("ok", "名字", null, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    @Test
    void 列表_无编辑权隐藏提示词_按custom与builtin分组并解析可用模型名() {
        AssistantSubagentDef custom = row(11L, "weekly", "周报助手", "0", 21L);
        custom.setSystemPrompt("自定义提示词");
        custom.setInjectConventions("1");
        custom.setAllowedTools("[\"web_search\"]");
        AssistantSubagentDef builtin = row(12L, "general-purpose", "通用执行", "1", null);
        AssistantSubagentDef missingModel = row(13L, "stale", "失效模型", "0", 99L);
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(builtin);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(custom, builtin, missingModel));
        when(aiConfigMapper.selectList(any())).thenReturn(List.of(cfg(21L, "m21", "P")));

        AssistantSubagentDefListVo memberView = svc().list(TENANT, false);
        assertThat(memberView.custom()).hasSize(2);
        assertThat(memberView.builtin()).hasSize(1);
        AssistantSubagentDefVo c0 = memberView.custom().get(0);
        assertThat(c0.systemPrompt()).isNull();
        assertThat(c0.canEdit()).isFalse();
        assertThat(c0.modelName()).isEqualTo("m21");
        assertThat(c0.allowedTools()).containsExactly("web_search");
        assertThat(c0.injectConventions()).isTrue();
        assertThat(c0.enabled()).isTrue();
        assertThat(c0.builtin()).isFalse();
        assertThat(memberView.custom().get(1).modelName()).isNull();
        assertThat(memberView.builtin().get(0).builtin()).isTrue();
        assertThat(memberView.builtin().get(0).systemPrompt()).isNull();
        verify(defMapper, never()).insertBuiltinIfAbsent(any());

        AssistantSubagentDefListVo adminView = svc().list(TENANT, true);
        assertThat(adminView.custom().get(0).systemPrompt()).isEqualTo("自定义提示词");
        assertThat(adminView.custom().get(0).canEdit()).isTrue();
        assertThat(adminView.builtin().get(0).systemPrompt()).isEqualTo("提示词正文");
    }

    @Test
    void 补种内置定义SQL显式写source_kind为builtin() throws Exception {
        Insert insert = AssistantSubagentDefMapper.class
            .getMethod("insertBuiltinIfAbsent", AssistantSubagentDef.class)
            .getAnnotation(Insert.class);
        String sql = String.join(" ", insert.value());
        assertThat(sql).contains("source_kind").contains("'builtin'");
    }

    @Test
    void 列表只回publishStatus为null的纯派活行_全null时结果与过滤前一致() {
        AssistantSubagentDef custom = row(11L, "weekly", "周报助手", "0", null);
        AssistantSubagentDef builtin = row(12L, "general-purpose", "通用执行", "1", null);
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(builtin);
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(custom, builtin));

        // 修订 2 回归：过滤前所有行 publish_status 均为 NULL，/defs 结果必须与旧行为完全一致
        AssistantSubagentDefListVo allNull = svc().list(TENANT, true);
        assertThat(allNull.custom()).hasSize(1);
        assertThat(allNull.custom().get(0).slug()).isEqualTo("weekly");
        assertThat(allNull.custom().get(0).name()).isEqualTo("周报助手");
        assertThat(allNull.custom().get(0).systemPrompt()).isEqualTo("提示词正文");
        assertThat(allNull.builtin()).hasSize(1);
        assertThat(allNull.builtin().get(0).slug()).isEqualTo("general-purpose");
        assertThat(allNull.builtin().get(0).builtin()).isTrue();

        AssistantSubagentDef expertShared = row(21L, "contract-review", "合同审阅", "1", null);
        expertShared.setPublishStatus("shared");
        AssistantSubagentDef expertDraft = row(22L, "draft-x", "草稿专家", "0", null);
        expertDraft.setPublishStatus("draft");
        when(defMapper.selectByTenant(TENANT))
            .thenReturn(List.of(custom, builtin, expertShared, expertDraft));

        AssistantSubagentDefListVo mixed = svc().list(TENANT, true);
        assertThat(mixed.custom()).extracting(AssistantSubagentDefVo::slug).containsExactly("weekly");
        assertThat(mixed.builtin()).extracting(AssistantSubagentDefVo::slug)
            .containsExactly("general-purpose");
    }

    @Test
    void 选项_仅返回可用CHAT模型与安全带内八个工具() {
        when(aiConfigMapper.selectList(any())).thenReturn(List.of(cfg(21L, "m21", "DEEPSEEK")));

        AssistantSubagentOptionsVo vo = svc().options(TENANT);

        assertThat(vo.models()).hasSize(1);
        assertThat(vo.models().get(0).configId()).isEqualTo(21L);
        assertThat(vo.models().get(0).modelName()).isEqualTo("m21");
        assertThat(vo.models().get(0).provider()).isEqualTo("DEEPSEEK");
        assertThat(vo.models().get(0).label()).contains("m21").contains("DEEPSEEK");
        assertThat(vo.tools()).extracting(AssistantSubagentOptionsVo.ToolOption::name)
            .containsExactly("read_file", "grep_files", "glob_files", "list_files",
                "read_attachment", "write_file", "edit_file", "web_search");
        assertThat(vo.tools()).extracting(AssistantSubagentOptionsVo.ToolOption::name)
            .doesNotContain("execute", "doc_toolbox", "ask_user", "convert_document");
        assertThat(vo.tools().get(0).label()).isEqualTo("读文件");
        assertThat(vo.tools().get(0).group()).isEqualTo("查询");
    }

    @Test
    void 选项_专家工具清单比子体多一个文档工具箱_子体清单仍不含它() {
        // 2026-12-22 复核：预置专家白名单含 doc_toolbox（板上文件类工具口径），但子体安全带清单不含它——
        // 专家表单必须拿 expertTools，不能拿子体清单当全部（否则预置专家编辑保存被写入口 400 拦掉）
        when(aiConfigMapper.selectList(any())).thenReturn(List.of());
        AssistantSubagentOptionsVo vo = svc().options(TENANT);
        assertThat(vo.expertTools()).extracting(AssistantSubagentOptionsVo.ToolOption::name)
            .containsExactly("read_file", "grep_files", "glob_files", "list_files", "doc_toolbox",
                "read_attachment", "write_file", "edit_file", "web_search");
        assertThat(vo.tools()).extracting(AssistantSubagentOptionsVo.ToolOption::name).doesNotContain("doc_toolbox");
    }

    @Test
    void 专家工具白名单_接受文档工具箱_拒绝子体都不支持的工具() {
        assertThat(AssistantSubagentDefService.normalizeExpertAllowedTools(
            List.of("read_file", " doc_toolbox ", "read_file")))
            .containsExactly("read_file", "doc_toolbox");
        assertThatThrownBy(() -> AssistantSubagentDefService.normalizeExpertAllowedTools(List.of("execute")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        // 子体口径不变：仍拒绝 doc_toolbox
        assertThatThrownBy(() -> AssistantSubagentDefService.normalizeAllowedTools(List.of("doc_toolbox")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 启停与覆盖_写库并返回完整Vo_参数缺失400() {
        AssistantSubagentDef custom = row(11L, "weekly", "周报助手", "0", null);
        when(defMapper.selectByIdTenant(TENANT, 11L)).thenReturn(custom);
        when(defMapper.updateEnabled(TENANT, 11L, "0", USER)).thenReturn(1);
        AssistantSubagentDefVo toggled = svc().toggle(TENANT, USER, 11L,
            new AssistantSubagentToggleBo(false));
        assertThat(toggled.enabled()).isFalse();
        verify(defMapper).updateEnabled(TENANT, 11L, "0", USER);

        assertThatThrownBy(() -> svc().toggle(TENANT, USER, 11L, new AssistantSubagentToggleBo(null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        when(aiConfigMapper.selectCount(any())).thenReturn(1L);
        when(defMapper.updateOverride(TENANT, 11L, 33L, "balanced", USER)).thenReturn(1);
        when(aiConfigMapper.selectList(any())).thenReturn(List.of(cfg(33L, "m33", "MINIMAX")));
        AssistantSubagentDefVo overridden = svc().override(TENANT, USER, 11L,
            new AssistantSubagentOverrideBo(33L, "balanced"));
        assertThat(overridden.modelConfigId()).isEqualTo(33L);
        assertThat(overridden.modelName()).isEqualTo("m33");
        assertThat(overridden.thinkTier()).isEqualTo("balanced");
        verify(defMapper).updateOverride(TENANT, 11L, 33L, "balanced", USER);

        reset(defMapper);
        reset(aiConfigMapper);
        when(aiConfigMapper.selectList(any())).thenReturn(List.of());
        when(defMapper.selectByIdTenant(TENANT, 11L)).thenReturn(custom);
        when(defMapper.updateOverride(TENANT, 11L, null, null, USER)).thenReturn(1);
        AssistantSubagentDefVo cleared = svc().override(TENANT, USER, 11L,
            new AssistantSubagentOverrideBo(null, null));
        assertThat(cleared.modelConfigId()).isNull();
        assertThat(cleared.thinkTier()).isNull();
        verify(defMapper).updateOverride(TENANT, 11L, null, null, USER);
        verify(aiConfigMapper, never()).selectCount(any());
    }
}
