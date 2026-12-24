package com.smartdock.assistant.engine.subagent;

import java.util.List;
import java.util.Set;

/**
 * 子智能体派活/等待的上层端口（工具只认这个口；{@link SubagentRunnerService} 是生产实现）。
 */
public interface SubagentDispatcher {

    record DispatchOutcome(String status, String runId, String name, String message, String resultSummary) {
    }

    record WaitRequest(String tenantId, Long userId, String parentThreadId, List<String> runIds, long timeoutMs) {
    }

    record WaitOutcome(List<SubagentRunRow> rows, List<String> missingRunIds, boolean timedOut) {
    }

    /** 派活；wait 只有在租户 alwaysBackground=false 时由调用方传入 true，否则由派活工具忽略 */
    DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task, boolean wait);

    /**
     * 专家团成员派活（第三期，计划 §7.7）：多带 teamRunId 落到运行行；默认实现委托旧 4 参
     * （不关心团队的实现/测试假件零改动）。
     */
    default DispatchOutcome dispatch(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String task,
                                     boolean wait, Long teamRunId) {
        return dispatch(snapshot, def, task, wait);
    }

    /** 租户行为开关：1=true 总是后台（wait 参数被忽略） */
    boolean alwaysBackground(String tenantId);

    /** 阻塞等待（最高 timeoutMs）至所选子体全部终态或超时；从存储读取最新状态/结果 */
    WaitOutcome await(WaitRequest request);
}
