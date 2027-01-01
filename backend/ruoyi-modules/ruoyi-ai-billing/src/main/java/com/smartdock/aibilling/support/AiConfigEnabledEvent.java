package com.smartdock.aibilling.support;

import lombok.Getter;

/**
 * AI 模型启用域事件（2026-12-31 拍板 Q1-1）：ai-billing 在「新增了一个即可用的对话模型」
 * 或「把原本停用/非对话/非对话格式的行更新成了启用的可用对话行」时，在保存事务内发布。
 *
 * <p>助手模块的 {@code AssistantModelScopeAutoAppendListener} 以
 * {@code @TransactionalEventListener(AFTER_COMMIT)} 监听，在保存事务提交成功后把新模型
 * 自动追加进租户的显式开放白名单（assistant_model_setting.switch_scope）；消费者失败只留痕，
 * 不影响已提交的模型保存。载荷只带 tenantId + configId，不携带密钥/地址等敏感字段。</p>
 */
@Getter
public class AiConfigEnabledEvent {

    /** 模型所属租户 */
    private final String tenantId;

    /** 新增/新启用的 ai_config.config_id */
    private final Long configId;

    public AiConfigEnabledEvent(String tenantId, Long configId) {
        this.tenantId = tenantId;
        this.configId = configId;
    }
}
