package org.dromara.common.core.domain.model;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.validator.constraints.Length;

/**
 * 用户注册对象
 *
 * @author Lion Li
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class RegisterBody extends LoginBody {

    /**
     * 用户名
     */
    @NotBlank(message = "{user.username.not.blank}")
    @Length(min = 2, max = 30, message = "{user.username.length.valid}")
    private String username;

    /**
     * 用户密码
     */
    @NotBlank(message = "{user.password.not.blank}")
    @Length(min = 5, max = 30, message = "{user.password.length.valid}")
//    @Pattern(regexp = RegexConstants.PASSWORD, message = "{user.password.format.valid}")
    private String password;

    /**
     * 用户类型
     */
    private String userType;

    /**
     * 成员邀请码（Q5-1）：带邀请码时按邀请记录绑定单位与成员角色，可绕过注册开关
     */
    @Length(max = 128, message = "邀请码长度不正确")
    private String inviteCode;

    /**
     * 昵称（选填，缺省取登录账号）
     */
    @Length(max = 30, message = "昵称长度不正确")
    private String nickName;

    /**
     * 手机号（选填）
     */
    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号码格式不正确")
    private String phonenumber;

    /**
     * 邮箱（选填）
     */
    @Email(message = "邮箱格式不正确")
    @Length(max = 50, message = "邮箱长度不正确")
    private String email;

}
