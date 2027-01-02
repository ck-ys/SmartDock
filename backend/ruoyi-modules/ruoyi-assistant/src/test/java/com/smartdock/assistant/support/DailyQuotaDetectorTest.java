package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-12-31 专家包/知识库优化批 Q4：当天免费额度用完识别器纯函数单测。
 *
 * <p>钉两件事：①并列出的服务商/中文阳性样本都能命中（含 buried in cause/suppressed）；
 * ②普通 429 限流、管理员暂停/个人积分/预算/余额不足、无 daily/free 语义的普通 quota
 * 一律不命中——误判会把普通限流用户赶去换模型，或把积分用完错报成免费额度。</p>
 */
@Tag("local")
@Tag("dev")
class DailyQuotaDetectorTest {

    @Test
    void detectsPositiveSamples() {
        List<String> positives = List.of(
            "free-models-per-day",
            "HTTP 429: You have exceeded your free_models_per_day limit",
            "429 Too Many Requests: free models per day exceeded",
            "daily free limit reached",
            "free tier daily quota exceeded",
            "daily free quota exceeded",
            "Daily limit reached for this free model",
            "quota exceeded for today",
            "DAILY FREE QUOTA EXCEEDED",
            "今日免费额度已用完",
            "当天免费次数已达上限",
            "每天免费次数已用完",
            "每日免费额度已用完",
            "免费模型今天的次数已用完"
        );
        for (String sample : positives) {
            assertThat(DailyQuotaDetector.isDailyQuota(sample))
                .as("positive sample should match: %s", sample).isTrue();
        }
        assertThat(DailyQuotaDetector.isDailyQuota("quota_daily")).isTrue();
    }

    @Test
    void rejectsNegativeSamples() {
        List<String> negatives = List.of(
            "429 Too Many Requests",
            "rate limit exceeded",
            "Retry-After: 60",
            "too many requests, retry after 30",
            "请求过于频繁，请稍后再试",
            "接口被限流了",
            "管理员已暂停你的 AI 助手使用，如有疑问请联系管理员",
            "今天的个人积分已用完了（100 积分），明日 10 点恢复。",
            "本租户今日 AI 助手预算已用完，明日 0 点自动恢复",
            "AI 助手额度不足（当前可用 0.00 元），请联系管理员充值后再试",
            "余额不足",
            "quota exceeded",
            "insufficient quota",
            "exceeded your current quota",
            "429 Token Plan 用量上限",
            "今日对话额度已用完（每人每日 20 回合），明日 0 点自动恢复",
            "usage limit reached",
            "free models are currently unavailable",
            "daily report failed",
            "tier daily limit reached",
            "Daily limit reached for this model",
            "Premium tier daily quota exceeded",
            "今日免费模型请求过于频繁，请稍后再试",
            "免费试用今日到期，余额不足请充值",
            "模型额度或频率已到上限（服务商回了 429），约 30 秒后可再试。也可以在输入框敲「/模型」换一个模型"
        );
        for (String sample : negatives) {
            assertThat(DailyQuotaDetector.isDailyQuota(sample))
                .as("negative sample must not match: %s", sample).isFalse();
        }
    }

    @Test
    void rejectsNullAndBlank() {
        assertThat(DailyQuotaDetector.isDailyQuota((String) null)).isFalse();
        assertThat(DailyQuotaDetector.isDailyQuota("")).isFalse();
        assertThat(DailyQuotaDetector.isDailyQuota("   ")).isFalse();
        assertThat(DailyQuotaDetector.isDailyQuota((Throwable) null)).isFalse();
    }

    @Test
    void scansCauseChainAndSuppressed() {
        RuntimeException buried = new IllegalStateException("Retries exhausted: 2/2",
            new RuntimeException("429 Too Many Requests: free-models-per-day exceeded"));
        assertThat(DailyQuotaDetector.isDailyQuota(buried)).isTrue();

        IllegalStateException withSuppressed = new IllegalStateException("Retries exhausted: 2/2",
            new RuntimeException("SSE/NDJSON stream failed"));
        withSuppressed.addSuppressed(new RuntimeException("429 daily free limit reached"));
        assertThat(DailyQuotaDetector.isDailyQuota(withSuppressed)).isTrue();

        RuntimeException plain = new IllegalStateException("Retries exhausted: 2/2",
            new RuntimeException("429 Too Many Requests, Retry-After: 30"));
        assertThat(DailyQuotaDetector.isDailyQuota(plain)).isFalse();
    }

    @Test
    void survivesNullAndCyclicCauses() {
        RuntimeException a = new RuntimeException("boom");
        RuntimeException b = new RuntimeException("outer", a);
        a.initCause(b);
        assertThat(DailyQuotaDetector.isDailyQuota(b)).isFalse();
    }
}
