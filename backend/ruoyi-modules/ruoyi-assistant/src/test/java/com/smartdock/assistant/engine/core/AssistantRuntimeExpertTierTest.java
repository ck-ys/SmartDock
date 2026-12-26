package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.security.AssistantInputGuard;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import com.smartdock.assistant.service.AssistantModelSettingService;
import com.smartdock.assistant.service.AssistantSkillUsageService;
import com.smartdock.assistant.service.AssistantTitleService;
import com.smartdock.assistant.service.AssistantUserPrefService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.support.ExpertAssemblyPolicy;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.domain.AiConfig;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.agui.model.AguiMessage;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家模式一期的运行期三件事（2026-12-22 深层逻辑终审 R4 回修后补齐）：
 * <ol>
 *   <li>每一轮档位以绑定专家的快照为准；</li>
 *   <li>取快照这一步在「扣日回合 + 落用户消息 / RUNNING run」之后——失败必须先收尾 run 并退还回合，
 *       否则 run 零事件挂到 60 秒收割器、回合白扣、同会话期间被双 RUNNING 门挡住（P1-1）；</li>
 *   <li>装配指纹两端（工厂建侧 / resolver 比对侧）必须同源：专家钉了模型就按专家模型算（P1-2），
 *       专家快照段进指纹——重审通过出了新快照，绑定它的会话下一条消息整组换新版（P2-1）。</li>
 * </ol>
 */
@Tag("local")
class AssistantRuntimeExpertTierTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long EXPERT_ID = 88L;

    private static final AssistantUserQuotaService.BillingAwareLimits NON_CREDITS =
        new AssistantUserQuotaService.BillingAwareLimits(10, 0, false, false, null, false);
    private static final AssistantUserQuotaService.BillingAwareLimits CREDITS =
        new AssistantUserQuotaService.BillingAwareLimits(0, 0, false, true, "pro", false);

    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final AssistantExpertService expertService = mock(AssistantExpertService.class);
    private final AssistantDailyQuota dailyQuota = mock(AssistantDailyQuota.class);
    private final RunLedgerService runLedger = mock(RunLedgerService.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantModelFactory modelFactory = mock(AssistantModelFactory.class);

    private AssistantRuntimeContextResolver resolver() {
        AssistantRuntimeContextResolver r = new AssistantRuntimeContextResolver(
            mock(AssistantAdmissionGate.class),
            configService,
            mock(AssistantInputGuard.class),
            dailyQuota,
            runLedger,
            query,
            mock(AssistantUserQuotaService.class),
            mock(AssistantTitleService.class),
            mock(ThreadSessionManager.class),
            mock(AssistantModelSettingService.class),
            configService,
            modelFactory,
            mock(ConfigService.class),
            mock(com.smartdock.service.IAiSearchService.class),
            mock(AssistantPlanSignal.class),
            mock(AssistantSkillUsageService.class),
            mock(ModuleGate.class),
            mock(AssistantFullAccessTicketService.class));
        r.setExpertService(expertService);
        return r;
    }

    private static ExpertSnapshot snapshot(String thinkTier) {
        return new ExpertSnapshot("contract-review", "合同审阅", "#2f5fd0", "描述", "法务合规",
            List.of("合同"), List.of("问法"), null, thinkTier, "custom",
            List.of("read_file"), "人设", "0", null);
    }

    /** 指定模型 / 档位 / 工具范围 / 人设的快照（其它字段固定） */
    private static ExpertSnapshot snapshotOf(Long modelConfigId, String thinkTier, String toolsMode,
                                             List<String> allowedTools, String systemPrompt) {
        return new ExpertSnapshot("contract-review", "合同审阅", "#2f5fd0", "描述", "法务合规",
            List.of("合同"), List.of("问法"), modelConfigId, thinkTier, toolsMode,
            allowedTools, systemPrompt, "0", null);
    }

    private static AssistantConversation bound(Long expertId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(1L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-1");
        c.setExpertId(expertId);
        return c;
    }

    private static RunAgentInput inputWithRun(String threadId, String runId) {
        return RunAgentInput.builder()
            .threadId(threadId).runId(runId)
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of())
            .build();
    }

    private static AiConfig aiConfig(int contextWindow, int maxTokens) {
        AiConfig cfg = new AiConfig();
        cfg.setContextWindow(contextWindow);
        cfg.setMaxTokens(maxTokens);
        return cfg;
    }

    private static AssistantConfigService.EffectiveConfig tenantCfg() {
        return new AssistantConfigService.EffectiveConfig(true, true, 100, BigDecimal.ZERO, "1",
            1000, 10, "1", "Assistant", Map.of(), 100, Map.of());
    }

    /** 工厂建侧的落标公式（AssistantAgentFactory.create：按本轮真正生效的模型窗口算触发线） */
    private static String factorySideFingerprint(AssistantConfigService.EffectiveConfig cfg, AiConfig effectiveModel,
                                                 ExpertSnapshot snapshot) {
        return AssistantModelChoiceHolder.withExpertSegment(AssistantModelChoiceHolder.assemblyFingerprint(cfg,
            AssistantCompactionPolicy.deriveTriggerTokens(effectiveModel.getContextWindow(), effectiveModel.getMaxTokens()),
            false, 0L), ExpertAssemblyPolicy.assemblyKey(snapshot));
    }

    // ---------------------------------------------------------------- 档位

    @Test
    void effectiveThinkTier_快照档位非空优先_空则沿用请求上行值() {
        assertThat(AssistantRuntimeContextResolver.effectiveThinkTier("fast", "deep")).isEqualTo("deep");
        assertThat(AssistantRuntimeContextResolver.effectiveThinkTier(null, "balanced")).isEqualTo("balanced");
        assertThat(AssistantRuntimeContextResolver.effectiveThinkTier("fast", null)).isEqualTo("fast");
        assertThat(AssistantRuntimeContextResolver.effectiveThinkTier("fast", "  ")).isEqualTo("fast");
        assertThat(AssistantRuntimeContextResolver.effectiveThinkTier(null, null)).isNull();
    }

    @Test
    void 绑定专家且快照档位非空_每一轮都用快照档位覆盖请求上行值() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID)).thenReturn(snapshot("deep"));

        ExpertSnapshot used = resolver().applyExpertThinkTier(TENANT, "th-1", "fast", null, null);

        assertThat(AssistantThinkingTierHolder.get("th-1")).isEqualTo("deep");
        assertThat(used.thinkTier()).isEqualTo("deep");
        verify(expertService).verifySnapshot(TENANT, EXPERT_ID);
    }

    @Test
    void 绑定专家但快照档位为空_沿用请求上行值() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID)).thenReturn(snapshot(null));
        assertThat(resolver().applyExpertThinkTier(TENANT, "th-1", "fast", null, null).thinkTier()).isNull();
        assertThat(AssistantThinkingTierHolder.get("th-1")).isEqualTo("fast");

        when(expertService.verifySnapshot(TENANT, EXPERT_ID)).thenReturn(snapshot(" "));
        resolver().applyExpertThinkTier(TENANT, "th-1", "fast", null, null);
        assertThat(AssistantThinkingTierHolder.get("th-1")).isEqualTo("fast");
    }

    @Test
    void 未绑定专家或会话不存在_沿用请求上行值且不校验快照() {
        when(query.conversationByThread(TENANT, "th-plain")).thenReturn(bound(null));
        resolver().applyExpertThinkTier(TENANT, "th-plain", "fast", null, null);
        assertThat(AssistantThinkingTierHolder.get("th-plain")).isEqualTo("fast");

        when(query.conversationByThread(TENANT, "th-none")).thenReturn(null);
        assertThat(resolver().applyExpertThinkTier(TENANT, "th-none", null, null, null)).isNull();
        assertThat(AssistantThinkingTierHolder.get("th-none")).isEqualTo("balanced");

        verify(expertService, never()).verifySnapshot(any(), any());
    }

    @Test
    void 专家服务缺失或参数缺失_沿用请求上行值() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        AssistantRuntimeContextResolver noExpert = new AssistantRuntimeContextResolver(
            mock(AssistantAdmissionGate.class), configService,
            mock(AssistantInputGuard.class), mock(AssistantDailyQuota.class),
            mock(RunLedgerService.class), query, mock(AssistantUserQuotaService.class),
            mock(AssistantTitleService.class), mock(ThreadSessionManager.class),
            mock(AssistantModelSettingService.class), configService,
            modelFactory, mock(ConfigService.class),
            mock(com.smartdock.service.IAiSearchService.class), mock(AssistantPlanSignal.class),
            mock(AssistantSkillUsageService.class), mock(ModuleGate.class),
            mock(AssistantFullAccessTicketService.class));
        noExpert.applyExpertThinkTier(TENANT, "th-1", "fast", null, null);
        assertThat(AssistantThinkingTierHolder.get("th-1")).isEqualTo("fast");

        AssistantRuntimeContextResolver r = resolver();
        assertThat(r.boundExpertSnapshot(TENANT, "  ")).isNull();
        assertThat(r.boundExpertSnapshot(null, "th-1")).isNull();
        assertThat(r.boundExpertSnapshot(TENANT, null)).isNull();
        verify(expertService, never()).verifySnapshot(any(), any());
    }

    // ---------------------------------------------------------------- P1-1：取快照失败的收尾

    @Test
    void 取快照失败_先收尾本轮run并退还日回合_再原样抛出() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID))
            .thenThrow(new ServiceException("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员", 500));
        AssistantRun row = new AssistantRun();
        row.setTenantId(TENANT);
        row.setUserId(USER);
        when(runLedger.finalizeStalledRun(TENANT, "run-1")).thenReturn(List.of(row));

        assertThatThrownBy(() -> resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-1"), NON_CREDITS))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getMessage()).contains("快照校验失败"));

        // 这一步之前已经扣了日回合、落了 RUNNING run：必须条件收尾这个 run，并按收尾到的行退还
        verify(runLedger).finalizeStalledRun(TENANT, "run-1");
        verify(dailyQuota).refundTurn(TENANT, USER);
    }

    @Test
    void 积分订阅租户_取快照失败只收尾run_不退日回合() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID))
            .thenThrow(new ServiceException("专家配置不存在，无法继续会话", 500));
        when(runLedger.finalizeStalledRun(TENANT, "run-2")).thenReturn(List.of());

        assertThatThrownBy(() -> resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-2"), CREDITS))
            .isInstanceOf(ServiceException.class);

        verify(runLedger).finalizeStalledRun(TENANT, "run-2");
        verify(dailyQuota, never()).refundTurn(any(), any());
    }

    @Test
    void 取快照成功_不碰run与日回合() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID)).thenReturn(snapshot("deep"));

        resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-3"), NON_CREDITS);

        verify(runLedger, never()).finalizeStalledRun(any(), any());
        verify(dailyQuota, never()).refundTurn(any(), any());
    }

    @Test
    void 收尾run时数据库也报错_仍然退还原先那句错_不被收尾异常顶替() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID))
            .thenThrow(new ServiceException("专家配置不存在，无法继续会话", 500));
        when(runLedger.finalizeStalledRun(TENANT, "run-4"))
            .thenThrow(new DataAccessResourceFailureException("pg down"));

        assertThatThrownBy(() -> resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-4"), NON_CREDITS))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getMessage()).isEqualTo("专家配置不存在，无法继续会话"));
    }

    @Test
    void 取快照时数据库故障_同样先收尾退回合_再给一句人话503_不把数据库报错原样抛给前端() {
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(bound(EXPERT_ID));
        when(expertService.verifySnapshot(TENANT, EXPERT_ID)).thenThrow(new DataAccessResourceFailureException("pg down"));
        AssistantRun row = new AssistantRun();
        row.setTenantId(TENANT);
        row.setUserId(USER);
        when(runLedger.finalizeStalledRun(TENANT, "run-6")).thenReturn(List.of(row));

        assertThatThrownBy(() -> resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-6"), NON_CREDITS))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getMessage()).isEqualTo("专家配置暂不可用，请稍后重试");
                assertThat(((ServiceException) e).getCode()).isEqualTo(503);
            });

        verify(runLedger).finalizeStalledRun(TENANT, "run-6");
        verify(dailyQuota).refundTurn(TENANT, USER);
    }

    // ---------------------------------------------------------------- 默认会话行为不变

    @Test
    void 读会话行遇到数据库故障_按未绑定专家继续_不报错不校验快照() {
        when(query.conversationByThread(TENANT, "th-1")).thenThrow(new DataAccessResourceFailureException("pg down"));

        assertThat(resolver().applyExpertThinkTier(TENANT, "th-1", "fast", inputWithRun("th-1", "run-5"), NON_CREDITS)).isNull();

        assertThat(AssistantThinkingTierHolder.get("th-1")).isEqualTo("fast");
        verify(expertService, never()).verifySnapshot(any(), any());
        verify(runLedger, never()).finalizeStalledRun(any(), any());
    }

    // ---------------------------------------------------------------- P1-2：指纹两端同源

    @Test
    void 专家钉了模型_装配指纹按专家模型算_与工厂同源不空转重建() {
        ExpertSnapshot pinned = snapshotOf(5L, "deep", "all", List.of(), "人设");
        AiConfig expertModel = aiConfig(200_000, 16_384);
        AiConfig userDefault = aiConfig(128_000, 8_192);
        when(modelFactory.resolveConfigById(TENANT, 5L)).thenReturn(expertModel);
        when(modelFactory.resolveConfigWithUserChoice(TENANT, "th-fp")).thenReturn(userDefault);
        when(configService.effective(TENANT)).thenReturn(tenantCfg());

        // 第一条消息：工厂按专家模型落标
        AssistantModelChoiceHolder.markConfigBuilt("th-fp", factorySideFingerprint(tenantCfg(), expertModel, pinned));

        // 第二条消息：resolver 比对——同一个会话、同一份快照，必须判「没变」，不能每条消息都重建
        String now = resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-fp", pinned, 0L);
        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("th-fp", now)).isFalse();
        verify(modelFactory).resolveConfigById(TENANT, 5L);
        verify(modelFactory, never()).resolveConfigWithUserChoice(any(), any());
    }

    @Test
    void 没绑专家_指纹仍按用户选择或默认链算_与改造前相同() {
        AiConfig userDefault = aiConfig(128_000, 8_192);
        when(modelFactory.resolveConfigWithUserChoice(TENANT, "th-plain-fp")).thenReturn(userDefault);
        when(configService.effective(TENANT)).thenReturn(tenantCfg());

        AssistantModelChoiceHolder.markConfigBuilt("th-plain-fp", factorySideFingerprint(tenantCfg(), userDefault, null));

        String now = resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-plain-fp", null, 0L);
        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("th-plain-fp", now)).isFalse();
        // 与四参版本逐字相同（没绑专家不多出任何一段）
        assertThat(now).isEqualTo(AssistantModelChoiceHolder.assemblyFingerprint(tenantCfg(),
            AssistantCompactionPolicy.deriveTriggerTokens(128_000, 8_192), false, 0L));
        verify(modelFactory, never()).resolveConfigById(any(), any());
    }

    @Test
    void 专家没钉模型_指纹仍按用户选择或默认链算() {
        AiConfig userDefault = aiConfig(128_000, 8_192);
        when(modelFactory.resolveConfigWithUserChoice(TENANT, "th-fp-inherit")).thenReturn(userDefault);
        when(configService.effective(TENANT)).thenReturn(tenantCfg());
        ExpertSnapshot inherit = snapshotOf(null, "deep", "readonly", List.of(), "人设");

        AssistantModelChoiceHolder.markConfigBuilt("th-fp-inherit", factorySideFingerprint(tenantCfg(), userDefault, inherit));

        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("th-fp-inherit",
            resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-fp-inherit", inherit, 0L))).isFalse();
        verify(modelFactory, never()).resolveConfigById(any(), any());
    }

    @Test
    void 专家钉的模型取不到_指纹按兜底窗口算_不抛错() {
        when(modelFactory.resolveConfigById(TENANT, 9L)).thenThrow(new ServiceException("指定的 AI 模型配置不存在"));
        when(configService.effective(TENANT)).thenReturn(tenantCfg());

        String now = resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-fp-broken", snapshotOf(9L, null, "all", List.of(), "人设"), 0L);

        assertThat(now).contains("|" + AssistantCompactionPolicy.deriveTriggerTokens(null, null) + "|");
    }

    // ---------------------------------------------------------------- P2-1：改版后整组切换

    @Test
    void 重审通过出了新快照_指纹变化_绑定它的会话下一轮重建() {
        AiConfig userDefault = aiConfig(128_000, 8_192);
        when(modelFactory.resolveConfigWithUserChoice(TENANT, "th-version")).thenReturn(userDefault);
        when(configService.effective(TENANT)).thenReturn(tenantCfg());
        ExpertSnapshot v2 = snapshotOf(null, "deep", "readonly", List.of(), "人设 A");
        ExpertSnapshot v3 = snapshotOf(null, "deep", "readonly", List.of(), "人设 B");
        AssistantModelChoiceHolder.markConfigBuilt("th-version", factorySideFingerprint(tenantCfg(), userDefault, v2));

        // 没改版：不重建
        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("th-version",
            resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-version", v2, 0L))).isFalse();
        // 改版通过（只改了人设）：下一条消息重建，人设 / 工具 / 模型 / 档位整组一起换到新版
        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("th-version",
            resolver().currentAssemblyFingerprint(TENANT, TENANT, "th-version", v3, 0L))).isTrue();
    }

    @Test
    void 回答偏好进装配指纹_改偏好后指纹变化_绑定专家时不读取偏好() {
        AiConfig userDefault = aiConfig(128_000, 8_192);
        AiConfig expertModel = aiConfig(200_000, 16_384);
        ExpertSnapshot pinned = snapshotOf(5L, "deep", "all", List.of(), "人设");
        AssistantUserPrefService pref = mock(AssistantUserPrefService.class);
        when(pref.answerPreference(TENANT, USER)).thenReturn("  先给结论  ");
        when(configService.effective(TENANT)).thenReturn(tenantCfg());
        when(modelFactory.resolveConfigWithUserChoice(TENANT, "th-pref")).thenReturn(userDefault);
        when(modelFactory.resolveConfigById(TENANT, 5L)).thenReturn(expertModel);

        AssistantRuntimeContextResolver r = resolver();
        r.setAnswerPreferenceService(pref);
        String base = factorySideFingerprint(tenantCfg(), userDefault, null);
        assertThat(r.currentAssemblyFingerprint(TENANT, TENANT, "th-pref", null, USER, 0L))
            .isEqualTo(AssistantModelChoiceHolder.withAnswerPreferenceSegment(base, "先给结论"));

        when(pref.answerPreference(TENANT, USER)).thenReturn("分点回答");
        assertThat(r.currentAssemblyFingerprint(TENANT, TENANT, "th-pref", null, USER, 0L))
            .isNotEqualTo(AssistantModelChoiceHolder.withAnswerPreferenceSegment(base, "先给结论"));

        // 专家会话（expertSnapshot 非空）：即使库里有偏好也不进指纹，与工厂侧只写主助手同口径
        String expertBase = factorySideFingerprint(tenantCfg(), expertModel, pinned);
        assertThat(r.currentAssemblyFingerprint(TENANT, TENANT, "th-pref-expert", pinned, USER, 0L))
            .isEqualTo(expertBase);
    }

    // ---------------------------------------------------------------- 源码守卫

    @Test
    void 源码守卫_resolve设置档位处走applyExpertThinkTier() throws Exception {
        String src = Files.readString(repoFile(
            "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/"
                + "AssistantRuntimeContextResolver.java"), StandardCharsets.UTF_8);
        String compact = stripComments(src).replaceAll("\\s+", "");
        // 源码已去掉全部空白再比，期望串里也不能带空格
        assertThat(compact).contains(
            "ExpertSnapshotexpertSnapshot=applyExpertThinkTier(tenantId,aguiThreadId,forwardedThinkTier,input,limits);");
        assertThat(compact).contains("currentAssemblyFingerprint(tenantId,user.getTenantId(),aguiThreadId,expertSnapshot,user.getUserId(),moduleVersion)");
    }

    private static Path repoFile(String rel) {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到文件：" + rel);
    }

    private static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        boolean line = false;
        boolean block = false;
        boolean str = false;
        boolean chr = false;
        boolean esc = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            char next = i + 1 < src.length() ? src.charAt(i + 1) : '\0';
            if (line) {
                if (c == '\n' || c == '\r') {
                    line = false;
                    out.append(c);
                }
                continue;
            }
            if (block) {
                if (c == '*' && next == '/') {
                    block = false;
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (str) {
                out.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    str = false;
                }
                continue;
            }
            if (chr) {
                out.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '\'') {
                    chr = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                line = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                block = true;
                i++;
                continue;
            }
            if (c == '"') {
                str = true;
                out.append(c);
                continue;
            }
            if (c == '\'') {
                chr = true;
                out.append(c);
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}
