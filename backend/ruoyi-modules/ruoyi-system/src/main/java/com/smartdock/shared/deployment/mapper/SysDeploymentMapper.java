package com.smartdock.shared.deployment.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.shared.deployment.domain.SysDeployment;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.system.domain.SysUser;

import java.util.List;

/**
 * 部署形态表 数据层。表是全局单行，所有语句都显式写 id = 1 或显式条件，不让租户插件插手。
 *
 * @author smartdock
 */
public interface SysDeploymentMapper extends BaseMapper<SysDeployment> {

    @Select("select id, mode, owner_user_id, version, confirmed_at, updated_by, updated_at from sys_deployment where id = 1")
    SysDeployment selectRow();

    @Select("select id, mode, owner_user_id, version, confirmed_at, updated_by, updated_at from sys_deployment where id = 1 for update")
    SysDeployment selectRowForUpdate();

    /**
     * 只换 owner、形态不动（首启补 owner 用）。不碰 confirmed_at：补 owner 不等于 owner 确认过形态。
     *
     * @return 更新行数；0 = 版本对不上，被别人先改了
     */
    @Update("update sys_deployment set mode = #{mode}, owner_user_id = #{ownerUserId}, version = version + 1, "
        + "updated_by = #{updatedBy}, updated_at = clock_timestamp() where id = 1 and version = #{expectedVersion}")
    int updateMode(@Param("mode") String mode, @Param("ownerUserId") Long ownerUserId,
                   @Param("expectedVersion") Long expectedVersion, @Param("updatedBy") Long updatedBy);

    /**
     * 改形态并记下「owner 已确认」。
     *
     * @return 更新行数；0 = 版本对不上，被别人先改了
     */
    @Update("update sys_deployment set mode = #{mode}, owner_user_id = #{ownerUserId}, version = version + 1, "
        + "confirmed_at = clock_timestamp(), updated_by = #{updatedBy}, updated_at = clock_timestamp() "
        + "where id = 1 and version = #{expectedVersion}")
    int switchMode(@Param("mode") String mode, @Param("ownerUserId") Long ownerUserId,
                   @Param("expectedVersion") Long expectedVersion, @Param("updatedBy") Long updatedBy);

    /**
     * 形态不变、只记「owner 已确认」（首启向导点「保持不变，继续」走这里）。
     *
     * @return 更新行数；0 = 已经确认过，或版本对不上
     */
    @Update("update sys_deployment set confirmed_at = clock_timestamp(), version = version + 1, "
        + "updated_by = #{updatedBy}, updated_at = clock_timestamp() where id = 1 and version = #{expectedVersion} "
        + "and confirmed_at is null")
    int confirmMode(@Param("expectedVersion") Long expectedVersion, @Param("updatedBy") Long updatedBy);

    /**
     * 与「建租户 / 加成员」互斥的咨询锁（事务级，提交自动释放）。改形态先拿它再锁行：
     * 不然会读到「只有 1 个成员」→ 别人同时加了成员 → 回退提交，形态和数据边界对不上。
     */
    @Select("select count(*) from (select pg_advisory_xact_lock(hashtext('smartdock:deployment:mode'))) l")
    @InterceptorIgnore(tenantLine = "true")
    long lockMode();

    /** 未删除的租户数（全平台） */
    @Select("select count(*) from sys_tenant where del_flag = '0'")
    @InterceptorIgnore(tenantLine = "true")
    long countTenants();

    /** 某个账号是否启用且未删除（改形态时校验带过去的 owner 还有效） */
    @Select("select count(*) from sys_user where user_id = #{userId} and del_flag = '0' and status = '0'")
    @InterceptorIgnore(tenantLine = "true")
    long countActiveUser(@Param("userId") Long userId);

    /** 启用且未删除的账号数（全平台） */
    @Select("select count(*) from sys_user where del_flag = '0' and status = '0'")
    @InterceptorIgnore(tenantLine = "true")
    long countActiveUsers();

    /**
     * 分给了「owner 之外的人」、又不是普通成员的角色名（去重）。
     * 回退条件之一：还有人挂着 member 之外的角色（租户管理员这类），就不能回小团队 / 单人；
     * 普通成员不算，小团队本来就允许多人。
     *
     * @param ownerUserId 平台 owner；为空时传 -1（没有 owner 可排除，所有启用账号的角色都算）
     */
    @Select("select distinct r.role_name from sys_role r "
        + "join sys_user_role ur on ur.role_id = r.role_id "
        + "join sys_user u on u.user_id = ur.user_id and u.del_flag = '0' and u.status = '0' "
        + "where r.del_flag = '0' and r.role_key <> 'member' and u.user_id <> #{ownerUserId} "
        + "order by r.role_name")
    @InterceptorIgnore(tenantLine = "true")
    List<String> selectRolesBeyondOwner(@Param("ownerUserId") Long ownerUserId);

    /**
     * 某租户下「启用、未删除、挂着 superadmin 角色」的账号数（首启判据：0 = 还没有负责人）。
     * 显式写租户条件并忽略租户插件——首启请求没有登录态，不能让插件把条件拼歪。
     */
    @Select("select count(*) from sys_user u "
        + "join sys_user_role ur on ur.user_id = u.user_id "
        + "join sys_role r on r.role_id = ur.role_id "
        + "where u.del_flag = '0' and u.status = '0' and u.tenant_id = #{tenantId} "
        + "and r.del_flag = '0' and r.status = '0' and r.tenant_id = #{tenantId} and r.role_key = 'superadmin'")
    @InterceptorIgnore(tenantLine = "true")
    long countEnabledSuperAdmins(@Param("tenantId") String tenantId);

    /** 某租户的超管角色 id（首启建 owner 时绑定用） */
    @Select("select role_id from sys_role where tenant_id = #{tenantId} and role_key = 'superadmin' "
        + "and del_flag = '0' and status = '0' order by role_id limit 1")
    @InterceptorIgnore(tenantLine = "true")
    Long selectSuperAdminRoleId(@Param("tenantId") String tenantId);

    /**
     * 某账号绑定且生效的全局角色 key（平台管理员判据用；不走角色服务，避免租户上下文把结果裁掉）。
     * 只认平台租户 000000 的角色：租户本地同名 role_key='platform_admin' 不构成平台管理员（D17 收口）。
     */
    @Select("select r.role_key from sys_role r join sys_user_role ur on ur.role_id = r.role_id "
        + "where ur.user_id = #{userId} and r.del_flag = '0' and r.status = '0' "
        + "and r.tenant_id = '000000'")
    @InterceptorIgnore(tenantLine = "true")
    List<String> selectRoleKeys(@Param("userId") Long userId);

    /** 转交负责人：按 id 取用户（不限租户，由服务层比较租户与删除标记） */
    @Select("select user_id, tenant_id, user_name, nick_name, user_type, status, del_flag "
        + "from sys_user where user_id = #{userId}")
    @InterceptorIgnore(tenantLine = "true")
    SysUser selectUserForTransfer(@Param("userId") Long userId);

    /** 按 role_key 取角色 ID；全局角色 platform_admin 的 tenantId 传 000000 */
    @Select("select role_id from sys_role where tenant_id = #{tenantId} and role_key = #{roleKey} "
        + "and del_flag = '0' and status = '0' order by role_id limit 1")
    @InterceptorIgnore(tenantLine = "true")
    Long selectRoleIdByKeyAndTenant(@Param("tenantId") String tenantId, @Param("roleKey") String roleKey);

    /** 移除旧 owner 的平台管理员类角色绑定（platform_admin / superadmin） */
    @Delete("delete from sys_user_role ur using sys_role r where ur.role_id = r.role_id "
        + "and ur.user_id = #{userId} and r.role_key in ('platform_admin', 'superadmin')")
    @InterceptorIgnore(tenantLine = "true")
    int deletePlatformAdminBindings(@Param("userId") Long userId);

    /** 幂等授予角色：已有绑定不插入，重复转交/重试不产生重复行 */
    @Insert("insert into sys_user_role (user_id, role_id) select #{userId}, #{roleId} "
        + "where not exists (select 1 from sys_user_role where user_id = #{userId} and role_id = #{roleId})")
    @InterceptorIgnore(tenantLine = "true")
    int grantRoleIfAbsent(@Param("userId") Long userId, @Param("roleId") Long roleId);

    /** CAS 转交负责人：owner 换人 + version 自增；版本不匹配返回 0 */
    @Update("update sys_deployment set owner_user_id = #{newOwnerUserId}, version = version + 1, "
        + "updated_by = #{updatedBy}, updated_at = clock_timestamp() "
        + "where id = 1 and version = #{expectedVersion}")
    @InterceptorIgnore(tenantLine = "true")
    int transferOwner(@Param("newOwnerUserId") Long newOwnerUserId,
                      @Param("expectedVersion") Long expectedVersion,
                      @Param("updatedBy") Long updatedBy);
}
