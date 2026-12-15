package com.smartdock.shared.module.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 套用组合的入参：MINIMAL（推荐组合：画像 + 任务）/ CLOSE_ALL（全部关闭）。
 *
 * @author smartdock
 */
@Data
public class ModulePresetBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "组合不能为空")
    @Pattern(regexp = "MINIMAL|CLOSE_ALL", message = "未知的组合")
    private String preset;

    /** 可不填；不填时审计里记 apply_recommended:<组合> */
    @Size(max = 64, message = "原因最多 64 个字")
    private String reason;
}
