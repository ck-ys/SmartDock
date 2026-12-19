package com.smartdock.assistant.service;

import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 子会话只读守卫纯函数判定（20261218 子智能体 + 联网搜索，WP-G）。
 *
 * <p>子会话 threadId 固定为 {@code <parentThreadId>#sub:<runId>}；入口守卫把含标记的
 * threadId 一律按 403 拒绝，父会话/空值放行。可选运行表查询接入点用假实现验证接线，
 * 不连数据库。</p>
 */
@Tag("local")
class SubagentReadOnlyGuardTest {

    private static final String TENANT = "000000";
    private static final String PARENT = "thread-parent";
    private static final String SUB = PARENT + "#sub:run-1";

    @AfterEach
    void clearLookup() {
        SubagentReadOnlyGuard.configureRunIdLookup(null);
    }

    @Test
    void subagentThreadRejectedWith403ByBothEntryPoints() {
        for (Runnable call : List.<Runnable>of(
            () -> SubagentReadOnlyGuard.assertWritable(TENANT, SUB),
            () -> SubagentReadOnlyGuard.assertNotSubagentThread(TENANT, SUB))) {
            assertThatThrownBy(call::run)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    ServiceException se = (ServiceException) e;
                    assertThat(se.getCode()).isEqualTo(403);
                    assertThat(se.getMessage()).isEqualTo("子会话只读，请在父会话操作");
                });
        }
    }

    @Test
    void parentAndEmptyThreadsPass() {
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable(TENANT, PARENT)).doesNotThrowAnyException();
        assertThatCode(() -> SubagentReadOnlyGuard.assertNotSubagentThread(TENANT, null)).doesNotThrowAnyException();
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable(TENANT, "")).doesNotThrowAnyException();
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable(TENANT, "   ")).doesNotThrowAnyException();
    }

    @Test
    void markerDetectionAndRunIdParsingArePure() {
        assertThat(SubagentReadOnlyGuard.isSubagentThread(SUB)).isTrue();
        assertThat(SubagentReadOnlyGuard.isSubagentThread(PARENT)).isFalse();
        assertThat(SubagentReadOnlyGuard.isSubagentThread(null)).isFalse();
        assertThat(SubagentReadOnlyGuard.subRunId(SUB)).isEqualTo("run-1");
        assertThat(SubagentReadOnlyGuard.subRunId(PARENT)).isNull();
        assertThat(SubagentReadOnlyGuard.subRunId(PARENT + "#sub:")).isNull();
        assertThat(SubagentReadOnlyGuard.subRunId(null)).isNull();
    }

    @Test
    void optionalRunLookupBlocksMatchingTenantAndRunId() {
        List<String> seen = new ArrayList<>();
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> {
            seen.add(tenantId + ":" + runId);
            return "t-1".equals(tenantId) && "run-99".equals(runId);
        });

        assertThatThrownBy(() -> SubagentReadOnlyGuard.assertWritable("t-1", "run-99"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable("t-2", "run-99"))
            .doesNotThrowAnyException();
        assertThat(seen).containsExactly("t-1:run-99", "t-2:run-99");
    }

    @Test
    void markerCaseDoesNotConsultLookupAndMissingTenantSkipsIt() {
        List<String> seen = new ArrayList<>();
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> {
            seen.add(tenantId + ":" + runId);
            return true;
        });

        assertThatThrownBy(() -> SubagentReadOnlyGuard.assertWritable(TENANT, SUB))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable(null, "run-99"))
            .doesNotThrowAnyException();
        assertThatCode(() -> SubagentReadOnlyGuard.assertWritable(" ", "run-99"))
            .doesNotThrowAnyException();
        assertThat(seen).isEmpty();
    }
}
