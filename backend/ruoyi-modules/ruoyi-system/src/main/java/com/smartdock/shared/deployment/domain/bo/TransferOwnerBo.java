package com.smartdock.shared.deployment.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 转交负责人入参（Q5-1）：必须二次确认目标登录账号，可带读到版本号防并发双转。
 *
 * @author smartdock
 */
@Data
public class TransferOwnerBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 目标账号 ID */
    @NotNull(message = "请选择要转交的目标账号")
    private Long targetUserId;

    /** 页面读到的部署版本号；传了就必须与当前一致 */
    private Long expectedVersion;

    /** 二次确认：必须等于目标账号的 user_name */
    @NotBlank(message = "请输入目标登录账号以确认转交")
    @Size(max = 30, message = "确认账号长度不正确")
    private String confirmUserName;
}
