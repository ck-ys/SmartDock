package com.smartdock.risk.config;

import com.smartdock.shared.module.domain.ModuleBreakerContributor;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 把 {@code rollout.*} 部署级熔断项报给模块目录页：只报事实（哪一项、现在开没开），
 * 不判权限、不改状态。模块开关在 {@code sys_module}，两者分列保存，只在展示层叠加。
 *
 * <p>逐项消费点（2026-12-14 复核）：{@code event-collection-enabled} 由
 * {@code RiskEventCollector} 读；{@code l2/l34-enforcement-enabled} 经
 * {@code RolloutProperties.isChallengeEnabled} 被验证码入口与 {@code CaptchaPassService} 读
 * （{@code RiskActionService} 另直接读 l34）；{@code content-*} 两个开关只被配置页与看板读。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class RolloutBreakerContributor implements ModuleBreakerContributor {

    private final RolloutProperties rollout;

    @Override
    public List<ModuleBreaker> breakers() {
        return List.of(
            new ModuleBreaker(ModuleKeys.RISK, "event-collection-enabled", "行为事件采集",
                rollout.isEventCollectionEnabled()),
            new ModuleBreaker(ModuleKeys.RISK, "l2-enforcement-enabled", "L2 中风险校验（图形验证码）",
                rollout.isL2EnforcementEnabled()),
            new ModuleBreaker(ModuleKeys.RISK, "l34-enforcement-enabled", "L3/L4 高风险校验（滑块/OTP）",
                rollout.isL34EnforcementEnabled()),
            new ModuleBreaker(ModuleKeys.MISSION, "content-moderation-enabled", "任务内容机审",
                rollout.isContentModerationEnabled()),
            new ModuleBreaker(ModuleKeys.MISSION, "content-block-enabled", "任务内容拦截",
                rollout.isContentBlockEnabled()));
    }
}
