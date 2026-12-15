package com.smartdock.shared.deployment.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 修改部署形态的入参。
 *
 * @author smartdock
 */
@Data
public class DeploymentModeBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "部署形态不能为空")
    @Pattern(regexp = "solo|shared|org", message = "部署形态只能是 solo / shared / org")
    private String mode;

    /** 读到的那一版；期间被别人改过就拒绝，防止两个人同时点 */
    private Long expectedVersion;
}
