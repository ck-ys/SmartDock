package org.dromara.system.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.annotation.DataColumn;
import org.dromara.common.mybatis.annotation.DataPermission;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.vo.SysUserExportVo;
import org.dromara.system.domain.vo.SysUserVo;

import java.util.List;

/**
 * 用户表 数据层
 *
 * @author Lion Li
 */
public interface SysUserMapper extends BaseMapperPlus<SysUser, SysUserVo> {

    /**
     * 分页查询用户列表，并进行数据权限控制
     *
     * @param page         分页参数
     * @param queryWrapper 查询条件
     * @return 分页的用户信息
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "dept_id"),
        @DataColumn(key = "userName", value = "create_by")
    })
    default Page<SysUserVo> selectPageUserList(Page<SysUser> page, Wrapper<SysUser> queryWrapper) {
        return this.selectVoPage(page, queryWrapper);
    }

    /**
     * 查询用户列表，并进行数据权限控制
     *
     * @param queryWrapper 查询条件
     * @return 用户信息集合
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "dept_id"),
        @DataColumn(key = "userName", value = "create_by")
    })
    default List<SysUserVo> selectUserList(Wrapper<SysUser> queryWrapper) {
        return this.selectVoList(queryWrapper);
    }

    /**
     * 根据条件分页查询用户列表
     *
     * @param queryWrapper 查询条件
     * @return 用户信息集合信息
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "d.dept_id"),
        @DataColumn(key = "userName", value = "u.create_by")
    })
    List<SysUserExportVo> selectUserExportList(@Param(Constants.WRAPPER) Wrapper<SysUser> queryWrapper);

    /**
     * 根据条件分页查询已配用户角色列表
     *
     * @param page         分页信息
     * @param queryWrapper 查询条件
     * @return 用户信息集合信息
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "d.dept_id"),
        @DataColumn(key = "userName", value = "u.create_by")
    })
    Page<SysUserVo> selectAllocatedList(@Param("page") Page<SysUser> page, @Param(Constants.WRAPPER) Wrapper<SysUser> queryWrapper);

    /**
     * 根据条件分页查询未分配用户角色列表
     *
     * @param queryWrapper 查询条件
     * @return 用户信息集合信息
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "d.dept_id"),
        @DataColumn(key = "userName", value = "u.create_by")
    })
    Page<SysUserVo> selectUnallocatedList(@Param("page") Page<SysUser> page, @Param(Constants.WRAPPER) Wrapper<SysUser> queryWrapper);

    /**
     * 根据用户ID统计用户数量
     *
     * @param userId 用户ID
     * @return 用户数量
     */
    @DataPermission({
        @DataColumn(key = "deptName", value = "dept_id"),
        @DataColumn(key = "userName", value = "create_by")
    })
    default long countUserById(Long userId) {
        return this.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUserId, userId));
    }

    /**
     * 根据条件更新用户数据
     *
     * @param user          要更新的用户实体
     * @param updateWrapper 更新条件封装器
     * @return 更新操作影响的行数
     */
    @Override
    @DataPermission({
        @DataColumn(key = "deptName", value = "dept_id"),
        @DataColumn(key = "userName", value = "create_by")
    })
    int update(@Param(Constants.ENTITY) SysUser user, @Param(Constants.WRAPPER) Wrapper<SysUser> updateWrapper);

    /**
     * 根据用户ID更新用户数据
     *
     * @param user 要更新的用户实体
     * @return 更新操作影响的行数
     */
    @Override
    @DataPermission({
        @DataColumn(key = "deptName", value = "dept_id"),
        @DataColumn(key = "userName", value = "create_by")
    })
    int updateById(@Param(Constants.ENTITY) SysUser user);

    /**
     * 数同租户内除指定用户外仍在岗的管理员数量（最后管理员护栏，Q20-1邑1 2026-12-16）。
     *
     * <p>管理员口径：租户管理员角色 {@code admin} 或平台超管角色 {@code superadmin}，
     * 且账号未删除、未停用。显式租户谓词 + 忽略租户插件，避免平台管理员跨租户操作时被
     * 当前会话租户条件裁错。</p>
     *
     * @param tenantId      租户编号
     * @param excludeUserId 被操作的账号
     * @return 其它可用管理员数
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT count(DISTINCT u.user_id) FROM sys_user u"
        + " JOIN sys_user_role ur ON ur.user_id = u.user_id"
        + " JOIN sys_role r ON r.role_id = ur.role_id"
        + " WHERE u.tenant_id = #{tenantId} AND u.del_flag = '0' AND u.status = '0'"
        + " AND u.user_id <> #{excludeUserId} AND u.user_id <> 1"
        + " AND r.del_flag = '0' AND r.role_key IN ('admin', 'superadmin')")
    long countActiveAdmins(@Param("tenantId") String tenantId, @Param("excludeUserId") Long excludeUserId);

    /**
     * 数同租户内全部仍在岗的管理员数量（最后管理员护栏·批量删除用）。
     *
     * <p>批量删除同一租户的多个管理员时，逐个「排除某个目标」会把批内其他管理员算成剩余
     * 管理员而放行；这里取整租户总数，服务层减去批内活跃管理员目标数后再判断是否会被删空。</p>
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT count(DISTINCT u.user_id) FROM sys_user u"
        + " JOIN sys_user_role ur ON ur.user_id = u.user_id"
        + " JOIN sys_role r ON r.role_id = ur.role_id"
        + " WHERE u.tenant_id = #{tenantId} AND u.del_flag = '0' AND u.status = '0'"
        + " AND u.user_id <> 1"
        + " AND r.del_flag = '0' AND r.role_key IN ('admin', 'superadmin')")
    long countActiveAdminsInTenant(@Param("tenantId") String tenantId);

    /** Q20-1 状态守卫：按 ID+租户取账号状态（显式谓词，绕过租户插件） */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM sys_user WHERE user_id = #{userId} AND tenant_id = #{tenantId} AND del_flag = '0'")
    SysUser selectState(@Param("tenantId") String tenantId, @Param("userId") Long userId);


    /** Q20-1 租户注销：该租户全部用户 ID（含软删，供助手域清数据） */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT user_id FROM sys_user WHERE tenant_id = #{tenantId}")
    List<Long> selectTenantUserIds(@Param("tenantId") String tenantId);

    /** Q20-1 到期提醒：该租户在岗管理员用户 ID */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT DISTINCT u.user_id FROM sys_user u"
        + " JOIN sys_user_role ur ON ur.user_id = u.user_id"
        + " JOIN sys_role r ON r.role_id = ur.role_id"
        + " WHERE u.tenant_id = #{tenantId} AND u.del_flag = '0' AND u.status = '0'"
        + " AND r.del_flag = '0' AND r.role_key IN ('admin', 'superadmin')")
    List<Long> selectTenantAdminUserIds(@Param("tenantId") String tenantId);
}
