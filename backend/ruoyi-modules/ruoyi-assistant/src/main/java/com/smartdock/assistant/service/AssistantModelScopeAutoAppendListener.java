package com.smartdock.assistant.service;

import com.smartdock.aibilling.support.AiConfigEnabledEvent;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.service.IAiConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * 新模型自动追加开放范围监听器（2026-12-31 拍板 Q1-1）：管理员新加/启用一个可用的对话模型后，
 * 自动把它追加进租户的显式开放白名单（assistant_model_setting.switch_scope）——成员不再被旧
 * 白名单挡在新模型外面，管理员也不用回规则页补勾。
 *
 * <p>事务提交后触发（{@code @TransactionalEventListener(AFTER_COMMIT)}；无事务调用时
 * {@code fallbackExecution} 立即执行）：模型保存事务提交成功后才读库/追加，不在写事务里跑
 * 带 catch 的读链路（避免 SQL 异常把 PG 外层事务打进 aborted 后静默回滚）。
 * 注意：AFTER_COMMIT 回调可能早于外层事务连接资源清理，追加本身开独立事务
 * （{@code REQUIRES_NEW}，见 appendToExplicitScope），极端并发下仍会短暂同时借用两条连接；
 * 追加失败只留痕，不回滚已提交的模型保存，下次模型保存/人工勾选可补回。</p>
 *
 * <p>追加前先确认该模型当前「真可选」（价格闸 selectable，走 listAssistantSelectableWithPrice）——
 * 缺价/停用模型不塞进白名单（否则下次保存会被校验拒）；空范围=全部模型，由
 * appendToExplicitScope 内部判空不写。</p>
 *
 * <p>整段 try/catch 只 log.warn：白名单自动追加是便利增强，失败不能影响模型保存结果。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantModelScopeAutoAppendListener {

    private final IAiConfigService aiConfigService;
    private final AssistantModelSettingService settingService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAiConfigEnabled(AiConfigEnabledEvent event) {
        if (event == null || event.getTenantId() == null || event.getTenantId().isBlank()
            || event.getConfigId() == null) {
            log.warn("[ModelSetting] 模型启用事件缺少租户或模型编号，跳过自动追加：tenant={} configId={}",
                event == null ? null : event.getTenantId(), event == null ? null : event.getConfigId());
            return;
        }
        try {
            List<AiConfigVo> selectable = aiConfigService.listAssistantSelectableWithPrice(event.getTenantId(), "CHAT");
            boolean canSelect = selectable != null && selectable.stream()
                .anyMatch(vo -> vo != null && event.getConfigId().equals(vo.getConfigId()));
            if (!canSelect) {
                log.info("[ModelSetting] 模型当前不可选（可能缺价或已停用），不自动追加开放范围 tenant={} configId={}",
                    event.getTenantId(), event.getConfigId());
                return;
            }
            settingService.appendToExplicitScope(event.getTenantId(), event.getConfigId());
        } catch (Exception e) {
            log.warn("[ModelSetting] 新模型自动追加开放范围失败（不影响模型保存） tenant={} configId={}",
                event.getTenantId(), event.getConfigId(), e);
        }
    }
}
