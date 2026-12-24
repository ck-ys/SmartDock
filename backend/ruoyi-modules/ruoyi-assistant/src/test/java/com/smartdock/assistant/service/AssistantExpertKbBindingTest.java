package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.KbBindingCodec;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WP3 专家知识来源绑定写路径 / 详情回显 / 重审状态机单测。
 *
 * <p>覆盖：合法绑定规范落库与回显、清空语义（null / enabled=false / 空 kbIds）、
 * 连接不存在 / 跨租户 / 停用 / provider 不可用 / kbId 越界 / 边界与类型非法一律 400、
 * shared / disabled 改绑定后回 pending 重审。</p>
 */
@Tag("local")
class AssistantExpertKbBindingTest {

    private static final String TENANT = "t1";
    private static final Long OWNER = 7L;
    private static final Long EXPERT_ID = 88L;
    private static final long CONN_ID = 123L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AssistantKbConnectionService kbConnectionService = mock(AssistantKbConnectionService.class);
    private final AssistantKbProviderRegistry kbProviderRegistry = mock(AssistantKbProviderRegistry.class);
    private final AssistantExpertWriteService svc = new AssistantExpertWriteService(
        defMapper, reviewMapper, aiConfigMapper, kbConnectionService, kbProviderRegistry);

    private static final String VALID_BINDING =
        "{\"connectionId\":123,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}";
    private static final String VALID_CANONICAL =
        "{\"connectionId\":123,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}";

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiConfig.class);
    }

    @BeforeEach
    void setUp() {
        KbConnection conn = conn(CONN_ID, "WEKNORA", "1");
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(conn);
        when(kbConnectionService.allowedKbIds(conn)).thenReturn(List.of("kb-1", "kb-2"));
        when(kbProviderRegistry.requireAvailable("WEKNORA")).thenReturn(mock(
            com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider.class));
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpert(any())).thenReturn(1);
    }

    private static KbConnection conn(long id, String provider, String enabled) {
        KbConnection c = new KbConnection();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setProvider(provider);
        c.setEnabled(enabled);
        return c;
    }

    private static JsonNode json(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static AssistantExpertBo bo(JsonNode kbBinding) {
        return bo(kbBinding, null);
    }

    private static AssistantExpertBo bo(JsonNode kbBinding, Integer lockVersion) {
        return new AssistantExpertBo("KbHelper", "办公效率", List.of(), List.of(), "简介", "人设",
            null, "balanced", "all", List.of(), true, lockVersion, null, null, kbBinding);
    }

    private static AssistantSubagentDef row(String status, String kbBinding) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("kbhelper");
        d.setName("KbHelper");
        d.setColor("#2f5fd0");
        d.setCategory("办公效率");
        d.setTags("[]");
        d.setQuickPrompts("[]");
        d.setDescription("简介");
        d.setSystemPrompt("人设");
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setInjectConventions("1");
        d.setEnabled("disabled".equals(status) ? "0" : "1");
        d.setBuiltin("0");
        d.setDelFlag("0");
        d.setPublishStatus(status);
        d.setOwnerId(OWNER);
        d.setSourceKind("manual");
        d.setVersion(2);
        d.setLockVersion(3);
        d.setKbBinding(kbBinding);
        return d;
    }

    private static ServiceException catchService(Runnable action) {
        try {
            action.run();
        } catch (ServiceException e) {
            return e;
        }
        throw new AssertionError("预期抛出 ServiceException");
    }

    // ---------------------------------------------------------------- 落库与回显

    @Test
    void 新建_合法绑定规范落库并随详情回显() {
        AssistantExpertDetailVo vo = svc.create(TENANT, OWNER, false, bo(json(VALID_BINDING)));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getKbBinding()).isEqualTo(VALID_CANONICAL);
        assertThat(vo.kbBinding()).isNotNull();
        assertThat(vo.kbBinding().connectionId()).isEqualTo(CONN_ID);
        assertThat(vo.kbBinding().kbIds()).containsExactly("kb-1", "kb-2");
        assertThat(vo.kbBinding().topK()).isEqualTo(5);
        assertThat(vo.kbBinding().scoreThreshold()).isEqualTo(0.3);
        assertThat(vo.kbBinding().failurePolicy()).isEqualTo("DEGRADE");
        assertThat(vo.kbBinding().enabled()).isTrue();
        // 规范顺序固定（前端旧键序/默认值也统一成同一份）
        String shuffled = "{\"enabled\":true,\"failurePolicy\":\"DEGRADE\",\"scoreThreshold\":0.3,"
            + "\"topK\":5,\"kbIds\":[\"kb-1\",\"kb-2\"],\"connectionId\":123}";
        svc.create(TENANT, OWNER, false, bo(json(shuffled)));
        ArgumentCaptor<AssistantSubagentDef> cap2 = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(2)).insertExpert(cap2.capture());
        assertThat(cap2.getAllValues().get(1).getKbBinding()).isEqualTo(VALID_CANONICAL);
    }

    @Test
    void 新建_null停用空库都归一为无知识来源_不写列() {
        svc.create(TENANT, OWNER, false, bo(null));
        svc.create(TENANT, OWNER, false, bo(JSON.nullNode()));
        svc.create(TENANT, OWNER, false, bo(json(
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"enabled\":false}")));
        svc.create(TENANT, OWNER, false, bo(json(
            "{\"connectionId\":123,\"kbIds\":[],\"enabled\":true}")));
        // 只带清空意图的最小形状也按清空处理（不要求 connectionId 等齐全）
        svc.create(TENANT, OWNER, false, bo(json("{\"enabled\":false}")));
        svc.create(TENANT, OWNER, false, bo(json("{\"kbIds\":[]}")));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, org.mockito.Mockito.times(6)).insertExpert(cap.capture());
        assertThat(cap.getAllValues()).extracting(AssistantSubagentDef::getKbBinding)
            .containsOnlyNulls();
        // 非生效绑定不查连接、不查 provider
        verify(kbConnectionService, never()).findConnection(anyString(), any());
    }

    @Test
    void 详情回显_库内非法或空值按无知识来源_成员共享详情带回绑定() {
        AssistantSubagentDef valid = row("shared", VALID_CANONICAL);
        AssistantExpertDetailVo detail = AssistantExpertService.toDetailVo(valid, OWNER, true, null, null);
        assertThat(detail.kbBinding()).isNotNull();
        assertThat(detail.kbBinding().connectionId()).isEqualTo(CONN_ID);

        AssistantSubagentDef memberView = row("shared", VALID_CANONICAL);
        AssistantExpertDetailVo member = AssistantExpertService.toDetailVo(memberView, 999L, false, null, null);
        assertThat(member.kbBinding()).isNotNull();
        assertThat(member.kbBinding().kbIds()).containsExactly("kb-1", "kb-2");

        assertThat(AssistantExpertService.toDetailVo(row("shared", null), OWNER, true, null, null).kbBinding())
            .isNull();
        assertThat(AssistantExpertService.toDetailVo(row("shared", "not-json"), OWNER, true, null, null).kbBinding())
            .isNull();
        assertThat(AssistantExpertService.toDetailVo(row("shared",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":99}"), OWNER, true, null, null).kbBinding())
            .isNull();
    }

    // ---------------------------------------------------------------- 校验（一律 400 且不写库）

    @Test
    void 新建_连接不存在或跨租户一律400不写库() {
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(null);
        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, false, bo(json(VALID_BINDING))));
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("连接");
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_连接已停用一律400不写库() {
        KbConnection disabled = conn(CONN_ID, "WEKNORA", "0");
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(disabled);
        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, false, bo(json(VALID_BINDING))));
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("停用");
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_provider不可用一律400不写库() {
        KbConnection other = conn(CONN_ID, "RAGFLOW", "1");
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(other);
        when(kbProviderRegistry.requireAvailable("RAGFLOW"))
            .thenThrow(new ServiceException("该知识库类型暂未支持：RAGFlow", 400));

        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, false, bo(json(VALID_BINDING))));
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("暂未支持");
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_kbId超出允许范围一律400不写库() {
        KbConnection conn = conn(CONN_ID, "WEKNORA", "1");
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(conn);
        when(kbConnectionService.allowedKbIds(conn)).thenReturn(List.of("kb-1"));
        ServiceException e = catchService(() -> svc.create(TENANT, OWNER, false, bo(json(VALID_BINDING))));
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("kb-2");
        verify(defMapper, never()).insertExpert(any());
    }

    @Test
    void 新建_字符串数字connectionId被接受并规范化为数字落库() {
        AssistantExpertDetailVo vo = svc.create(TENANT, OWNER, false, bo(json(
            "{\"connectionId\":\"123\",\"kbIds\":[\"kb-1\"],\"failurePolicy\":\"BLOCK\"}")));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).insertExpert(cap.capture());
        assertThat(cap.getValue().getKbBinding())
            .contains("\"connectionId\":123,")
            .doesNotContain("\"connectionId\":\"123\"");
        assertThat(vo.kbBinding()).isNotNull();
        assertThat(vo.kbBinding().connectionId()).isEqualTo(CONN_ID);
        verify(kbConnectionService).findConnection(TENANT, CONN_ID);
    }

    @Test
    void 新建_边界与类型非法一律400不写库() {
        List<String> bad = List.of(
            // connectionId
            "{\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":0,\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":-1,\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"123abc\",\"kbIds\":[\"kb-1\"]}",
            "{\"connectionId\":\"1.5\",\"kbIds\":[\"kb-1\"]}",
            // kbIds 类型
            "{\"connectionId\":123,\"kbIds\":\"kb-1\"}",
            "{\"connectionId\":123,\"kbIds\":[123]}",
            // topK 边界 / 类型
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":0}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":11}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":5.5}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":\"5\"}",
            // 阈值边界 / 类型
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"scoreThreshold\":-0.1}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"scoreThreshold\":1.1}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"scoreThreshold\":\"0.3\"}",
            // 策略 / enabled 类型
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"failurePolicy\":\"RETRY\"}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"enabled\":\"true\"}",
            "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"enabled\":1}",
            // 非对象
            "[]",
            "\"text\"");
        for (String raw : bad) {
            ServiceException e = catchService(() -> svc.create(TENANT, OWNER, false, bo(json(raw))));
            assertThat(e.getCode()).as("配置=%s", raw).isEqualTo(400);
        }
        verify(defMapper, never()).insertExpert(any());
    }

    // ---------------------------------------------------------------- 编辑与重审状态机

    @Test
    void 编辑_shared改绑定后回pending重审_旧快照字段不动() {
        AssistantSubagentDef existing = row("shared", null);
        existing.setPublishedSnapshot("{\"old\":1}");
        existing.setSnapshotSha256("old-sha");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(existing);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.update(TENANT, OWNER, false, EXPERT_ID, bo(json(VALID_BINDING), 3));

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        AssistantSubagentDef updated = cap.getValue();
        assertThat(updated.getKbBinding()).isEqualTo(VALID_CANONICAL);
        assertThat(updated.getPublishStatus()).isEqualTo("pending");
        assertThat(updated.getPublishedSnapshot()).isEqualTo("{\"old\":1}");
        assertThat(updated.getSnapshotSha256()).isEqualTo("old-sha");
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.kbBinding()).isNotNull();
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 编辑_disabled改绑定后同样回pending_清空绑定也生效() {
        AssistantSubagentDef existing = row("disabled", VALID_CANONICAL);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(existing);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        AssistantExpertDetailVo vo = svc.update(TENANT, OWNER, false, EXPERT_ID, bo(null, 3));
        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getKbBinding()).isNull();
        assertThat(cap.getValue().getPublishStatus()).isEqualTo("pending");
        assertThat(vo.kbBinding()).isNull();
        assertThat(vo.publishStatus()).isEqualTo("pending");
    }

    @Test
    void 编辑_请求未携带icon与kbBinding时保留旧值() {
        AssistantSubagentDef existing = row("shared", VALID_CANONICAL);
        existing.setIcon("lucide:star");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(existing);
        when(defMapper.updateExpert(any(), eq(3))).thenReturn(1);

        svc.update(TENANT, OWNER, false, EXPERT_ID, bo(null, 3), false, false);

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).updateExpert(cap.capture(), eq(3));
        assertThat(cap.getValue().getIcon()).isEqualTo("lucide:star");
        assertThat(cap.getValue().getKbBinding()).isEqualTo(VALID_CANONICAL);
    }

    @Test
    void 编辑_非法绑定400不更新_旧绑定不被覆盖() {
        AssistantSubagentDef existing = row("shared", VALID_CANONICAL);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(existing);
        ServiceException e = catchService(() -> svc.update(TENANT, OWNER, false, EXPERT_ID,
            bo(json("{\"connectionId\":123,\"kbIds\":[\"kb-x\"],\"topK\":5}"), 3)));
        assertThat(e.getCode()).isEqualTo(400);
        verify(defMapper, never()).updateExpert(any(), org.mockito.ArgumentMatchers.anyInt());
    }
}
