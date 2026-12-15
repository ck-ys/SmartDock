package com.smartdock.shared.module.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 一项部署级熔断（运维开关）在目录里的样子。
 *
 * @author smartdock
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ModuleBreakerVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 开关名（同一模块内唯一） */
    private String itemKey;

    /** 给人看的名字 */
    private String label;

    /** 现在开着没有 */
    private boolean on;
}
