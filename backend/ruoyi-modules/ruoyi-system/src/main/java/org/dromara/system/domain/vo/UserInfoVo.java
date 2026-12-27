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
     * true = 必须先修改密码才能用（首装 owner 首登 / 管理员建的成员 / 重置过的账号）
     */
    private boolean pwdChangeRequired;

    /**
     * true = 这个账号的密码还是仓里出厂的默认密码（只软提示，不挡人）
     */
    private boolean defaultPwdPrompt;

    /**
     * 菜单权限
     */
    private Set<String> permissions;

    /**
     * 角色权限
     */
    private Set<String> roles;

    /**
     * 本人外观色板偏好（平台转向 Q4）：warm / cool；空 = 跟随租户默认。
     * 只随「当前登录人信息」下发，不进管理侧通用用户 VO（数据最小化，多审回修 2026-12-14）
     */
    private String themePalette;

    /**
     * 租户默认外观色板（平台转向 Q4）：warm / cool；没配为 null，前端回落到包默认暖纸
     */
    private String themePaletteDefault;

    /**
     * true = 当前登录人是演示账号（演示模式板 Q7，2026-12-24）：前端据此显示顶部演示细条。
     * 按账号判断、不按租户；只随「当前登录人信息」下发
     */
    private boolean demoAccount;

}
