package com.smartdock.shared.security.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 强制改密标记的定向读写（B5 §2）。
 *
 * <p>只碰 {@code sys_user.pwd_change_required} 一列：按请求直读、不缓存、不进会话快照——
 * 管理员刚重置完，下一次请求就要生效。tenant 插件在正常登录请求里会补 {@code tenant_id} 条件；
 * 拦截器只在已登录时调用。</p>
 *
 * @author smartdock
 */
public interface PwdChangeMapper {

    /** 主键查标记；用户不存在返回 null */
    @Select("select pwd_change_required from sys_user where user_id = #{userId}")
    String selectPwdChangeRequired(@Param("userId") Long userId);

    /** 置一（重置后）/ 清零（改密成功后） */
    @Update("update sys_user set pwd_change_required = #{required}, update_time = clock_timestamp() "
        + "where user_id = #{userId}")
    int updatePwdChangeRequired(@Param("userId") Long userId, @Param("required") String required);
}
