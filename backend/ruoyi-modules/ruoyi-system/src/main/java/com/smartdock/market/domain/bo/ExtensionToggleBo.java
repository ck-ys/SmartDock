package com.smartdock.market.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 启停入参（平台转向 B6）：true=启用 / false=停用，别的形态校验直接拒。
 *
 * @author smartdock
 */
@Data
public class ExtensionToggleBo {

    @NotBlank(message = "extKey 不能为空")
    private String extKey;

    @NotNull(message = "enabled 不能为空")
    private Boolean enabled;
}
