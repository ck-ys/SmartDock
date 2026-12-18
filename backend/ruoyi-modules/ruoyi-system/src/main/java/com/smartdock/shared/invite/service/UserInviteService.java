package com.smartdock.shared.invite.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.invite.domain.InviteRegistration;
import com.smartdock.shared.invite.domain.InviteTokens;
import com.smartdock.shared.invite.domain.UserInvite;
import com.smartdock.shared.invite.domain.vo.InviteCreateVo;
import com.smartdock.shared.invite.domain.vo.InviteInfoVo;
import com.smartdock.shared.invite.domain.vo.InviteListItemVo;
import com.smartdock.shared.invite.mapper.SysUserInviteMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

/**
 * 邀请成员编排（Q5-1）：创建 / 匿名查看 / 列表 / 撤销 / 邀请注册。
 *
 * <p>令牌明文只在创建响应出现一次，库里只存 SHA-256 hex；过期与消费条件全部写在 SQL 里并用
 * DB 时钟判定。邀请注册事务顺序：校验有效邀请 → 插入 sys_user → 插入 sys_user_role(member)
 * → 原子消费邀请（affected != 1 抛异常整笔回滚，双并发只成功一次且不留孤儿用户）。</p>
 *
 * @author smartdock
 */
@RequiredArgsConstructor
@Service
public class UserInviteService {

    /** 邀请链接相对路径前缀（前端拼站点 origin） */
    public static final String INVITE_PATH_PREFIX = "/register?invite=";

    private static final int DEFAULT_PAGE_NUM = 1;
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 100;

    private final SysUserInviteMapper inviteMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final InviteCreateRateLimiter rateLimiter;

    /**
     * 创建邀请（管理端）：默认绑定当前租户 member 角色，24 小时过期。
     */
    @Transactional(rollbackFor = Exception.class)
    public InviteCreateVo createInvite(Long inviterUserId, String tenantId) {
        if (inviterUserId == null || StringUtils.isBlank(tenantId)) {
            throw new ServiceException("无法确定当前单位，请重新登录后重试");
        }
        if (!rateLimiter.tryAcquire(tenantId, inviterUserId)) {
            throw new ServiceException("创建邀请过于频繁（每小时最多 " + InviteCreateRateLimiter.LIMIT_PER_WINDOW
                + " 条），请稍后再试");
        }
        if (StringUtils.isBlank(inviteMapper.selectActiveTenantName(tenantId))) {
            throw new ServiceException("当前单位不存在或已停用，无法创建邀请");
        }
        Long memberRoleId = inviteMapper.selectRoleIdByKeyAndTenant(tenantId, DeploymentModes.MEMBER_ROLE);
        if (memberRoleId == null) {
            throw new ServiceException("当前单位未配置成员角色（member），请先在角色管理中启用");
        }

        String rawToken = InviteTokens.generate();
        UserInvite invite = new UserInvite();
        invite.setId(IdWorker.getId());
        invite.setTenantId(tenantId);
        invite.setTokenHash(InviteTokens.hash(rawToken));
        invite.setInviterUserId(inviterUserId);
        invite.setRoleId(memberRoleId);
        invite.setCreateBy(inviterUserId);
        invite.setUpdateBy(inviterUserId);
        if (inviteMapper.insertInvite(invite) != 1) {
            throw new ServiceException("创建邀请失败，请重试");
        }
        Date expireAt = inviteMapper.selectExpireAt(invite.getId());
        if (expireAt == null) {
            throw new ServiceException("创建邀请失败，请重试");
        }

        InviteCreateVo vo = new InviteCreateVo();
        vo.setId(invite.getId());
        vo.setToken(rawToken);
        vo.setExpireAt(expireAt);
        vo.setInvitePath(INVITE_PATH_PREFIX + rawToken);
        return vo;
    }

    /**
     * 匿名查看邀请信息：无效 / 过期 / 已用 / 已撤销 / 租户或角色停用统一 valid=false，不区分原因。
     */
    public InviteInfoVo getInviteInfo(String rawCode) {
        if (StringUtils.isBlank(rawCode)) {
            return InviteInfoVo.invalid();
        }
        UserInvite invite = inviteMapper.selectValidByHash(InviteTokens.hash(rawCode.trim()));
        if (invite == null) {
            return InviteInfoVo.invalid();
        }
        String tenantName = inviteMapper.selectActiveTenantName(invite.getTenantId());
        String roleName = inviteMapper.selectActiveRoleName(invite.getTenantId(), invite.getRoleId());
        if (StringUtils.isBlank(tenantName) || StringUtils.isBlank(roleName)) {
            return InviteInfoVo.invalid();
        }
        InviteInfoVo vo = new InviteInfoVo();
        vo.setValid(true);
        vo.setTenantName(tenantName);
        vo.setRoleName(roleName);
        vo.setExpireAt(invite.getExpireAt());
        return vo;
    }

    /**
     * 当前租户邀请记录列表（分页封顶 100，防止 pageSize 不传查全表）。
     */
    public TableDataInfo<InviteListItemVo> listInvites(String tenantId, PageQuery pageQuery) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("无法确定当前单位，请重新登录后重试");
        }
        int pageNum = pageQuery == null || pageQuery.getPageNum() == null || pageQuery.getPageNum() < 1
            ? DEFAULT_PAGE_NUM : pageQuery.getPageNum();
        int pageSize = pageQuery == null || pageQuery.getPageSize() == null || pageQuery.getPageSize() < 1
            ? DEFAULT_PAGE_SIZE : Math.min(pageQuery.getPageSize(), MAX_PAGE_SIZE);
        Page<InviteListItemVo> page = new Page<>(pageNum, pageSize);
        Page<InviteListItemVo> result = inviteMapper.selectInvitePage(page, tenantId);
        return TableDataInfo.build(result);
    }

    /**
     * 撤销邀请：只允许当前租户待使用（未使用、未撤销、未过期）的邀请；跨租户 id 与失效邀请统一拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeInvite(Long id, String tenantId, Long operatorId) {
        if (id == null || StringUtils.isBlank(tenantId)) {
            throw new ServiceException("邀请不存在、已失效或不属于当前单位");
        }
        if (inviteMapper.revoke(id, tenantId, operatorId) != 1) {
            throw new ServiceException("邀请不存在、已失效或不属于当前单位");
        }
    }

    /**
     * 带邀请码注册：以邀请记录的租户/角色为准，忽略客户端 tenantId；密码由调用方完成加盐哈希。
     */
    @Transactional(rollbackFor = Exception.class)
    public InviteRegistration registerWithInvite(SysUserBo userBo, String rawInviteCode) {
        if (userBo == null || StringUtils.isBlank(rawInviteCode)) {
            throw new ServiceException("邀请链接无效或已失效");
        }
        String tokenHash = InviteTokens.hash(rawInviteCode.trim());
        UserInvite invite = inviteMapper.selectValidByHash(tokenHash);
        if (invite == null) {
            throw new ServiceException("邀请链接无效或已失效");
        }
        String tenantId = invite.getTenantId();
        if (StringUtils.isBlank(inviteMapper.selectActiveTenantName(tenantId))
            || StringUtils.isBlank(inviteMapper.selectActiveRoleName(tenantId, invite.getRoleId()))) {
            throw new ServiceException("邀请链接无效或已失效");
        }

        String userName = userBo.getUserName();
        if (StringUtils.isBlank(userName)) {
            throw new ServiceException("登录账号不能为空");
        }
        if (inviteMapper.existsUserName(tenantId, userName)) {
            throw new ServiceException("该账号已存在，请更换账号");
        }
        String phone = userBo.getPhonenumber() == null ? "" : userBo.getPhonenumber().trim();
        if (StringUtils.isNotBlank(phone) && inviteMapper.existsPhone(tenantId, phone)) {
            throw new ServiceException("该手机号已被注册");
        }
        String email = userBo.getEmail() == null ? "" : userBo.getEmail().trim().toLowerCase();
        if (StringUtils.isNotBlank(email) && inviteMapper.existsEmail(tenantId, email)) {
            throw new ServiceException("该邮箱已被注册");
        }
        String nickName = StringUtils.isBlank(userBo.getNickName()) ? userName : userBo.getNickName().trim();

        SysUser entity = new SysUser();
        entity.setTenantId(tenantId);
        entity.setUserName(userName);
        entity.setNickName(nickName);
        entity.setUserType(StringUtils.isBlank(userBo.getUserType()) ? "sys_user" : userBo.getUserType());
        entity.setPhonenumber(phone);
        entity.setEmail(email);
        entity.setPassword(userBo.getPassword());
        entity.setStatus(SystemConstants.NORMAL);
        entity.setDelFlag(SystemConstants.NORMAL);
        // 匿名注册：操作人记系统 0，避免把邀请人误写成创建人
        entity.setCreateBy(0L);
        entity.setUpdateBy(0L);
        if (userMapper.insert(entity) != 1 || entity.getUserId() == null) {
            throw new ServiceException("注册失败，请稍后重试");
        }

        SysUserRole link = new SysUserRole();
        link.setUserId(entity.getUserId());
        link.setRoleId(invite.getRoleId());
        if (userRoleMapper.insert(link) != 1) {
            throw new ServiceException("注册失败，请稍后重试");
        }

        // 原子消费：条件不满足（并发被抢 / 刚过期 / 被撤销）则回滚前面的账号与角色绑定
        if (inviteMapper.consume(tokenHash, entity.getUserId(), entity.getUserId()) != 1) {
            throw new ServiceException("邀请链接已失效，请重新获取");
        }
        return new InviteRegistration(tenantId, entity.getUserId(), invite.getRoleId(), userName);
    }
}
