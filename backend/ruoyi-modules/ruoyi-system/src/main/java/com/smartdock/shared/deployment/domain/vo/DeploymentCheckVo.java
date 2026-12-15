package com.smartdock.shared.deployment.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 回退的一项条件：当前值、满不满足、不满足时怎么办。
 *
 * @author smartdock
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentCheckVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** members 成员数 / tenants 租户数 / roles owner 之外的角色 */
    private String key;

    /** 条件的一句话（给页面当格子标题） */
    private String label;

    /** 当前值 */
    private Long value;

    /** 满不满足 */
    private boolean ok;

    /** 不满足时给人看的一句话：先处理什么 */
    private String hint;
}
