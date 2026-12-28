package com.smartdock.assistant.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.domain.vo.AssistantExpertListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审慎专家边界门卫（本批 W3）：
 * submit / 审核通过 / 会话绑定 / 快照装配四条路径在 {@code kb_enforced=1} 时强制
 * 「有效绑定 + BLOCK + 连接可查启用 + kbIds 在 allowedKbIds 内」，失败统一人话 400 并记
 * {@code [CautiousGuard]} deny；存量 {@code kb_enforced=0} 不拦；VO 回填 cautious / kbEnforced /
 * disclaimer / prohibited。
 */
@Tag("local")
class CautiousExpertGuardTest {

    private static final String TENANT = "t1";
    private static final Long OWNER = 7L;
    private static final Long EXPERT_ID = 88L;
    private static final long CONN_ID = 123L;
    private static final long DISABLED_CONN_ID = 124L;
    private static final long MISSING_CONN_ID = 999L;
    private static final String EXPECTED_MESSAGE =
        "审慎专家必须绑定知识库，并选择「知识库不可用时拒绝回答」";
    private static final String VALID_BLOCK =
        "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"BLOCK\",\"enabled\":true}";
    private static final String DEGRADE_BINDING =
        "{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final AssistantExpertPackageMapper packageMapper = mock(AssistantExpertPackageMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AssistantKbConnectionService kbConnectionService =
        mock(AssistantKbConnectionService.class);
    private final AssistantKbProviderRegistry kbProviderRegistry =
        mock(AssistantKbProviderRegistry.class);

    private final AssistantExpertWriteService writeService = new AssistantExpertWriteService(
        defMapper, reviewMapper, aiConfigMapper, kbConnectionService, kbProviderRegistry);
    private final AssistantExpertService expertService = new AssistantExpertService(
        defMapper, reviewMapper, packageMapper, kbConnectionService);

    private Logger guardLogger;
    private ListAppender<ILoggingEvent> guardAppender;

    @BeforeEach
    void setUp() {
        KbConnection enabled = conn(CONN_ID, "1");
        KbConnection disabled = conn(DISABLED_CONN_ID, "0");
        when(kbConnectionService.findConnection(TENANT, CONN_ID)).thenReturn(enabled);
        when(kbConnectionService.findConnection(TENANT, DISABLED_CONN_ID)).thenReturn(disabled);
        when(kbConnectionService.findConnection(TENANT, MISSING_CONN_ID)).thenReturn(null);
        when(kbConnectionService.allowedKbIds(enabled)).thenReturn(List.of("kb-1", "kb-2"));
        when(kbConnectionService.allowedKbIds(disabled)).thenReturn(List.of("kb-1", "kb-2"));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.submitExpert(any(), anyInt())).thenReturn(1);
        when(defMapper.approveExpert(any(), anyInt())).thenReturn(1);
        when(defMapper.rejectExpert(any(), anyInt())).thenReturn(1);
        when(defMapper.selectUserNicknames(anyString(), anyList())).thenReturn(List.of());
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(new AssistantSubagentDef());

        guardLogger = (Logger) LoggerFactory.getLogger(AssistantExpertService.class);
        guardAppender = new ListAppender<>();
        guardAppender.start();
        guardLogger.addAppender(guardAppender);
    }

    @AfterEach
    void tearDown() {
        if (guardLogger != null && guardAppender != null) {
            guardLogger.detachAppender(guardAppender);
            guardAppender.stop();
        }
    }

    private static KbConnection conn(long id, String enabled) {
        KbConnection c = new KbConnection();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setProvider("WEKNORA");
        c.setEnabled(enabled);
        return c;
    }

    private static AssistantSubagentDef row(String status, String packageId, String kbEnforced,
                                            String kbBinding) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("cautious-expert");
        d.setName("审慎专家");
        d.setColor("#2f5fd0");
        d.setCategory("医疗健康");
        d.setTags("[]");
        d.setQuickPrompts("[]");
        d.setDescription("审慎描述");
        d.setSystemPrompt("你是审慎专家，仅作辅助参考");
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setInjectConventions("1");
        d.setEnabled("1");
        d.setBuiltin("0");
        d.setDelFlag("0");
        d.setPublishStatus(status);
        d.setOwnerId(OWNER);
        d.setSourceKind(packageId == null ? "manual" : "package");
        d.setPackageId(packageId);
        d.setPackageVersion(packageId == null ? null : "1.0.0");
        d.setVersion(2);
        d.setLockVersion(3);
        d.setKbEnforced(kbEnforced);
        d.setKbBinding(kbBinding);
        return d;
    }

    private String guardLogs() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : guardAppender.list) {
            String message = event.getFormattedMessage();
            if (message != null && message.contains("[CautiousGuard]")) {
                sb.append(message).append('\n');
            }
        }
        return sb.toString();
    }

    private static ServiceException catchService(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ServiceException e) {
            return e;
        }
    }

    // ------------------------------------------------------------------
    // 常量与原因码
    // ------------------------------------------------------------------

    @Test
    void 统一错误文案与工单逐字一致() {
        assertThat(AssistantExpertService.CAUTIOUS_KB_REQUIRED_MESSAGE)
            .isEqualTo(EXPECTED_MESSAGE);
    }

    @Test
    void 拒绝原因矩阵_覆盖缺失停用空库降级连接不可用与越界() {
        KbBinding valid = new KbBinding(CONN_ID, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_BLOCK, true);
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT, null, kbConnectionService))
            .isEqualTo("kb_binding_missing");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(CONN_ID, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_BLOCK, false),
            kbConnectionService)).isEqualTo("kb_binding_disabled");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(CONN_ID, List.of(), 5, 0.3, KbBinding.POLICY_BLOCK, true),
            kbConnectionService)).isEqualTo("kb_ids_empty");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(CONN_ID, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_DEGRADE, true),
            kbConnectionService)).isEqualTo("failure_policy_not_block");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(MISSING_CONN_ID, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_BLOCK, true),
            kbConnectionService)).isEqualTo("connection_unavailable");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(DISABLED_CONN_ID, List.of("kb-1"), 5, 0.3, KbBinding.POLICY_BLOCK, true),
            kbConnectionService)).isEqualTo("connection_disabled");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT,
            new KbBinding(CONN_ID, List.of("kb-x"), 5, 0.3, KbBinding.POLICY_BLOCK, true),
            kbConnectionService)).isEqualTo("kb_not_allowed");
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT, valid, kbConnectionService))
            .isNull();
        assertThat(AssistantExpertService.cautiousDenyReason(TENANT, valid, null))
            .isEqualTo("connection_unavailable");
    }

    // ------------------------------------------------------------------
    // 提交审核
    // ------------------------------------------------------------------

    @Test
    void 提交_审慎专家无绑定或非BLOCK一律400且不写审核日志_日志记deny且不含敏感内容() {
        AssistantSubagentDef missing = row("draft", "health-medical", "1", null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(missing);
        ServiceException e1 = catchService(() -> writeService.submit(TENANT, OWNER, true, EXPERT_ID));
        assertThat(e1).isNotNull();
        assertThat(e1.getCode()).isEqualTo(400);
        assertThat(e1.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=deny reason=kb_binding_missing");
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).submitExpert(any(), anyInt());

        AssistantSubagentDef degrade = row("draft", "health-medical", "1", DEGRADE_BINDING);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(degrade);
        ServiceException e2 = catchService(() -> writeService.submit(TENANT, OWNER, true, EXPERT_ID));
        assertThat(e2).isNotNull();
        assertThat(e2.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=failure_policy_not_block");
        assertThat(guardLogs()).doesNotContain("kb-1").doesNotContain("用于绑定测试的秘密文本");
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 提交_审慎专家有效BLOCK绑定通过_返回带cautious与kbEnforced的详情() {
        AssistantSubagentDef valid = row("draft", "health-medical", "1", VALID_BLOCK);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(valid);

        AssistantExpertDetailVo vo = writeService.submit(TENANT, OWNER, true, EXPERT_ID);

        verify(reviewMapper).insertReview(any());
        verify(defMapper).submitExpert(any(), eq(3));
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=allow reason=binding_ok");
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.kbEnforced()).isTrue();
        assertThat(vo.cautious()).isTrue();
        assertThat(vo.disclaimer()).isNotBlank();
        assertThat(vo.prohibited()).isNotEmpty();
    }

    @Test
    void 提交_存量kbEnforced为0或空不拦_即便无绑定() {
        AssistantSubagentDef legacyZero = row("draft", "health-medical", "0", null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(legacyZero);

        AssistantExpertDetailVo vo = writeService.submit(TENANT, OWNER, true, EXPERT_ID);
        assertThat(vo.kbEnforced()).isFalse();
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(guardLogs()).isEmpty();

        AssistantSubagentDef legacyNull = row("draft", "health-medical", null, null);
        legacyNull.setLockVersion(4);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(legacyNull);
        AssistantExpertDetailVo vo2 = writeService.submit(TENANT, OWNER, true, EXPERT_ID);
        assertThat(vo2.kbEnforced()).isFalse();
        assertThat(guardLogs()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 审核通过 / 驳回
    // ------------------------------------------------------------------

    @Test
    void 审核通过_审慎专家绑定不满足400且不写审核日志不执行更新() {
        AssistantSubagentDef pending = row("pending", "health-medical", "1", null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pending);

        ServiceException e = catchService(() -> writeService.review(TENANT, OWNER, true, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 3)));

        assertThat(e).isNotNull();
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=deny reason=kb_binding_missing");
        verify(reviewMapper, never()).insertReview(any());
        verify(defMapper, never()).approveExpert(any(), anyInt());
    }

    @Test
    void 审核通过_审慎专家有效BLOCK绑定通过_冻结快照带kbEnforced与kbBinding() throws Exception {
        AssistantSubagentDef pending = row("pending", "health-medical", "1", VALID_BLOCK);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pending);

        AssistantExpertDetailVo vo = writeService.review(TENANT, OWNER, true, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 3));

        ArgumentCaptor<AssistantSubagentDef> defCap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(defCap.capture(), eq(3));
        AssistantSubagentDef approved = defCap.getValue();
        assertThat(approved.getPublishedSnapshot()).contains("\"kbEnforced\":true")
            .contains("\"failurePolicy\":\"BLOCK\"");
        assertThat(approved.getSnapshotSha256()).isEqualTo(
            ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(approved.getPublishedSnapshot())));
        assertThat(vo.publishStatus()).isEqualTo("shared");
        assertThat(vo.kbEnforced()).isTrue();
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=allow reason=binding_ok");
    }

    @Test
    void 审核驳回_审慎专家无绑定仍允许驳回() {
        AssistantSubagentDef pending = row("pending", "health-medical", "1", null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pending);

        AssistantExpertDetailVo vo = writeService.review(TENANT, OWNER, true, EXPERT_ID,
            new AssistantExpertReviewBo("reject", "需先绑定知识库", 3));

        assertThat(vo.publishStatus()).isEqualTo("rejected");
        verify(reviewMapper).insertReview(any());
        verify(defMapper).rejectExpert(any(), eq(3));
        assertThat(guardLogs()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 会话绑定
    // ------------------------------------------------------------------

    @Test
    void 会话绑定_审慎专家缺绑定或越界均400_有效BLOCK放行并记allow() {
        AssistantSubagentDef missing = row("shared", "health-medical", "1", null);
        missing.setPublishedSnapshot("{\"slug\":\"cautious-expert\"}");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(missing);
        ServiceException e1 = catchService(() -> expertService.bindExpert(TENANT, EXPERT_ID));
        assertThat(e1).isNotNull();
        assertThat(e1.getCode()).isEqualTo(400);
        assertThat(e1.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=kb_binding_missing");

        String outOfRange = "{\"connectionId\":123,\"kbIds\":[\"kb-x\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"BLOCK\",\"enabled\":true}";
        AssistantSubagentDef badKb = row("shared", "health-medical", "1", outOfRange);
        badKb.setPublishedSnapshot("{\"slug\":\"cautious-expert\"}");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(badKb);
        ServiceException e2 = catchService(() -> expertService.bindExpert(TENANT, EXPERT_ID));
        assertThat(e2).isNotNull();
        assertThat(e2.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=kb_not_allowed");

        AssistantSubagentDef valid = row("shared", "health-medical", "1", VALID_BLOCK);
        valid.setPublishedSnapshot("{\"slug\":\"cautious-expert\"}");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(valid);
        assertThat(expertService.bindExpert(TENANT, EXPERT_ID)).isEqualTo(EXPERT_ID);
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=allow reason=binding_ok");
    }

    @Test
    void 会话绑定_存量kbEnforced为0不拦且不记guard日志() {
        AssistantSubagentDef legacy = row("shared", "health-medical", "0", null);
        legacy.setPublishedSnapshot("{\"slug\":\"cautious-expert\"}");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(legacy);

        assertThat(expertService.bindExpert(TENANT, EXPERT_ID)).isEqualTo(EXPERT_ID);
        assertThat(guardLogs()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 快照装配前 fail-closed
    // ------------------------------------------------------------------

    private static AssistantSubagentDef snapshotRow(String kbEnforced, String kbBinding) {
        AssistantSubagentDef d = row("shared", "health-medical", kbEnforced, kbBinding);
        String snapshot = ExpertSnapshotCodec.buildSnapshotJson(d);
        d.setPublishedSnapshot(snapshot);
        d.setSnapshotSha256(ExpertSnapshotCodec.sha256(snapshot));
        return d;
    }

    @Test
    void 快照装配_审慎快照有效绑定通过_运行时连接停用或绑定缺失则400() {
        AssistantSubagentDef valid = snapshotRow("1", VALID_BLOCK);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(valid);
        ExpertSnapshot snapshot = expertService.verifySnapshot(TENANT, EXPERT_ID);
        assertThat(snapshot.kbEnforced()).isTrue();
        assertThat(snapshot.kbBinding()).isNotNull();
        assertThat(guardLogs()).contains(
            "[CautiousGuard] tenant=t1 expert=88 action=allow reason=binding_ok");

        // 运行时连接被停用：装配前 fail-closed
        String disabledConnBinding = "{\"connectionId\":124,\"kbIds\":[\"kb-1\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"BLOCK\",\"enabled\":true}";
        AssistantSubagentDef disabled = snapshotRow("1", disabledConnBinding);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(disabled);
        ServiceException disabledError =
            catchService(() -> expertService.verifySnapshot(TENANT, EXPERT_ID));
        assertThat(disabledError).isNotNull();
        assertThat(disabledError.getCode()).isEqualTo(400);
        assertThat(disabledError.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=connection_disabled");

        // 快照带 kbEnforced=true 但无绑定（篡改或未绑定发布）：fail-closed
        AssistantSubagentDef missing = snapshotRow("1", null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(missing);
        ServiceException missingError =
            catchService(() -> expertService.verifySnapshot(TENANT, EXPERT_ID));
        assertThat(missingError).isNotNull();
        assertThat(missingError.getCode()).isEqualTo(400);
        assertThat(missingError.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=kb_binding_missing");
    }

    @Test
    void 快照装配_旧快照无kbEnforced键不拦且不记guard日志() {
        AssistantSubagentDef legacy = snapshotRow("0", null);
        assertThat(legacy.getPublishedSnapshot()).doesNotContain("kbEnforced");
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(legacy);

        ExpertSnapshot snapshot = expertService.verifySnapshot(TENANT, EXPERT_ID);
        assertThat(snapshot.kbEnforced()).isFalse();
        assertThat(guardLogs()).isEmpty();
    }

    // ------------------------------------------------------------------
    // VO 字段（列表 / 详情）
    // ------------------------------------------------------------------

    @Test
    void 详情与列表_按来源包回填cautious_kbEnforced_disclaimer_prohibited() {
        AssistantSubagentDef health = row("shared", "health-medical", "1", VALID_BLOCK);
        health.setId(88L);
        AssistantExpertDetailVo detail = AssistantExpertService.toDetailVo(health, OWNER, true,
            null, null);
        assertThat(detail.cautious()).isTrue();
        assertThat(detail.kbEnforced()).isTrue();
        assertThat(detail.disclaimer()).isNotBlank();
        assertThat(detail.prohibited()).isNotEmpty();

        AssistantSubagentDef finance = row("shared", "finance-accounting", null, null);
        finance.setId(89L);
        AssistantExpertDetailVo financeDetail = AssistantExpertService.toDetailVo(finance, OWNER,
            true, null, null);
        assertThat(financeDetail.cautious()).isTrue();
        assertThat(financeDetail.kbEnforced()).isFalse();
        assertThat(financeDetail.disclaimer()).isNotBlank();
        assertThat(financeDetail.prohibited()).isNotEmpty();

        AssistantSubagentDef manual = row("shared", null, null, null);
        manual.setId(90L);
        AssistantExpertDetailVo manualDetail = AssistantExpertService.toDetailVo(manual, OWNER,
            true, null, null);
        assertThat(manualDetail.cautious()).isFalse();
        assertThat(manualDetail.kbEnforced()).isFalse();
        assertThat(manualDetail.disclaimer()).isEmpty();
        assertThat(manualDetail.prohibited()).isEmpty();

        AssistantSubagentDef zip = row("shared", "my-zip-pack", "0", null);
        zip.setId(91L);
        AssistantExpertDetailVo zipDetail = AssistantExpertService.toDetailVo(zip, OWNER, true,
            null, null);
        assertThat(zipDetail.cautious()).isFalse();
        assertThat(zipDetail.kbEnforced()).isFalse();
        assertThat(zipDetail.disclaimer()).isEmpty();
        assertThat(zipDetail.prohibited()).isEmpty();

        // 列表 VO 至少带 cautious / kbEnforced
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(health, finance, manual, zip));
        AssistantExpertListVo list = expertService.listExperts(TENANT, false, true, null, null, null);
        List<AssistantExpertVo> items = list.items();
        assertThat(items).hasSize(4);
        AssistantExpertVo healthVo = items.stream().filter(v -> v.id().equals(88L)).findFirst()
            .orElseThrow();
        assertThat(healthVo.cautious()).isTrue();
        assertThat(healthVo.kbEnforced()).isTrue();
        AssistantExpertVo financeVo = items.stream().filter(v -> v.packageId() != null
            && v.packageId().equals("finance-accounting")).findFirst().orElseThrow();
        assertThat(financeVo.cautious()).isTrue();
        assertThat(financeVo.kbEnforced()).isFalse();
        AssistantExpertVo manualVo = items.stream().filter(v -> v.packageId() == null).findFirst()
            .orElseThrow();
        assertThat(manualVo.cautious()).isFalse();
        assertThat(manualVo.kbEnforced()).isFalse();
    }

    // ------------------------------------------------------------------
    // 编辑已发布审慎专家（深度审查 P1-1）：保存转待审核必须先过审慎门卫
    // ------------------------------------------------------------------

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static AssistantExpertBo editBo(Integer lockVersion, String kbBindingJson) {
        JsonNode binding = null;
        if (kbBindingJson != null) {
            try {
                binding = MAPPER.readTree(kbBindingJson);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return new AssistantExpertBo("审慎专家", "医疗健康", List.of(), List.of(),
            "审慎描述", "你是审慎专家，仅作辅助参考", null, "balanced", "all", List.of(),
            true, lockVersion, "#2f5fd0", null, binding);
    }

    @Test
    void 编辑_已发布审慎专家清空绑定或降级保存400且不落库() {
        AssistantSubagentDef shared = row("shared", "health-medical", "1", VALID_BLOCK);
        shared.setLockVersion(3);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(shared);
        when(defMapper.updateExpert(any(), anyInt())).thenReturn(1);

        ServiceException e = catchService(() -> writeService.update(TENANT, OWNER, true,
            EXPERT_ID, editBo(3, null)));
        assertThat(e).isNotNull();
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo(EXPECTED_MESSAGE);
        assertThat(guardLogs()).contains("action=deny reason=kb_binding_missing");
        verify(defMapper, never()).updateExpert(any(), anyInt());

        AssistantSubagentDef degrade = row("shared", "health-medical", "1", DEGRADE_BINDING);
        degrade.setLockVersion(3);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(degrade);
        ServiceException e2 = catchService(() -> writeService.update(TENANT, OWNER, true,
            EXPERT_ID, editBo(3, DEGRADE_BINDING)));
        assertThat(e2).isNotNull();
        assertThat(e2.getCode()).isEqualTo(400);
        assertThat(guardLogs()).contains("action=deny reason=failure_policy_not_block");
        verify(defMapper, never()).updateExpert(any(), anyInt());
    }

    @Test
    void 编辑_已发布审慎专家有效绑定仍可保存并转待审核() {
        AssistantSubagentDef shared = row("shared", "health-medical", "1", VALID_BLOCK);
        shared.setLockVersion(3);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(shared);
        when(defMapper.updateExpert(any(), anyInt())).thenReturn(1);

        AssistantExpertDetailVo vo = writeService.update(TENANT, OWNER, true, EXPERT_ID,
            editBo(3, VALID_BLOCK));
        assertThat(vo.publishStatus()).isEqualTo("pending");
        assertThat(vo.kbEnforced()).isTrue();
        verify(defMapper).updateExpert(any(), eq(3));
        assertThat(guardLogs()).contains("action=allow reason=binding_ok");
    }
}
