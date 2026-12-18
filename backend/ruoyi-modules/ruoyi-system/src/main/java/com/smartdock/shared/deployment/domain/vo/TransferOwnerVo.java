package com.smartdock.shared.deployment.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 转交负责人结果（Q5-1）：随 @Log 响应留审计，只含账号 ID / 账号名 / 部署形态，不含敏感信息。
 *
 * @author smartdock
 */
@Data
public class TransferOwnerVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long oldOwnerUserId;

    private Long newOwnerUserId;

    private String oldOwnerUserName;

    private String newOwnerUserName;

    /** solo / shared / org */
    private String mode;

    /** 转交后的新版本号 */
    private Long version;
}
