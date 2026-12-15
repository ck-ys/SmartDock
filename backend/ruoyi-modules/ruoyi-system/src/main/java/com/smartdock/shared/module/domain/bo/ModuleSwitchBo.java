package com.smartdock.shared.module.domain.bo;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单个业务模块的开关入参。
 *
 * <p>请求体不接受 tenant_id：租户从登录上下文取，操作人从 LoginHelper 取，防止越权改别人的模块。</p>
 *
 * @author smartdock
 */
@Data
public class ModuleSwitchBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "模块不能为空")
    @Pattern(regexp = "profile|billing|risk|mission|file_security", message = "未知的业务模块")
    private String moduleKey;

    /** 0=打开 1=关闭 */
    @NotBlank(message = "状态不能为空")
    @Pattern(regexp = "[01]", message = "状态只能是 0（打开）或 1（关闭）")
    private String status;

    /** 为什么改（给人看的一句话，进审计） */
    @NotBlank(message = "请填写改动原因")
    @Size(min = 2, max = 64, message = "改动原因 2 到 64 个字")
    private String reason;

    /** 依赖不满足时是否连带处理：true = 连带打开 / 连带关闭，false = 拒绝 */
    private Boolean cascade;

    /** 不许出现在请求体里；带了直接判为非法入参 */
    private String tenantId;

    @AssertTrue(message = "租户由登录态决定，请求体里不能带 tenantId")
    public boolean isTenantIdAbsent() {
        return tenantId == null;
    }

    public boolean isOpen() {
        return "0".equals(status);
    }

    public boolean isCascade() {
        return Boolean.TRUE.equals(cascade);
    }
}
