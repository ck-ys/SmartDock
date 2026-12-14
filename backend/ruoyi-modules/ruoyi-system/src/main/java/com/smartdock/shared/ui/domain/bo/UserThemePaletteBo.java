package com.smartdock.shared.ui.domain.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 外观色板偏好（平台转向 Q4，2026-12-14）。
 *
 * <p>{@code themePalette} 传 warm / cool 表示个人选择；传空串表示清掉个人选择、跟随租户默认。</p>
 */
@Data
public class UserThemePaletteBo {

    /**
     * warm / cool；空 = 跟随租户默认
     */
    @Size(max = 16, message = "色板取值长度不能超过 16")
    private String themePalette;
}
