package com.smartdock.assistant.service;

import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.service.IAiConfigService;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Q21（2026-12-16）：关闭计费前校验本单位已有可用模型钥匙（自担费用前提）。
 *
 * <p>计费开关本体在模块开关层（BE-CORE / ruoyi-system）；本类提供可被接线方与前端直接调用的
 * 校验入口：没有可用 CHAT 钥匙时拒绝关闭计费，杜绝「关了计费又没钥匙」导致整租户不可用。
 * 可用口径与助手模型解析同源：{@link IAiConfigService#listUsableWithPrice(String, String)}
 * 返回启用中的 CHAT/ChatCompletions 行，且其厂商接入主钥匙已配置（{@code accessConfigured=true}）。</p>
 *
 * <p>平台管理员给计费关闭单位设「每日调用次数兜底上限」属于 billing 层（BE-WALLET）工作量，
 * 本类不触碰计费装饰器/钱包账本，仅在交付说明中提交接口与 DDL/字段需求。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantBillingDisableGuard implements ModuleDisableGuard {

    private final IAiConfigService aiConfigService;

    /** 校验结果（强类型出参；Controller 不返回裸 Map）。 */
    public record CheckResult(boolean canDisable, int usableKeyCount, String reason) {
    }

    /** 只读校验：能否关闭计费（查不到钥匙/查询失败都按不能关闭，收紧方向）。 */
    public CheckResult check(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return new CheckResult(false, 0, "租户不能为空，无法校验模型钥匙");
        }
        try {
            List<AiConfigVo> rows = aiConfigService.listUsableWithPrice(tenantId.trim(), "CHAT");
            long usable = rows == null ? 0 : rows.stream().filter(this::hasUsableKey).count();
            if (usable > 0) {
                return new CheckResult(true, (int) usable, "");
            }
            return new CheckResult(false, 0,
                "本单位没有可用的模型钥匙，不能关闭计费；请先在「AI 模型与钥匙」配置可用钥匙");
        } catch (Exception e) {
            log.warn("[AssistantBillingGuard] 模型钥匙校验失败, 拒绝关闭计费 tenant={}", tenantId, e);
            return new CheckResult(false, 0, "模型钥匙校验失败，暂时不能关闭计费，请稍后再试");
        }
    }

    /** 模块开关层（ruoyi-system）通过跨模块端口调用；只校验计费模块的关闭方向。 */
    @Override
    public String moduleKey() {
        return ModuleKeys.BILLING;
    }

    /** 写前断言：无可用钥匙抛 409 人话错误。 */
    @Override
    public void assertCanDisable(String tenantId) {
        CheckResult result = check(tenantId);
        if (!result.canDisable()) {
            throw new ServiceException(result.reason(), 409);
        }
    }

    private boolean hasUsableKey(AiConfigVo vo) {
        if (vo == null) {
            return false;
        }
        if (Boolean.TRUE.equals(vo.getAccessConfigured())) {
            return true;
        }
        // 兼容少量未接接入层、仅在 ai_config 行里保存钥匙的历史行：mask 后的 apiKeyMask
        // 只有真实 key 才会出现前后缀（纯空白统一返回 MASKED_KEY）。
        String mask = vo.getApiKeyMask();
        return mask != null && !mask.isBlank() && !"******".equals(mask.trim());
    }
}
