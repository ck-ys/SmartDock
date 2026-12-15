package com.smartdock.shared.deployment.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 现在能不能回退到上一级：三项条件逐项给出来，页面照着画，不在前端另算一套。
 *
 * @author smartdock
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentDowngradeVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 三项都满足才是 true */
    private boolean allowed;

    /** 回退目标：org → shared、shared → solo；solo 已是最低一级，为 null */
    private String target;

    /** 三项条件：成员数 ≤ 1 / 租户数 = 1 / owner 之外的角色 = 0；solo 时是空列表 */
    private List<DeploymentCheckVo> checks = new ArrayList<>();
}
