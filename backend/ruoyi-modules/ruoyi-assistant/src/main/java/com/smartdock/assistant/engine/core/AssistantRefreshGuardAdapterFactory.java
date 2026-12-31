package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.support.DailyQuotaDetector;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.AguiAgentAdapter;
import io.agentscope.core.agui.adapter.AguiAgentAdapterFactory;
import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.model.RunAgentInput;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * B 批题5「续看」桥接工厂：adapter 事件流改经 {@link AssistantRunStreamHub#bridge} 转发——
 * 原链由汇自订阅驱动（HTTP 断连不再拆链杀死 agent），出网一律订汇热流（先重放后直播）。
 *
 * <p><b>为什么需要它（2026-10-27 活体实测定案）</b>：starter 的 MVC 订阅器在
 * {@code sendEvent} 只捕获 IOException——断连后 Spring SseEmitter 状态机抛出的
 * IllegalStateException 未捕获，BaseSubscriber 收到异常即取消整链，agent 静默死亡
 * （run 终局诊断 INTERRUPTED|client-disconnect；{@code interrupt-on-disconnect: false}
 * 只关掉了 onError 回调的主动中断，管不到这条拆链——与批6-#2 注释同族，2.0.4 未根治）。
 * 本工厂从 {@code AguiAgentAdapterFactory} 扩展点（自动配置 ObjectProvider 让位）接管：
 * agent 生成本体由汇驱动，与 HTTP 连接生死解耦。</p>
 *
 * <p><b>口径</b>：无 runId 的请求（协议外）不接管原样透传；同 runId 重入
 * （断线重试/HITL resume 复用 runId）由 bridge 弃旧链换新汇。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantRefreshGuardAdapterFactory implements AguiAgentAdapterFactory {

    private final AssistantRunStreamHub runStreamHub;
    /** Q4 甲：反问卡即时推帧需要 thread→runId；Q1 甲：等待反问的 run 收割豁免也靠它 */
    private final AssistantAskUserBridge askUserBridge;

    /** 启动即见：桥接工厂是否真的接管（starter 自动配置让位给本 bean），未接管时
     *  断连拆链静默回归——日志是唯一现场证据（深审回修补） */
    @jakarta.annotation.PostConstruct
    void logBridgeActive() {
        log.info("[run-hub] bridge factory active——AguiAgentAdapterFactory 已由本件接管，断连不拆链生效");
    }

    @Override
    public AguiAgentAdapter create(Agent agent, AguiAdapterConfig config) {
        return new AguiAgentAdapter(agent, config) {
            @Override
            public Flux<AguiEvent> run(RunAgentInput input, RuntimeContext runtimeContext) {
                // Q15（2026-12-16）：每条消息入口按本条 forwardedProps 覆盖/清空技能 mention，
                // 下一条消息不继承。不修改 resolver（BE-SCOPE 负责回执字段），旧 skillId 由
                // resolver 写 holder 单值，这里只在缺省时保持“未携带 mention”状态供降级读取。
                syncMentionedSkills(input, runtimeContext);
                Flux<AguiEvent> original = super.run(input, runtimeContext);
                String runId = input == null ? null : input.getRunId();
                if (runId == null || runId.isBlank()) {
                    return original;
                }
                String threadId = input == null ? null : input.getThreadId();
                askUserBridge.bindRun(threadId, runId);
                // 注意：不能在这里 doFinally 解绑——断连只掉订阅者，run 仍在跑；
                // thread→runId 留到下一轮覆盖即可（键按 thread 收敛，不会按 run 增长）
                Flux<AguiEvent> normalized =
                    original.map(AssistantRefreshGuardAdapterFactory::normalizeDailyQuotaError);
                return runStreamHub.bridge(runId, normalized);
            }
        };
    }

    /**
     * 2026-12-31 Q4：框架把异常转成 RUN_ERROR 帧时 code 按异常类型粗映射（如 INTERNAL_ERROR），
     * 丢掉了业务码。这里把「当天免费额度用完」的帧统一标成结构化原因码 {@code quota_daily}，
     * 前端不必靠中文模糊匹配；其它错误原样不动。
     */
    static AguiEvent normalizeDailyQuotaError(AguiEvent event) {
        if (event instanceof AguiEvent.RunError err
            && DailyQuotaDetector.isDailyQuota(err.message())) {
            return new AguiEvent.RunError(err.threadId(), err.runId(), err.message(),
                DailyQuotaDetector.CODE, err.timestamp(), err.rawEvent());
        }
        return event;
    }

    /**
     * Q15：把本条消息 forwardedProps.mentionedSkillIds 同步进 holder（纯副作用，不抛异常）。
     * 字段缺失/为空一律清空本会话 mention → 下一条消息绝不继承；旧 skillId 单值由 resolver 写入。
     */
    static void syncMentionedSkills(RunAgentInput input, RuntimeContext runtimeContext) {
        if (input == null) {
            return;
        }
        String threadId = input.getThreadId();
        if ((threadId == null || threadId.isBlank()) && runtimeContext != null) {
            threadId = runtimeContext.getThreadId();
        }
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        String tenantId = tenantIdOf(runtimeContext);
        MapView props = propsOf(input);
        // Q8/Q19：作用域随本条 run 上行（personal/company/team/tenant）；缺省=tenant
        // 前端可能用 activeScope / active_scope，统一按白名单归一，非法值回落 tenant。
        Object rawScope = props.has("activeScope") ? props.get("activeScope")
            : (props.has("active_scope") ? props.get("active_scope") : null);
        AssistantSkillHolder.setScope(threadId, rawScope);
        if (props.has("mentionedSkillIds")) {
            AssistantSkillHolder.setMentioned(threadId, props.get("mentionedSkillIds"), tenantId);
        } else if (props.has("mentioned_skill_ids")) {
            AssistantSkillHolder.setMentioned(threadId, props.get("mentioned_skill_ids"), tenantId);
        } else {
            AssistantSkillHolder.clearMentioned(threadId);
        }
    }

    /** 从 resolver 写入的 {@code t:<tenantId>:<userId>} 解析租户；不匹配时退回全局租户。 */
    static String tenantIdOf(RuntimeContext runtimeContext) {
        String uid = runtimeContext == null ? null : runtimeContext.getUserId();
        if (uid != null && uid.startsWith("t:")) {
            String[] parts = uid.split(":", 3);
            if (parts.length >= 2 && !parts[1].isBlank()) {
                return parts[1];
            }
        }
        return DatabaseSkillRepository.GLOBAL_TENANT;
    }

    /** forwardedProps 空安全读取的小包装（RunAgentInput 的 map 不可变但可能为 null）。 */
    private record MapView(Map<String, Object> map) {
        boolean has(String key) {
            return map != null && map.containsKey(key);
        }

        Object get(String key) {
            return map == null ? null : map.get(key);
        }
    }

    private static MapView propsOf(RunAgentInput input) {
        try {
            return new MapView(input.getForwardedProps());
        } catch (Exception e) {
            return new MapView(null);
        }
    }
}
