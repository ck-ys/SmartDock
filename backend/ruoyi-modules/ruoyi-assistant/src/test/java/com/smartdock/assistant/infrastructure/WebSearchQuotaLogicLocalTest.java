package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.model.AssistantWebSearchLog;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 联网搜索三键限额判定 / 键格式 / 账本数据结构纯函数单测（2026-12-19 WP-C，@Tag("local")）。
 *
 * <p>只测不碰 Redis 的部分：{@code decide} 判定顺序（日 → 回合 → 会话、-1 不限、0 拒绝）、
 * Lua 返回码映射、三键命名与跨午夜锚定用的 {@code SearchKeys}、账本记录字段映射与「日志失败
 * 不影响搜索」的吞异常口径。</p>
 */
@Tag("local")
class WebSearchQuotaLogicLocalTest {

    @Test
    void 判定顺序_先日后回合再会话_都按上限比较() {
        // 日：0=拒绝（不看其它键）；正数比已用；-1 不限仍继续查回合/会话
        assertThat(AssistantWebSearchQuota.decide(0, 0, 0, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_DAILY);
        assertThat(AssistantWebSearchQuota.decide(0, 20, 0, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.decide(19, 20, 0, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.decide(20, 20, 0, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_DAILY);
        // 日先于回合：日已满 + 回合已满 → 报日
        assertThat(AssistantWebSearchQuota.decide(20, 20,
            AssistantWebSearchQuota.TURN_LIMIT, AssistantWebSearchQuota.SESSION_LIMIT))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_DAILY);
        // -1 不限：日已用多少都继续；仍查回合 / 会话
        assertThat(AssistantWebSearchQuota.decide(99999, AssistantWebSearchQuota.UNLIMITED_WEBSEARCH,
            0, 0)).isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.decide(99999, AssistantWebSearchQuota.UNLIMITED_WEBSEARCH,
            AssistantWebSearchQuota.TURN_LIMIT, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_TURN);
        assertThat(AssistantWebSearchQuota.decide(99999, AssistantWebSearchQuota.UNLIMITED_WEBSEARCH,
            0, AssistantWebSearchQuota.SESSION_LIMIT))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_SESSION);
        // 每回合 8：7 放行、8 拒绝；回合先于会话
        assertThat(AssistantWebSearchQuota.decide(0, 20, 7, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.decide(0, 20, 8, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_TURN);
        assertThat(AssistantWebSearchQuota.decide(0, 20, 8, 40))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_TURN);
        // 每会话 40：39 放行、40 拒绝
        assertThat(AssistantWebSearchQuota.decide(0, 20, 0, 39))
            .isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.decide(0, 20, 0, 40))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_SESSION);
        // 其它负值（非 -1）按关闭处理
        assertThat(AssistantWebSearchQuota.decide(0, -2, 0, 0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_DAILY);
    }

    @Test
    void Lua返回码映射_未知码按故障拒绝() {
        assertThat(AssistantWebSearchQuota.gateOfCode(1))
            .isEqualTo(AssistantWebSearchQuota.Gate.COUNTED);
        assertThat(AssistantWebSearchQuota.gateOfCode(2))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_DAILY);
        assertThat(AssistantWebSearchQuota.gateOfCode(3))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_TURN);
        assertThat(AssistantWebSearchQuota.gateOfCode(4))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_SESSION);
        assertThat(AssistantWebSearchQuota.gateOfCode(0))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_REDIS);
        assertThat(AssistantWebSearchQuota.gateOfCode(99))
            .isEqualTo(AssistantWebSearchQuota.Gate.DENIED_REDIS);
    }

    @Test
    void 三键命名_日键带日期_回合按runId_会话按threadId() {
        AssistantWebSearchQuota quota = new AssistantWebSearchQuota();
        AssistantWebSearchQuota.SearchKeys keys = quota.keysOf("995311", 7L, "th-1", "run-1");
        String day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            .format(AssistantWebSearchQuota.DAY);
        assertThat(keys.daily()).isEqualTo("t:995311:quota:websearch:7:" + day);
        assertThat(keys.turn()).isEqualTo("t:995311:quota:websearch:turn:7:run-1");
        assertThat(keys.session()).isEqualTo("t:995311:quota:websearch:sess:7:th-1");

        // 空 threadId/runId 不炸：键保留尾部分隔（兼容单测 / 无 ctx 旧路径）
        AssistantWebSearchQuota.SearchKeys blank = quota.keysOf("995311", 7L, null, null);
        assertThat(blank.turn()).isEqualTo("t:995311:quota:websearch:turn:7:");
        assertThat(blank.session()).isEqualTo("t:995311:quota:websearch:sess:7:");
        // 常量与板上 Q9 案1 一致
        assertThat(AssistantWebSearchQuota.TURN_LIMIT).isEqualTo(8);
        assertThat(AssistantWebSearchQuota.SESSION_LIMIT).isEqualTo(40);
        assertThat(AssistantWebSearchQuota.CACHE_TTL_SECONDS).isEqualTo(600);
    }

    @Test
    void 账本数据结构_字段齐全且不含明文key与响应体() {
        AssistantWebSearchQuota.WebSearchLogData data = new AssistantWebSearchQuota.WebSearchLogData(
            "t1", 9L, "th-1", "run-1", "hash-64", "脱敏词", 10, "oneWeek",
            "[\"a.com\"]", "[\"b.com\"]", true, 3, "CACHED", null, false, 42L, 77L, "POOL");
        assertThat(data.tenantId()).isEqualTo("t1");
        assertThat(data.userId()).isEqualTo(9L);
        assertThat(data.threadId()).isEqualTo("th-1");
        assertThat(data.runId()).isEqualTo("run-1");
        assertThat(data.queryHash()).isEqualTo("hash-64");
        assertThat(data.queryMasked()).isEqualTo("脱敏词");
        assertThat(data.countRequested()).isEqualTo(10);
        assertThat(data.freshness()).isEqualTo("oneWeek");
        assertThat(data.includeJson()).isEqualTo("[\"a.com\"]");
        assertThat(data.excludeJson()).isEqualTo("[\"b.com\"]");
        assertThat(data.cacheHit()).isTrue();
        assertThat(data.resultCount()).isEqualTo(3);
        assertThat(data.status()).isEqualTo("CACHED");
        assertThat(data.errorCode()).isNull();
        assertThat(data.refunded()).isFalse();
        assertThat(data.latencyMs()).isEqualTo(42L);
        assertThat(data.keyId()).isEqualTo(77L);
        assertThat(data.keySource()).isEqualTo("POOL");
        // 账本记录本身不带明文 key / 上游响应体字段
        assertThat(AssistantWebSearchQuota.WebSearchLogData.class.getRecordComponents())
            .extracting(java.lang.reflect.RecordComponent::getName)
            .containsExactly("tenantId", "userId", "threadId", "runId", "queryHash",
                "queryMasked", "countRequested", "freshness", "includeJson", "excludeJson",
                "cacheHit", "resultCount", "status", "errorCode", "refunded", "latencyMs",
                "keyId", "keySource");
    }

    @Test
    void 日志写入_无mapper安全跳过_异常吞掉_正常写入映射字段() {
        AssistantWebSearchQuota.WebSearchLogData data = new AssistantWebSearchQuota.WebSearchLogData(
            "t1", 9L, "th-1", "run-1", "hash-64", "masked", 20, "noLimit",
            null, "[\"bad.com\"]", false, 2, "UPSTREAM_ERROR", "403", true, 123L, 55L, "SYS_CONFIG");

        // 1) 无 Spring / 无 mapper（旧单测无参构造）：不抛
        AssistantWebSearchQuota quota = new AssistantWebSearchQuota();
        assertThatCode(() -> quota.log(data)).doesNotThrowAnyException();

        // 2) mapper 抛异常：吞掉不影响搜索
        AssistantWebSearchLogMapper broken = mock(AssistantWebSearchLogMapper.class);
        when(broken.insert(any(AssistantWebSearchLog.class))).thenThrow(new RuntimeException("db down"));
        quota.setLogMapper(broken);
        assertThatCode(() -> quota.log(data)).doesNotThrowAnyException();

        // 3) 正常写入：§3.4 字段逐一映射（char(1) 用 "1"/"0"；turnKey=runId；不存明文 key）
        AssistantWebSearchLogMapper mapper = mock(AssistantWebSearchLogMapper.class);
        when(mapper.insert(any(AssistantWebSearchLog.class))).thenReturn(1);
        quota.setLogMapper(mapper);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            quota.log(data);
        }
        ArgumentCaptor<AssistantWebSearchLog> cap = ArgumentCaptor.forClass(AssistantWebSearchLog.class);
        verify(mapper).insert(cap.capture());
        AssistantWebSearchLog row = cap.getValue();
        assertThat(row.getTenantId()).isEqualTo("t1");
        assertThat(row.getUserId()).isEqualTo(9L);
        assertThat(row.getThreadId()).isEqualTo("th-1");
        assertThat(row.getRunId()).isEqualTo("run-1");
        assertThat(row.getTurnKey()).isEqualTo("run-1");
        assertThat(row.getQueryHash()).isEqualTo("hash-64");
        assertThat(row.getQueryMasked()).isEqualTo("masked");
        assertThat(row.getCountRequested()).isEqualTo(20);
        assertThat(row.getFreshness()).isEqualTo("noLimit");
        assertThat(row.getIncludeJson()).isNull();
        assertThat(row.getExcludeJson()).isEqualTo("[\"bad.com\"]");
        assertThat(row.getCacheHit()).isEqualTo("0");
        assertThat(row.getResultCount()).isEqualTo(2);
        assertThat(row.getStatus()).isEqualTo("UPSTREAM_ERROR");
        assertThat(row.getErrorCode()).isEqualTo("403");
        assertThat(row.getRefunded()).isEqualTo("1");
        assertThat(row.getLatencyMs()).isEqualTo(123);
        assertThat(row.getKeyId()).isEqualTo(55L);
        assertThat(row.getKeySource()).isEqualTo("SYS_CONFIG");
    }

    @Test
    void 缓存命中不扣次_账本字段用CACHED与cacheHit真值() {
        // 记录结构与工具层 CACHED 行的口径（工具层行为由 WebSearchToolsParamUnitTest 锁定）
        AssistantWebSearchQuota.WebSearchLogData cached = new AssistantWebSearchQuota.WebSearchLogData(
            "t1", 9L, "th-1", "run-1", "hash", "q", 10, "noLimit",
            null, null, true, 4, "CACHED", null, false, 5L, null, "SYS_CONFIG");
        assertThat(cached.cacheHit()).isTrue();
        assertThat(cached.status()).isEqualTo("CACHED");
        assertThat(cached.refunded()).isFalse();
        assertThat(cached.resultCount()).isEqualTo(4);
    }
}
