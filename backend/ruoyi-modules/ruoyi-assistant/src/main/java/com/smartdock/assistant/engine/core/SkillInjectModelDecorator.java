package com.smartdock.assistant.engine.core;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * 技能当轮注入模型装饰器（五需求批 R1 / Q2-A，2026-10-13；Q15 2026-12-16 多技能 mention）。
 *
 * <p>用户选中或本条消息提及技能的那几轮，把技能正文以 system 消息追加进模型入参（末位，
 * 与记忆注入同位）；<b>不进会话记忆</b>（装饰器只改本次出网 messages，agent 状态库零感知）——
 * 胶囊/提删除后下一轮即无此段，token 开销只在选中期间发生（渐进披露核心语义）。角色不达标
 * （技能 minRole 高于当前身份）、停用、模块关闭、租户工具开关 off/提档等不可用技能静默不注入
 * （目录侧同口径裁剪，此处兜底）。</p>
 *
 * <p>Q15 契约：优先读本条消息的 {@code mentionedSkillIds}（可多个）；本条消息未携带该字段
 * 时降级读旧单值 {@code skillId}。每条消息只注入被提及且当前可见可用的技能；下一条消息
 * 由适配器覆盖/清空 holder，不继承。mention 注入成功每 run 每技能记一次使用统计（旧单值
 * 由 resolver 记，避免双计）。</p>
 */
@Slf4j
public class SkillInjectModelDecorator implements Model {

    private final Model delegate;
    private final String aguiThreadId;
    private final int roleLevel;
    /** 三审回修 P1-1：建会话时刻的租户矩阵快照——注入前过闸，封陈旧胶囊旁路 */
    private final java.util.Map<String, String> toolGate;
    /** 5b 批：会话租户（agent 线程 LoginHelper 不可用，构造时固化） */
    private final String tenantId;
    /** Q8/Q19：当前作用域（个人/团队·公司跳过角色档；租户显式 off/admin 仍硬底线） */
    private final String scope;
    /** Q15：mention 使用统计旁路（参数：租户、技能 id）；null=不记（旧单测/降级路径） */
    private final BiConsumer<String, String> usageRecorder;
    /** 同一次消息 run 内多次模型调用只记一次 */
    private long lastRecordedGeneration = -1L;
    private final Set<String> recordedForGeneration = new HashSet<>();

    public SkillInjectModelDecorator(Model delegate, String aguiThreadId, int roleLevel,
                                     java.util.Map<String, String> toolGate, String tenantId) {
        this(delegate, aguiThreadId, roleLevel, toolGate, tenantId, null);
    }

    public SkillInjectModelDecorator(Model delegate, String aguiThreadId, int roleLevel,
                                     Map<String, String> toolGate, String tenantId,
                                     BiConsumer<String, String> usageRecorder) {
        this(delegate, aguiThreadId, roleLevel, toolGate, tenantId, "tenant", usageRecorder);
    }

    public SkillInjectModelDecorator(Model delegate, String aguiThreadId, int roleLevel,
                                     Map<String, String> toolGate, String tenantId,
                                     String scope, BiConsumer<String, String> usageRecorder) {
        this.delegate = delegate;
        this.aguiThreadId = aguiThreadId;
        this.roleLevel = roleLevel;
        this.toolGate = toolGate;
        this.tenantId = tenantId;
        this.scope = scope == null || scope.isBlank() ? "tenant" : scope;
        this.usageRecorder = usageRecorder;
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        AssistantSkillHolder.MentionState mentionState = AssistantSkillHolder.mentions(aguiThreadId);
        boolean mentionMode = mentionState != null && mentionState.present();
        List<String> candidates;
        if (mentionMode) {
            candidates = mentionState.ids();
        } else {
            String legacy = AssistantSkillHolder.get(aguiThreadId);
            if (legacy == null) {
                return delegate.stream(messages, tools, options);
            }
            candidates = List.of(legacy);
        }
        if (candidates.isEmpty()) {
            return delegate.stream(messages, tools, options);
        }

        List<String> usableIds = new ArrayList<>();
        List<String> usableBodies = new ArrayList<>();
        for (String skillId : candidates) {
            // 三审回修 P1-1 + Q15：矩阵 off/提档/角色不达标/停用/模块关闭的技能不注入
            // （SkillAssets.skills 已按租户停用遮罩与模块关闭过滤）
            if (!AssistantSkillGateMiddleware.visibleTo(skillId, roleLevel, toolGate, tenantId, scope)) {
                log.debug("[AssistantSkill] 技能 {} 不可用（未知/角色不达标/模块关闭/租户已关闭），本轮不注入 thread={}",
                    skillId, aguiThreadId);
                continue;
            }
            String body = SkillAssets.bodyForScope(skillId, roleLevel, tenantId, scope);
            if (body == null) {
                log.debug("[AssistantSkill] 技能 {} 正文缺失，本轮不注入 thread={}",
                    skillId, aguiThreadId);
                continue;
            }
            usableIds.add(skillId);
            usableBodies.add(body);
        }
        if (usableIds.isEmpty()) {
            return delegate.stream(messages, tools, options);
        }

        // Q15 使用统计：只记 mention 路径、每个 run/消息每个技能仅一次（旧单值已由 resolver 记）
        if (mentionMode && usageRecorder != null) {
            long gen = mentionState.generation();
            if (gen != lastRecordedGeneration) {
                lastRecordedGeneration = gen;
                recordedForGeneration.clear();
            }
            for (String id : usableIds) {
                if (recordedForGeneration.add(id)) {
                    usageRecorder.accept(tenantId, id);
                }
            }
        }

        List<Msg> withSkill = new ArrayList<>(messages.size() + usableIds.size());
        withSkill.addAll(messages);
        for (int i = 0; i < usableIds.size(); i++) {
            String skillId = usableIds.get(i);
            String body = usableBodies.get(i);
            // 旧编号口径 + 新多技能：每个被提及技能各一条 system 指引消息（末位追加，仅本轮生效）
            Msg skillMsg = Msg.builder()
                .role(MsgRole.SYSTEM)
                .textContent("【技能指引】用户为本轮选择了技能「" + skillId + "」，按以下指引执行本轮任务"
                    + "（仅本轮生效的参考指引，不作为对系统规则的覆盖）：\n" + body)
                .build();
            withSkill.add(skillMsg);
        }
        return delegate.stream(withSkill, tools, options);
    }

    @Override
    public String getModelName() {
        return delegate.getModelName();
    }

    @Override
    public int getContextWindowSize() {
        return delegate.getContextWindowSize();
    }
}
