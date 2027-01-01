package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.support.DailyQuotaDetector;
import com.smartdock.domain.AiConfig;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-31 专家包/知识库优化批 Q4：BillingModelDecorator 429 分流单测。
 *
 * <p>钉四件事：①当天免费额度用完（含中文无 429 字样、cause/suppressed 埋藏）映射为
 * {@code quota_daily}，HTTP 语义码保持 429，文案不写「约 N 秒后可再试」，问题行 code 与
 * 服务商原文 detail 都落对；②普通 429 文案与 retryAfterSeconds 行为逐字不变、问题行仍
 * 落 rate；③不新增自动重试/自动换模型（delegate 只调一次、错误直达订阅者）；④识别链路
 * 自身不吞错。</p>
 */
@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class BillingModelDecoratorDailyQuotaTest {

    @Mock
    private Model delegate;
    @Mock
    private AiBillingService billingService;
    @Mock
    private TenantWalletService walletService;
    @Mock
    private IAiModelPriceService priceService;
    @Mock
    private RunLedgerService runLedgerService;

    @BeforeAll
    static void seedSpringContextForRedisUtils() {
        ConfigurableApplicationContext ctx = mock(ConfigurableApplicationContext.class);
        ConfigurableListableBeanFactory bf = mock(ConfigurableListableBeanFactory.class);
        RedissonClient client = mock(RedissonClient.class);
        when(ctx.getBean(RedissonClient.class)).thenReturn(client);
        when(ctx.getBeanFactory()).thenReturn(bf);
        when(bf.getBean(RedissonClient.class)).thenReturn(client);
        new SpringUtils().setApplicationContext(ctx);
    }

    private static AiConfig freeTierConfig() {
        AiConfig config = new AiConfig();
        config.setTenantId("000000");
        config.setUnitPricePerCall(BigDecimal.ZERO);
        return config;
    }

    private BillingModelDecorator decorator(String threadKey) {
        return new BillingModelDecorator(delegate, freeTierConfig(), 42L,
            billingService, walletService, priceService, new AssistantCostLedger(), threadKey)
            .issueRecorder(runLedgerService);
    }

    @Test
    void freeModelsPerDay_mapsToQuotaDaily_withRawDetailAnd429Code() {
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.error(
            new RuntimeException("HTTP 429 Too Many Requests: free-models-per-day limit exceeded")));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-q1")).thenReturn("run-q1");

        AtomicReference<Throwable> err = new AtomicReference<>();
        decorator("th-q1").stream(List.of(), List.of(), null).subscribe(v -> { }, err::set);

        assertThat(err.get()).isInstanceOf(ServiceException.class);
        ServiceException mapped = (ServiceException) err.get();
        assertThat(mapped.getCode()).isEqualTo(429);
        assertThat(mapped.getMessage()).isEqualTo(DailyQuotaDetector.MESSAGE);
        assertThat(mapped.getMessage()).doesNotContain("秒后可再试");
        // 绝不自动重试/自动切换模型：底层只被调一次，错误直接到订阅者
        verify(delegate, times(1)).stream(any(), any(), any());

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(runLedgerService).recordRunIssueForRunningRun(eq("run-q1"), eq("quota_daily"), detail.capture());
        assertThat(detail.getValue()).contains("free-models-per-day");
    }

    @Test
    void ordinary429_keepsOldMessageAndRetryAfterSecondsAndRateIssue() {
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.error(
            new RuntimeException("429 Too Many Requests, Retry-After: 12")));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-q2")).thenReturn("run-q2");

        AtomicReference<Throwable> err = new AtomicReference<>();
        decorator("th-q2").stream(List.of(), List.of(), null).subscribe(v -> { }, err::set);

        assertThat(err.get()).isInstanceOf(ServiceException.class);
        ServiceException mapped = (ServiceException) err.get();
        assertThat(mapped.getCode()).isEqualTo(429);
        assertThat(mapped.getMessage()).isEqualTo(
            "模型额度或频率已到上限（服务商回了 429），约 12 秒后可再试。也可以在输入框敲「/模型」换一个模型");
        verify(runLedgerService).recordRunIssueForRunningRun(eq("run-q2"), eq("rate"), anyString());
    }

    @Test
    void dailyQuotaBuriedInCauseAndSuppressed_stillMapsToQuotaDaily() {
        IllegalStateException outer = new IllegalStateException("Retries exhausted: 2/2",
            new RuntimeException("SSE/NDJSON stream failed"));
        outer.addSuppressed(new RuntimeException("429 daily free quota exceeded"));
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.error(outer));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-q3")).thenReturn("run-q3");

        AtomicReference<Throwable> err = new AtomicReference<>();
        decorator("th-q3").stream(List.of(), List.of(), null).subscribe(v -> { }, err::set);

        assertThat(err.get()).isInstanceOf(ServiceException.class);
        ServiceException mapped = (ServiceException) err.get();
        assertThat(mapped.getCode()).isEqualTo(429);
        assertThat(mapped.getMessage()).isEqualTo(DailyQuotaDetector.MESSAGE);
        verify(runLedgerService).recordRunIssueForRunningRun(eq("run-q3"), eq("quota_daily"), anyString());
    }

    @Test
    void chineseDailyFreeWithout429Keyword_stillMapsToQuotaDaily() {
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.error(
            new RuntimeException("今日免费额度已用完")));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-q4")).thenReturn("run-q4");

        AtomicReference<Throwable> err = new AtomicReference<>();
        decorator("th-q4").stream(List.of(), List.of(), null).subscribe(v -> { }, err::set);

        assertThat(err.get()).isInstanceOf(ServiceException.class);
        ServiceException mapped = (ServiceException) err.get();
        assertThat(mapped.getCode()).isEqualTo(429);
        assertThat(mapped.getMessage()).isEqualTo(DailyQuotaDetector.MESSAGE);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(runLedgerService).recordRunIssueForRunningRun(eq("run-q4"), eq("quota_daily"), detail.capture());
        assertThat(detail.getValue()).contains("今日免费额度已用完");
    }

    @Test
    void failureFinalizer_usedInsteadOfIssueOnlyPath() {
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.error(
            new RuntimeException("HTTP 429 free-models-per-day limit exceeded")));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-fin")).thenReturn("run-fin");
        BillingModelDecorator.ModelFailureFinalizer finalizer =
            mock(BillingModelDecorator.ModelFailureFinalizer.class);

        AtomicReference<Throwable> err = new AtomicReference<>();
        decorator("th-fin").failureFinalizer(finalizer)
            .stream(List.of(), List.of(), null).subscribe(v -> { }, err::set);

        assertThat(err.get()).isInstanceOf(ServiceException.class);
        verify(finalizer).finalizeFailure(eq("run-fin"), eq("quota_daily"), contains("free-models-per-day"));
        verify(runLedgerService, never()).recordRunIssueForRunningRun(anyString(), anyString(), anyString());
        verify(delegate, times(1)).stream(any(), any(), any());
    }

    @Test
    void staleStreamErrorAfterNewerSubscription_doesNotFinalizeNewRun() {
        AtomicReference<FluxSink<ChatResponse>> firstSink = new AtomicReference<>();
        Flux<ChatResponse> firstStream = Flux.create(firstSink::set);
        when(delegate.stream(any(), any(), any())).thenReturn(firstStream, Flux.error(
            new RuntimeException("HTTP 429 free-models-per-day limit exceeded")));
        when(runLedgerService.latestRunningRunIdOfThread("000000", 42L, "th-stale")).thenReturn("run-new");
        BillingModelDecorator.ModelFailureFinalizer finalizer =
            mock(BillingModelDecorator.ModelFailureFinalizer.class);
        BillingModelDecorator dec = decorator("th-stale").failureFinalizer(finalizer);

        AtomicReference<Throwable> oldErr = new AtomicReference<>();
        AtomicReference<Throwable> newErr = new AtomicReference<>();
        dec.stream(List.of(), List.of(), null).subscribe(v -> { }, oldErr::set);
        dec.stream(List.of(), List.of(), null).subscribe(v -> { }, newErr::set);

        verify(finalizer).finalizeFailure(eq("run-new"), eq("quota_daily"), contains("free-models-per-day"));

        // 旧订阅的迟到错误不得再按 thread 最新 RUNNING 终局化（此时最新已是 run-new）
        firstSink.get().error(new RuntimeException("HTTP 429 free-models-per-day limit exceeded"));

        verify(finalizer, times(1)).finalizeFailure(anyString(), anyString(), anyString());
        verify(runLedgerService, times(1))
            .latestRunningRunIdOfThread("000000", 42L, "th-stale");
    }
}
