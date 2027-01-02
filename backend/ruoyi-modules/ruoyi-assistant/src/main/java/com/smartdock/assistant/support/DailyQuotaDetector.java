package com.smartdock.assistant.support;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 「当天/免费额度用完」识别器（2026-12-31 专家包/知识库优化批 Q4）。
 *
 * <p>服务商 429 不全是限流：某类厂商免费模型按天限次（如 {@code free-models-per-day}），
 * 等到重试窗口结束也不会恢复，必须和普通 429 分开提示。本类只做纯函数识别，
 * 不依赖框架/Spring，便于单测钉死正反例。</p>
 *
 * <p>识别规则刻意保守：只认「按天/今日」与「免费」同时出现的语义，或明确列出的
 * 日额度英文短语；普通 {@code 429} / {@code rate limit} / {@code quota exceeded}、
 * 中文限流词、管理员暂停/积分/预算/余额不足一律不命中。</p>
 */
public final class DailyQuotaDetector {

    /** 新增原因码（与 {@code assistant_run_issue.code} 新取值一致） */
    public static final String CODE = "quota_daily";

    /** 映射后的用户可见文案：不再带「约 N 秒后可再试」，避免把当天额度用完误导成等待恢复 */
    public static final String MESSAGE = "今天的免费额度已用完（服务商回了 429），明天恢复；请换一个模型再问";

    /**
     * 英文阳性短语（不区分大小写）：free-models-per-day / daily free / free tier daily limit|quota /
     * daily limit|quota reached|exceeded + free|today 共现 / quota exceeded for today，以及结构化码本身。
     * 「tier daily」「daily limit reached」单独出现不算——付费档日限/模型日限可能是普通 429 语义。
     */
    private static final Pattern EN_PATTERN = Pattern.compile(
        "(?i)(?:"
            + "free[-_ ]?models?[-_ ]?per[-_ ]?day"
            + "|daily[\\s_-]+free"
            + "|free[\\s_-]+daily"
            + "|free[\\s\\S]{0,40}?daily[\\s_-]+(?:limit|quota)[\\s_-]+(?:reached|exceeded)"
            + "|daily[\\s_-]+(?:limit|quota)[\\s_-]+(?:reached|exceeded)[\\s\\S]{0,40}?(?:free|today)"
            + "|quota[\\s_-]+exceeded[\\s_-]+for[\\s_-]+today"
            + "|quota_daily"
            + ")");

    /** 中文阳性必须同时含「免费」+「今日/今天/当天/每日/每天」+「耗尽词」，避免误伤积分/预算/普通限流 */
    private static final Pattern ZH_FREE = Pattern.compile("免费");
    private static final Pattern ZH_DAILY = Pattern.compile("今日|今天|当天|每日|每天");
    private static final Pattern ZH_CONSUMED = Pattern.compile("用完|用尽|用光|用掉|耗尽|上限|超出");

    private DailyQuotaDetector() {
    }

    /** 是否为「当天/免费额度用完」的文本（不区分大小写；null/空白返回 false） */
    public static boolean isDailyQuota(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (EN_PATTERN.matcher(text).find()) {
            return true;
        }
        return ZH_FREE.matcher(text).find() && ZH_DAILY.matcher(text).find()
            && ZH_CONSUMED.matcher(text).find();
    }

    /** 错误链（含 cause 与 suppressed）任意一层命中即 true；防环、限深 */
    public static boolean isDailyQuota(Throwable error) {
        if (error == null) {
            return false;
        }
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> queue = new ArrayDeque<>();
        queue.add(error);
        while (!queue.isEmpty() && seen.size() < 32) {
            Throwable cur = queue.poll();
            if (cur == null || !seen.add(cur)) {
                continue;
            }
            if (isDailyQuota(cur.getMessage())) {
                return true;
            }
            if (cur.getCause() != null && cur.getCause() != cur) {
                queue.add(cur.getCause());
            }
            for (Throwable sup : cur.getSuppressed()) {
                if (sup != null) {
                    queue.add(sup);
                }
            }
        }
        return false;
    }
}
