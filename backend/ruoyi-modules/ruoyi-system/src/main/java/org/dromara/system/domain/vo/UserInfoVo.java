package org.dromara.system.domain.vo;

import lombok.Data;

import java.util.Set;

/**
 * 登录用户信息
 *
 * @author Michelle.Chung
 */
@Data
public class UserInfoVo {

    /**
     * 用户基本信息
     */
    private SysUserVo user;

    /** 头像 OSS ID，前端通过受控预览接口读取私有资源。 */
    private Long avatarOssId;

    /**
     * 菜单权限
     */
    private Set<String> permissions;

    /**
     * 角色权限
     */
    private Set<String> roles;

    /**
     * 租户默认外观色板（平台转向 Q4）：warm / cool；没配为 null，前端回落到包默认暖纸
     */
    private String themePaletteDefault;

}
