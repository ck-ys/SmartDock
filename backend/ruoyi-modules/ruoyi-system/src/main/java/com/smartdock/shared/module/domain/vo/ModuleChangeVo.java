package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 一行变更：哪个模块、从什么状态到什么状态。
 *
 * @author smartdock
 */
@Data
public class ModuleChangeVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String moduleKey;

    private String label;

    /** 改之前：0=开 1=关 */
    private String before;

    /** 改之后：0=开 1=关 */
    private String after;
}
