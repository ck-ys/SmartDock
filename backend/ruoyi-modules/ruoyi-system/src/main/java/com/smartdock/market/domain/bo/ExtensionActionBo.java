package com.smartdock.market.domain.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 市场按扩展键动作的入参（install / toggle / update / uninstall 共用）。
 *
 * @author smartdock
 */
@Data
public class ExtensionActionBo {

    @NotBlank(message = "extKey 不能为空")
    private String extKey;
}
