package com.smartdock.shared.invite.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.invite.domain.UserInvite;
import com.smartdock.shared.invite.domain.vo.InviteListItemVo;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;

import java.util.Date;

/**
 * 成员邀请 数据层（Q5-1）。
 *
 * <p>全部语句显式写 tenant_id / token_hash 条件并忽略租户拦截器：匿名查看与注册没有租户上下文，
 * 管理端也要保证跨租户 id 查不到；过期与消费判定一律用 DB 时钟 clock_timestamp()。</p>
 *
 * @author smartdock
 */
public interface SysUserInviteMapper extends BaseMapperPlus<UserInvite, UserInvite> {

    /** 新建邀请；expire_at 由数据库时钟 +24 小时，创建时间同取 DB 时钟 */
    @Insert("insert into sys_user_invite (id, tenant_id, token_hash, inviter_user_id, role_id, expire_at, "
        + "create_dept, create_by, create_time, update_by, update_time) values ("
        + "#{id}, #{tenantId}, #{tokenHash}, #{inviterUserId}, #{roleId}, "
        + "clock_timestamp() + interval '24 hours', #{createDept}, #{createBy}, clock_timestamp(), "
        + "#{updateBy}, clock_timestamp())")
    @InterceptorIgnore(tenantLine = "true")
    int insertInvite(UserInvite invite);

    /** 读回 DB 写入的过期时间，作为创建响应返回 */
    @Select("select expire_at from sys_user_invite where id = #{id}")
    @InterceptorIgnore(tenantLine = "true")
    Date selectExpireAt(@Param("id") Long id);

    /** 按哈希取有效邀请：未使用、未撤销、未过期（DB 时钟） */
    @Select("select id, tenant_id, token_hash, inviter_user_id, role_id, expire_at, used_at, used_by_user_id, "
        + "revoked_at, create_by, create_time from sys_user_invite "
        + "where token_hash = #{tokenHash} and used_at is null and revoked_at is null "
        + "and expire_at > clock_timestamp()")
    @InterceptorIgnore(tenantLine = "true")
    UserInvite selectValidByHash(@Param("tokenHash") String tokenHash);

    /**
     * 原子消费：条件更新把「未使用 + 未撤销 + 未过期」当同一道门，双并发只有一个更新行数为 1；
     * 更新失败的一方抛异常回滚已插入的账号，避免孤儿用户。
     */
    @Update("update sys_user_invite set used_at = clock_timestamp(), used_by_user_id = #{usedByUserId}, "
        + "update_by = #{updateBy}, update_time = clock_timestamp() "
        + "where token_hash = #{tokenHash} and used_at is null and revoked_at is null "
        + "and expire_at > clock_timestamp()")
    @InterceptorIgnore(tenantLine = "true")
    int consume(@Param("tokenHash") String tokenHash, @Param("usedByUserId") Long usedByUserId,
                @Param("updateBy") Long updateBy);

    /** 撤销：只允许当前租户未使用、未撤销、未过期的邀请；跨租户 id 影响 0 行 */
    @Update("update sys_user_invite set revoked_at = clock_timestamp(), update_by = #{operatorId}, "
        + "update_time = clock_timestamp() where id = #{id} and tenant_id = #{tenantId} "
        + "and used_at is null and revoked_at is null and expire_at > clock_timestamp()")
    @InterceptorIgnore(tenantLine = "true")
    int revoke(@Param("id") Long id, @Param("tenantId") String tenantId,
               @Param("operatorId") Long operatorId);

    /** 当前租户邀请记录分页（不返回 token/hash；状态用 DB 时钟推导） */
    @Select("select i.id, u.user_name as inviter_name, r.role_name as role_name, "
        + "case when i.used_at is not null then 'USED' "
        + "when i.revoked_at is not null then 'REVOKED' "
        + "when i.expire_at <= clock_timestamp() then 'EXPIRED' "
        + "else 'PENDING' end as status, "
        + "i.expire_at, i.used_at, i.create_time as created_at "
        + "from sys_user_invite i "
        + "left join sys_user u on u.user_id = i.inviter_user_id "
        + "left join sys_role r on r.role_id = i.role_id "
        + "where i.tenant_id = #{tenantId} "
        + "order by i.create_time desc, i.id desc")
    @InterceptorIgnore(tenantLine = "true")
    Page<InviteListItemVo> selectInvitePage(@Param("page") Page<InviteListItemVo> page,
                                            @Param("tenantId") String tenantId);

    /** 启用且未删除的租户名；租户停用/删除时邀请视为无效 */
    @Select("select company_name from sys_tenant where tenant_id = #{tenantId} "
        + "and del_flag = '0' and status = '0' limit 1")
    @InterceptorIgnore(tenantLine = "true")
    String selectActiveTenantName(@Param("tenantId") String tenantId);

    /** 启用且未删除的角色名（同租户）；角色停用/删除时邀请视为无效 */
    @Select("select role_name from sys_role where role_id = #{roleId} and tenant_id = #{tenantId} "
        + "and del_flag = '0' and status = '0' limit 1")
    @InterceptorIgnore(tenantLine = "true")
    String selectActiveRoleName(@Param("tenantId") String tenantId, @Param("roleId") Long roleId);

    /** 同租户按 role_key 取角色 ID（邀请默认绑 member） */
    @Select("select role_id from sys_role where tenant_id = #{tenantId} and role_key = #{roleKey} "
        + "and del_flag = '0' and status = '0' order by role_id limit 1")
    @InterceptorIgnore(tenantLine = "true")
    Long selectRoleIdByKeyAndTenant(@Param("tenantId") String tenantId, @Param("roleKey") String roleKey);

    /** 邀请注册查重：同租户未删除账号 */
    @Select("select exists(select 1 from sys_user where tenant_id = #{tenantId} "
        + "and user_name = #{userName} and del_flag = '0')")
    @InterceptorIgnore(tenantLine = "true")
    boolean existsUserName(@Param("tenantId") String tenantId, @Param("userName") String userName);

    @Select("select exists(select 1 from sys_user where tenant_id = #{tenantId} "
        + "and phonenumber = #{phonenumber} and del_flag = '0' and coalesce(phonenumber, '') <> '')")
    @InterceptorIgnore(tenantLine = "true")
    boolean existsPhone(@Param("tenantId") String tenantId, @Param("phonenumber") String phonenumber);

    @Select("select exists(select 1 from sys_user where tenant_id = #{tenantId} "
        + "and lower(email) = lower(#{email}) and del_flag = '0' and coalesce(email, '') <> '')")
    @InterceptorIgnore(tenantLine = "true")
    boolean existsEmail(@Param("tenantId") String tenantId, @Param("email") String email);

    /**
     * 分批清理：(1) 已使用/已撤销超过 30 天的终态记录；(2) 过期未使用超过 7 天的记录。
     * 有效期内与近期记录全部保留；删除幂等，多实例重复跑只会删到不相交的行。
     */
    @Delete("delete from sys_user_invite where ctid in ("
        + "select ctid from sys_user_invite where "
        + "(used_at is not null and used_at < clock_timestamp() - interval '30 days') "
        + "or (revoked_at is not null and revoked_at < clock_timestamp() - interval '30 days') "
        + "or (used_at is null and revoked_at is null and expire_at < clock_timestamp() - interval '7 days') "
        + "limit #{limit})")
    @InterceptorIgnore(tenantLine = "true")
    int deleteExpiredBatch(@Param("limit") int limit);
}
