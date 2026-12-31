package org.dromara.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.service.DeploymentService;
import com.smartdock.shared.deployment.service.OwnerSessionKicker;
import com.smartdock.shared.security.domain.PwdChangeFlags;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.CacheNames;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.utils.DateUtils;

import java.util.Date;
import org.dromara.common.core.domain.dto.UserDTO;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.UserService;
import org.dromara.common.core.utils.*;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysRole;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserPost;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.vo.SysPostVo;
import org.dromara.system.domain.vo.SysRoleVo;
import org.dromara.system.domain.vo.SysUserExportVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.event.UserLifecycleEvent;
import org.dromara.system.mapper.*;
import org.dromara.system.service.ISysUserService;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 用户 业务层处理
 *
 * @author Lion Li
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class SysUserServiceImpl implements ISysUserService, UserService {

    private final SysUserMapper baseMapper;
    private final SysDeptMapper deptMapper;
    private final SysRoleMapper roleMapper;
    private final SysPostMapper postMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysUserPostMapper userPostMapper;
    private final DeploymentService deploymentService;
    /** 会话失效（Q20-1）：停用 / 删除 / 角色变更后旧 token 立即下线 */
    private final OwnerSessionKicker ownerSessionKicker;
    /** 生命周期事件：自动化暂停/转交由 ruoyi-assistant 监听处理 */
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public TableDataInfo<SysUserVo> selectPageUserList(SysUserBo user, PageQuery pageQuery) {
        Page<SysUserVo> page = baseMapper.selectPageUserList(pageQuery.build(), this.buildQueryWrapper(user));
        // 业务批9 Q6(2026-10-14 拍板A): 列表直出角色——原 page 单表查询 roles 恒空(仅单用户详情填充),
        // 改为查完分页后按 userIds 两批查询+内存分组(与 selectUsersByRoleIds 聚合范式一致), 每页固定 2 条 SQL
        fillPageUserRoles(page.getRecords());
        return TableDataInfo.build(page);
    }

    /**
     * 业务批9 Q6: 为分页列表批量填充 roles(角色列展示用)。
     * SysUserVo.roles 字段本就存在(编辑弹窗单查时填充), 此处补齐列表通道; 角色仍只读展示, 修改走编辑/分配角色。
     */
    private void fillPageUserRoles(List<SysUserVo> users) {
        if (CollUtil.isEmpty(users)) {
            return;
        }
        List<Long> userIds = users.stream().map(SysUserVo::getUserId).collect(Collectors.toList());
        List<SysUserRole> userRoles = userRoleMapper.selectList(
            new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getUserId, userIds));
        if (CollUtil.isEmpty(userRoles)) {
            return;
        }
        Set<Long> roleIds = userRoles.stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
        Map<Long, org.dromara.system.domain.SysRole> roleById = roleMapper.selectBatchIds(roleIds).stream()
            .collect(Collectors.toMap(org.dromara.system.domain.SysRole::getRoleId, r -> r, (a, b) -> a));
        Map<Long, List<SysRoleVo>> byUser = new HashMap<>();
        for (SysUserRole ur : userRoles) {
            org.dromara.system.domain.SysRole role = roleById.get(ur.getRoleId());
            if (role == null) {
                continue;
            }
            SysRoleVo vo = new SysRoleVo();
            vo.setRoleId(role.getRoleId());
            vo.setRoleName(role.getRoleName());
            vo.setRoleKey(role.getRoleKey());
            byUser.computeIfAbsent(ur.getUserId(), k -> new ArrayList<>()).add(vo);
        }
        users.forEach(u -> u.setRoles(byUser.get(u.getUserId())));
    }

    /**
     * 根据条件分页查询用户列表
     *
     * @param user 用户信息
     * @return 用户信息集合信息
     */
    @Override
    public List<SysUserExportVo> selectUserExportList(SysUserBo user) {
        Map<String, Object> params = user.getParams();
        Date beginTime = DateUtils.parseDate(params.get("beginTime"));
        Date endTime = DateUtils.parseDate(params.get("endTime"));
        QueryWrapper<SysUser> wrapper = Wrappers.query();
        wrapper.eq("u.del_flag", SystemConstants.NORMAL)
            .like(StringUtils.isNotBlank(user.getUserName()), "u.user_name", user.getUserName())
            .like(StringUtils.isNotBlank(user.getNickName()), "u.nick_name", user.getNickName())
            .eq(StringUtils.isNotBlank(user.getStatus()), "u.status", user.getStatus())
            .like(StringUtils.isNotBlank(user.getPhonenumber()), "u.phonenumber", user.getPhonenumber())
            .between(beginTime != null && endTime != null,
                "u.create_time", beginTime, endTime)
            .and(ObjectUtil.isNotNull(user.getDeptId()), w -> {
                List<Long> deptIds = deptMapper.selectDeptAndChildById(user.getDeptId());
                w.in("u.dept_id", deptIds);
            }).orderByAsc("u.user_id");
        return baseMapper.selectUserExportList(wrapper);
    }

    private Wrapper<SysUser> buildQueryWrapper(SysUserBo user) {
        Map<String, Object> params = user.getParams();
        Date beginTime = DateUtils.parseDate(params.get("beginTime"));
        Date endTime = DateUtils.parseDate(params.get("endTime"));
        LambdaQueryWrapper<SysUser> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(SysUser::getDelFlag, SystemConstants.NORMAL)
            .eq(ObjectUtil.isNotNull(user.getUserId()), SysUser::getUserId, user.getUserId())
            .in(StringUtils.isNotBlank(user.getUserIds()), SysUser::getUserId, StringUtils.splitTo(user.getUserIds(), Convert::toLong))
            .like(StringUtils.isNotBlank(user.getUserName()), SysUser::getUserName, user.getUserName())
            .like(StringUtils.isNotBlank(user.getNickName()), SysUser::getNickName, user.getNickName())
            .eq(StringUtils.isNotBlank(user.getStatus()), SysUser::getStatus, user.getStatus())
            .like(StringUtils.isNotBlank(user.getPhonenumber()), SysUser::getPhonenumber, user.getPhonenumber())
            .between(beginTime != null && endTime != null,
                SysUser::getCreateTime, beginTime, endTime)
            .and(ObjectUtil.isNotNull(user.getDeptId()), w -> {
                List<Long> ids = deptMapper.selectDeptAndChildById(user.getDeptId());
                w.in(SysUser::getDeptId, ids);
            }).orderByAsc(SysUser::getUserId);
        if (StringUtils.isNotBlank(user.getExcludeUserIds())) {
            wrapper.notIn(SysUser::getUserId, StringUtils.splitTo(user.getExcludeUserIds(), Convert::toLong));
        }
        return wrapper;
    }

    /**
     * 根据条件分页查询已分配用户角色列表
     *
     * @param user 用户信息
     * @return 用户信息集合信息
     */
    @Override
    public TableDataInfo<SysUserVo> selectAllocatedList(SysUserBo user, PageQuery pageQuery) {
        QueryWrapper<SysUser> wrapper = Wrappers.query();
        wrapper.eq("u.del_flag", SystemConstants.NORMAL)
            .eq(ObjectUtil.isNotNull(user.getRoleId()), "r.role_id", user.getRoleId())
            .like(StringUtils.isNotBlank(user.getUserName()), "u.user_name", user.getUserName())
            .eq(StringUtils.isNotBlank(user.getStatus()), "u.status", user.getStatus())
            .like(StringUtils.isNotBlank(user.getPhonenumber()), "u.phonenumber", user.getPhonenumber())
            .orderByAsc("u.user_id");
        Page<SysUserVo> page = baseMapper.selectAllocatedList(pageQuery.build(), wrapper);
        return TableDataInfo.build(page);
    }

    /**
     * 根据条件分页查询未分配用户角色列表
     *
     * @param user 用户信息
     * @return 用户信息集合信息
     */
    @Override
    public TableDataInfo<SysUserVo> selectUnallocatedList(SysUserBo user, PageQuery pageQuery) {
        List<Long> userIds = userRoleMapper.selectUserIdsByRoleId(user.getRoleId());
        QueryWrapper<SysUser> wrapper = Wrappers.query();
        wrapper.eq("u.del_flag", SystemConstants.NORMAL)
            .and(w -> w.ne("r.role_id", user.getRoleId()).or().isNull("r.role_id"))
            .notIn(CollUtil.isNotEmpty(userIds), "u.user_id", userIds)
            .like(StringUtils.isNotBlank(user.getUserName()), "u.user_name", user.getUserName())
            .like(StringUtils.isNotBlank(user.getPhonenumber()), "u.phonenumber", user.getPhonenumber())
            .orderByAsc("u.user_id");
        Page<SysUserVo> page = baseMapper.selectUnallocatedList(pageQuery.build(), wrapper);
        return TableDataInfo.build(page);
    }

    /**
     * 通过用户名查询用户
     *
     * @param userName 用户名
     * @return 用户对象信息
     */
    @Override
    public SysUserVo selectUserByUserName(String userName) {
        return baseMapper.selectVoOne(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUserName, userName));
    }

    /**
     * 通过手机号查询用户
     *
     * @param phonenumber 手机号
     * @return 用户对象信息
     */
    @Override
    public SysUserVo selectUserByPhonenumber(String phonenumber) {
        return baseMapper.selectVoOne(new LambdaQueryWrapper<SysUser>().eq(SysUser::getPhonenumber, phonenumber));
    }

    /**
     * 通过用户ID查询用户
     *
     * @param userId 用户ID
     * @return 用户对象信息
     */
    @Override
    public SysUserVo selectUserById(Long userId) {
        SysUserVo user = baseMapper.selectVoById(userId);
        if (ObjectUtil.isNull(user)) {
            return user;
        }
        user.setRoles(roleMapper.selectRolesByUserId(user.getUserId()));
        return user;
    }

    /**
     * 通过用户ID串查询用户
     *
     * @param userIds 用户ID串
     * @param deptId  部门id
     * @return 用户列表信息
     */
    @Override
    public List<SysUserVo> selectUserByIds(List<Long> userIds, Long deptId) {
        return baseMapper.selectUserList(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getUserId, SysUser::getUserName, SysUser::getNickName)
            .eq(SysUser::getStatus, SystemConstants.NORMAL)
            .eq(ObjectUtil.isNotNull(deptId), SysUser::getDeptId, deptId)
            .in(CollUtil.isNotEmpty(userIds), SysUser::getUserId, userIds));
    }

    /**
     * 查询用户所属角色组
     *
     * @param userId 用户ID
     * @return 结果
     */
    @Override
    public String selectUserRoleGroup(Long userId) {
        List<SysRoleVo> list = roleMapper.selectRolesByUserId(userId);
        if (CollUtil.isEmpty(list)) {
            return StringUtils.EMPTY;
        }
        return StreamUtils.join(list, SysRoleVo::getRoleName);
    }

    /**
     * 查询用户所属岗位组
     *
     * @param userId 用户ID
     * @return 结果
     */
    @Override
    public String selectUserPostGroup(Long userId) {
        List<SysPostVo> list = postMapper.selectPostsByUserId(userId);
        if (CollUtil.isEmpty(list)) {
            return StringUtils.EMPTY;
        }
        return StreamUtils.join(list, SysPostVo::getPostName);
    }

    /**
     * 校验用户账号是否唯一
     *
     * @param user 用户信息
     * @return 结果
     */
    @Override
    public boolean checkUserNameUnique(SysUserBo user) {
        boolean exist = baseMapper.exists(new LambdaQueryWrapper<SysUser>()
            .eq(SysUser::getUserName, user.getUserName())
            .ne(ObjectUtil.isNotNull(user.getUserId()), SysUser::getUserId, user.getUserId()));
        return !exist;
    }

    /**
     * 校验手机号码是否唯一
     *
     * @param user 用户信息
     */
    @Override
    public boolean checkPhoneUnique(SysUserBo user) {
        boolean exist = baseMapper.exists(new LambdaQueryWrapper<SysUser>()
            .eq(SysUser::getPhonenumber, user.getPhonenumber())
            .ne(ObjectUtil.isNotNull(user.getUserId()), SysUser::getUserId, user.getUserId()));
        return !exist;
    }

    /**
     * 校验email是否唯一（大小写不敏感——深挖审核 Q5：邮箱地址无大小写语义，
     * 裸 eq 会让 A@x.com/a@x.com 各占一坑，两账号绑同一邮箱击穿"一邮箱一账号"约束；
     * 与 lower(email) 唯一索引 uk_sys_user_tenant_email_ci 同口径）
     *
     * @param user 用户信息
     */
    @Override
    public boolean checkEmailUnique(SysUserBo user) {
        boolean exist = baseMapper.exists(new LambdaQueryWrapper<SysUser>()
            .apply("lower(email) = lower({0})", user.getEmail())
            .ne(ObjectUtil.isNotNull(user.getUserId()), SysUser::getUserId, user.getUserId()));
        return !exist;
    }

    /**
     * 最后管理员护栏（Q20-1）：停用 / 删除 / 降级最后一个管理员会锁死管理入口，直接拒绝。
     */
    private void assertNotLastAdmin(SysUserVo target, String action) {
        if (target == null || SystemConstants.DISABLE.equals(target.getStatus())) {
            return;
        }
        boolean admin = target.getUserId() != null
            && roleMapper.selectRolesByUserId(target.getUserId()).stream().anyMatch(this::isAdminRole);
        if (!admin) {
            return;
        }
        long others = baseMapper.countActiveAdmins(target.getTenantId(), target.getUserId());
        if (others <= 0) {
            throw new ServiceException("不能" + action + "最后一个管理员：请先指定另一位管理员", 400);
        }
    }

    private boolean isAdminRole(SysRoleVo role) {
        return role != null
            && (TenantConstants.TENANT_ADMIN_ROLE_KEY.equals(role.getRoleKey())
                || TenantConstants.SUPER_ADMIN_ROLE_KEY.equals(role.getRoleKey()));
    }

    /**
     * 批量删除最后管理员护栏：按租户把整批目标一次排除后再数剩余活跃管理员，
     * 防止同租户多个管理员彼此算作「其他管理员」而整批删空。
     */
    private void assertNotDeletingLastAdmins(List<SysUserVo> targets) {
        Map<String, Set<Long>> adminIdsByTenant = new LinkedHashMap<>();
        for (SysUserVo target : targets) {
            if (target == null || target.getUserId() == null
                || !SystemConstants.NORMAL.equals(target.getStatus())) {
                continue;
            }
            boolean admin = roleMapper.selectRolesByUserId(target.getUserId()).stream()
                .anyMatch(this::isAdminRole);
            if (admin) {
                adminIdsByTenant.computeIfAbsent(target.getTenantId(), k -> new HashSet<>())
                    .add(target.getUserId());
            }
        }
        for (Map.Entry<String, Set<Long>> entry : adminIdsByTenant.entrySet()) {
            long remaining = baseMapper.countActiveAdminsInTenant(entry.getKey()) - entry.getValue().size();
            if (remaining <= 0) {
                throw new ServiceException("不能删除最后一个管理员：请先指定另一位管理员", 400);
            }
        }
    }

    /** 角色集合是否仍包含管理员（与 insertUserRole 同口径先剔除普通用户不可分配的超级管理员角色） */
    private boolean containsAdminRole(Long userId, Long[] roleIds) {
        if (ArrayUtil.isEmpty(roleIds)) {
            return false;
        }
        for (Long roleId : roleIds) {
            if (roleId == null) {
                continue;
            }
            if (SystemConstants.SUPER_ADMIN_ID.equals(roleId) && !LoginHelper.isSuperAdmin(userId)) {
                continue;
            }
            if (SystemConstants.SUPER_ADMIN_ID.equals(roleId)) {
                return true;
            }
            SysRoleVo role = roleMapper.selectRoleById(roleId);
            if (isAdminRole(role)) {
                return true;
            }
        }
        return false;
    }

    private boolean sameRoleIds(Long[] left, Long[] right) {
        if (left == null || right == null) {
            return false;
        }
        return Set.of(left).equals(Set.of(right));
    }

    /** 踢旧会话 + 广播生命周期事件；loginId 口径为 userType:userId（与 resetPwd 一致） */
    private void buzzLifecycle(SysUserVo target, UserLifecycleEvent.Action action, Long transferToUserId) {
        if (target == null || target.getUserId() == null) {
            return;
        }
        String userType = StringUtils.isBlank(target.getUserType()) ? "sys_user" : target.getUserType();
        ownerSessionKicker.scheduleKickout(List.of(userType + ":" + target.getUserId()));
        eventPublisher.publishEvent(new UserLifecycleEvent(target.getTenantId(), target.getUserId(),
            userType, action, transferToUserId));
    }

    /**
     * 校验用户是否允许操作
     *
     * @param userId 用户ID
     */
    @Override
    public void checkUserAllowed(Long userId) {
        if (ObjectUtil.isNull(userId)) {
            return;
        }
        if (LoginHelper.isSuperAdmin(userId)) {
            throw new ServiceException("不允许操作超级管理员用户");
        }
        if (deploymentService.isDeploymentOwner(userId)) {
            throw new ServiceException("不允许操作部署 owner 用户");
        }
    }

    /**
     * 校验用户是否有数据权限
     *
     * @param userId 用户id
     */
    @Override
    public void checkUserDataScope(Long userId) {
        if (ObjectUtil.isNull(userId)) {
            return;
        }
        if (LoginHelper.isSuperAdmin()) {
            return;
        }
        if (baseMapper.countUserById(userId) == 0) {
            throw new ServiceException("没有权限访问用户数据！");
        }
    }

    /**
     * 新增保存用户信息
     *
     * @param user 用户信息
     * @return 结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int insertUser(SysUserBo user) {
        // 与「改部署形态」互斥：改形态时数的成员数，不能被同时加的成员穿过去（形态锁，事务结束自动放开）
        deploymentService.lockMode();
        // 深挖审核 Q5 口径收口（三审 P2-3/P3-1/dsflash 三席共识）：管理端 add/edit/导入此前
        // 原样大小写落库，与绑定/注册通道的小写归一不一致——统一在两个写入口 trim+小写，
        // 与 uk_sys_user_tenant_email_ci 索引及 checkEmailUnique lower() 口径拉齐
        if (StringUtils.isNotBlank(user.getEmail())) {
            user.setEmail(user.getEmail().trim().toLowerCase());
        }
        SysUser sysUser = MapstructUtils.convert(user, SysUser.class);
        // 平台转向 B5：布尔入参显式转库值 '1'/'0'（对象映射里已忽略该字段，避免出现 "true"/"false"）
        sysUser.setPwdChangeRequired(PwdChangeFlags.of(user.getPwdChangeRequired()));
        // 新增用户信息
        int rows = baseMapper.insert(sysUser);
        user.setUserId(sysUser.getUserId());
        // 新增用户岗位关联
        insertUserPost(user, false);
        // 新增用户与角色管理
        insertUserRole(user, false);
        return rows;
    }

    /**
     * 注册用户信息
     *
     * @param user 用户信息
     * @return 结果
     */
    @Override
    public boolean registerUser(SysUserBo user, String tenantId) {
        user.setCreateBy(0L);
        user.setUpdateBy(0L);
        SysUser sysUser = MapstructUtils.convert(user, SysUser.class);
        sysUser.setTenantId(tenantId);
        return baseMapper.insert(sysUser) > 0;
    }

    /**
     * 修改保存用户信息
     *
     * @param user 用户信息
     * @return 结果
     */
    @Override
    // Q2(2026-09-18 拍板): 管理员改账号(user_name)后 SYS_USER_NAME 缓存不驱逐会吐旧值最长30天
    // (实测: 用户改名后副行仍显旧工号); updateUserProfile 只改昵称等不涉账号, 无需追加
    @CacheEvict(cacheNames = {CacheNames.SYS_NICKNAME, CacheNames.SYS_USER_NAME}, key = "#user.userId")
    @Transactional(rollbackFor = Exception.class)
    public int updateUser(SysUserBo user) {
        // 与改形态互斥：编辑可能改角色，先把形态锁拿住（对齐 insertUser / insertUserAuth）
        deploymentService.lockMode();
        // 深挖审核 Q5 口径收口（三审 P2-3）：同 insertUser，管理端编辑/导入更新分支统一 trim+小写
        if (StringUtils.isNotBlank(user.getEmail())) {
            user.setEmail(user.getEmail().trim().toLowerCase());
        }
        SysUserVo target = user.getUserId() == null ? null : baseMapper.selectVoById(user.getUserId());
        List<SysRoleVo> beforeRoles = target == null ? List.of() : roleMapper.selectRolesByUserId(target.getUserId());
        Long[] beforeRoleIds = beforeRoles == null ? new Long[0]
            : beforeRoles.stream().map(SysRoleVo::getRoleId).toArray(Long[]::new);
        boolean beforeAdmin = beforeRoles != null && beforeRoles.stream().anyMatch(this::isAdminRole);
        boolean afterAdmin = user.getRoleIds() != null && containsAdminRole(user.getUserId(), user.getRoleIds());
        if (beforeAdmin && user.getRoleIds() != null && !afterAdmin) {
            assertNotLastAdmin(target, "降级");
        }
        // 新增用户与角色管理
        insertUserRole(user, true);
        // 新增用户与岗位管理
        insertUserPost(user, true);
        SysUser sysUser = MapstructUtils.convert(user, SysUser.class);
        // 防止错误更新后导致的数据误删除
        int flag = baseMapper.updateById(sysUser);
        if (flag < 1) {
            throw new ServiceException("修改用户{}信息失败", user.getUserName());
        }
        if (target != null && user.getRoleIds() != null && !sameRoleIds(beforeRoleIds, user.getRoleIds())) {
            buzzLifecycle(target, UserLifecycleEvent.Action.ROLE_CHANGED, null);
        }
        return flag;
    }

    /**
     * 用户授权角色
     *
     * @param userId  用户ID
     * @param roleIds 角色组
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void insertUserAuth(Long userId, Long[] roleIds) {
        // 同上：回退条件里有「owner 之外的角色 = 0」，分配角色与改形态排队执行
        deploymentService.lockMode();
        SysUserVo target = baseMapper.selectVoById(userId);
        List<SysRoleVo> beforeRoles = target == null ? List.of() : roleMapper.selectRolesByUserId(userId);
        Long[] beforeRoleIds = beforeRoles == null ? new Long[0]
            : beforeRoles.stream().map(SysRoleVo::getRoleId).toArray(Long[]::new);
        boolean wasAdmin = beforeRoles != null && beforeRoles.stream().anyMatch(this::isAdminRole);
        if (wasAdmin && !containsAdminRole(userId, roleIds)) {
            assertNotLastAdmin(target, "降级");
        }
        insertUserRole(userId, roleIds, true);
        if (target != null && !sameRoleIds(beforeRoleIds, roleIds)) {
            buzzLifecycle(target, UserLifecycleEvent.Action.ROLE_CHANGED, null);
        }
    }

    /**
     * 修改用户状态
     *
     * @param userId 用户ID
     * @param status 账号状态
     * @return 结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int updateUserStatus(Long userId, String status) {
        deploymentService.lockMode();
        SysUserVo target = baseMapper.selectVoById(userId);
        boolean disabling = SystemConstants.DISABLE.equals(status);
        if (disabling) {
            assertNotLastAdmin(target, "停用");
        }
        int rows = baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(SysUser::getStatus, status)
                .eq(SysUser::getUserId, userId));
        if (rows > 0 && target != null) {
            if (disabling) {
                buzzLifecycle(target, UserLifecycleEvent.Action.DISABLED, null);
            } else if (!SystemConstants.NORMAL.equals(target.getStatus())) {
                buzzLifecycle(target, UserLifecycleEvent.Action.ENABLED, null);
            }
        }
        return rows;
    }

    /**
     * 修改用户基本信息
     *
     * @param user 用户信息
     * @return 结果
     */
    @CacheEvict(cacheNames = CacheNames.SYS_NICKNAME, key = "#user.userId")
    @Override
    public int updateUserProfile(SysUserBo user) {
        // 深挖审核 Q1+Q8③（2026-09-27 拍板）：
        // ① 不再 set email——邮箱唯一写者是 /system/user/profile/email/bind（收件验证通道）。
        //    原"无条件 set"有两个坑：透传旧值会回滚并发绑定的新邮箱（三席共识竞态）；
        //    API 直调不带 email 时会把已绑邮箱清库
        // ② phone/sex 改条件 set（null 不更新）——API 直调绕过前端必填校验时不再连带清库
        return baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(ObjectUtil.isNotNull(user.getNickName()), SysUser::getNickName, user.getNickName())
                .set(ObjectUtil.isNotNull(user.getPhonenumber()), SysUser::getPhonenumber, user.getPhonenumber())
                .set(ObjectUtil.isNotNull(user.getSex()), SysUser::getSex, user.getSex())
                .eq(SysUser::getUserId, user.getUserId()));
    }

    /**
     * 修改用户头像
     *
     * @param userId 用户ID
     * @param avatar 头像地址
     * @return 结果
     */
    @Override
    public boolean updateUserAvatar(Long userId, Long avatar) {
        return baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(SysUser::getAvatar, avatar)
                .eq(SysUser::getUserId, userId)) > 0;
    }

    /**
     * 读外观色板偏好（平台转向 Q4）：只选 theme_palette 一列，供 getInfo 下发本人偏好；
     * 管理侧列表走 {@link SysUserVo}，不再携带这个字段（数据最小化，多审回修 2026-12-14）
     */
    @Override
    public String selectUserThemePalette(Long userId) {
        SysUser user = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getThemePalette)
            .eq(SysUser::getUserId, userId));
        return user == null ? null : user.getThemePalette();
    }

    /**
     * 保存外观色板偏好（平台转向 Q4）：只动 theme_palette 一列，
     * 传 null 表示清掉个人选择、回到「跟随租户默认」
     */
    @Override
    public int updateUserThemePalette(Long userId, String palette) {
        return baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(SysUser::getThemePalette, palette)
                .eq(SysUser::getUserId, userId));
    }

    /**
     * 定向修改用户邮箱（批B 邮箱自助绑定专用）：只动 email 一列，其余字段不参与——
     * 不能走 updateUserProfile，其 LambdaUpdateWrapper 对 phonenumber/sex 无条件 set，
     * 传 null 会连带清库（E2E 实证）
     */
    @Override
    public boolean updateUserEmail(Long userId, String email) {
        return baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(SysUser::getEmail, email)
                .set(SysUser::getUpdateBy, userId)
                .eq(SysUser::getUserId, userId)) > 0;
    }

    /**
     * 重置用户密码
     *
     * @param userId   用户ID
     * @param password 密码
     * @return 结果
     */
    @Override
    public int resetUserPwd(Long userId, String password) {
        return baseMapper.update(null,
            new LambdaUpdateWrapper<SysUser>()
                .set(SysUser::getPassword, password)
                .eq(SysUser::getUserId, userId));
    }

    /**
     * 新增用户角色信息
     *
     * @param user  用户对象
     * @param clear 清除已存在的关联数据
     */
    private void insertUserRole(SysUserBo user, boolean clear) {
        this.insertUserRole(user.getUserId(), user.getRoleIds(), clear);
    }

    /**
     * 新增用户岗位信息
     *
     * @param user  用户对象
     * @param clear 清除已存在的关联数据
     */
    private void insertUserPost(SysUserBo user, boolean clear) {
        Long[] postIdArr = user.getPostIds();
        if (ArrayUtil.isEmpty(postIdArr)) {
            return;
        }
        List<Long> postIds = Arrays.asList(postIdArr);

        // 校验是否有权限操作这些岗位（含数据权限控制）
        if (postMapper.selectPostCount(postIds) != postIds.size()) {
            throw new ServiceException("没有权限访问岗位的数据");
        }

        // 是否清除旧的用户岗位绑定
        if (clear) {
            userPostMapper.delete(new LambdaQueryWrapper<SysUserPost>().eq(SysUserPost::getUserId, user.getUserId()));
        }

        // 构建用户岗位关联列表并批量插入
        List<SysUserPost> list = StreamUtils.toList(postIds,
            postId -> {
                SysUserPost up = new SysUserPost();
                up.setUserId(user.getUserId());
                up.setPostId(postId);
                return up;
            });
        userPostMapper.insertBatch(list);
    }

    /**
     * 新增用户角色信息
     *
     * @param userId  用户ID
     * @param roleIds 角色组
     * @param clear   清除已存在的关联数据
     */
    private void insertUserRole(Long userId, Long[] roleIds, boolean clear) {
        if (ArrayUtil.isEmpty(roleIds)) {
            return;
        }

        List<Long> roleList = new ArrayList<>(Arrays.asList(roleIds));

        // 非超级管理员，禁止包含超级管理员角色
        if (!LoginHelper.isSuperAdmin(userId)) {
            roleList.remove(SystemConstants.SUPER_ADMIN_ID);
        }

        // 移除超管角色后若无剩余角色，说明仅选了超管角色且不允许分配，显式报错
        if (roleList.isEmpty()) {
            throw new ServiceException("不允许为普通用户分配超级管理员角色，请至少选择一个其他角色");
        }

        // D17：platform_admin 是平台级角色，只有平台管理员能分配（新增用户 / 编辑用户 / 单独授权三条入口都走这里）
        if (!deploymentService.isPlatformAdmin(LoginHelper.getUserId())) {
            List<SysRole> roles = roleMapper.selectByIds(roleList);
            if (CollUtil.isNotEmpty(roles)
                && roles.stream().anyMatch(r -> r != null && DeploymentModes.PLATFORM_ADMIN_ROLE.equals(r.getRoleKey()))) {
                throw new ServiceException("平台管理员角色只能由平台管理员分配!", 403);
            }
        }

        // 校验是否有权限访问这些角色（含数据权限控制）
        if (roleMapper.selectRoleCount(roleList) != roleList.size()) {
            throw new ServiceException("没有权限访问角色的数据");
        }

        // 是否清除原有绑定
        if (clear) {
            userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        }

        // 批量插入用户-角色关联
        List<SysUserRole> list = StreamUtils.toList(roleList,
            roleId -> {
                SysUserRole ur = new SysUserRole();
                ur.setUserId(userId);
                ur.setRoleId(roleId);
                return ur;
            });
        userRoleMapper.insertBatch(list);
    }

    /**
     * 通过用户ID删除用户
     *
     * @param userId 用户ID
     * @return 结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteUserById(Long userId) {
        deploymentService.lockMode();
        SysUserVo target = baseMapper.selectVoById(userId);
        assertNotLastAdmin(target, "删除");
        // 删除用户与角色关联
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        // 删除用户与岗位表
        userPostMapper.delete(new LambdaQueryWrapper<SysUserPost>().eq(SysUserPost::getUserId, userId));
        // 防止更新失败导致的数据删除
        int flag = baseMapper.deleteById(userId);
        if (flag < 1) {
            throw new ServiceException("删除用户失败!");
        }
        buzzLifecycle(target, UserLifecycleEvent.Action.DELETED, null);
        return flag;
    }

    /**
     * 批量删除用户信息
     *
     * @param userIds 需要删除的用户ID
     * @return 结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteUserByIds(Long[] userIds) {
        return deleteUserByIds(userIds, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteUserByIds(Long[] userIds, Long transferToUserId) {
        deploymentService.lockMode();
        List<SysUserVo> targets = new ArrayList<>();
        for (Long userId : userIds) {
            checkUserAllowed(userId);
            checkUserDataScope(userId);
            SysUserVo target = baseMapper.selectVoById(userId);
            if (target != null) {
                targets.add(target);
            }
        }
        assertNotDeletingLastAdmins(targets);
        List<Long> ids = List.of(userIds);
        // 删除用户与角色关联
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getUserId, ids));
        // 删除用户与岗位表
        userPostMapper.delete(new LambdaQueryWrapper<SysUserPost>().in(SysUserPost::getUserId, ids));
        // 防止更新失败导致的数据删除
        int flag = baseMapper.deleteByIds(ids);
        if (flag < 1) {
            throw new ServiceException("删除用户失败!");
        }
        for (SysUserVo target : targets) {
            buzzLifecycle(target, UserLifecycleEvent.Action.DELETED, transferToUserId);
        }
        return flag;
    }

    /**
     * 通过部门id查询当前部门所有用户
     *
     * @param deptId 部门ID
     * @return 用户信息集合信息
     */
    @Override
    public List<SysUserVo> selectUserListByDept(Long deptId) {
        LambdaQueryWrapper<SysUser> lqw = Wrappers.lambdaQuery();
        lqw.eq(SysUser::getDeptId, deptId);
        lqw.orderByAsc(SysUser::getUserId);
        return baseMapper.selectVoList(lqw);
    }

    /**
     * 通过用户ID查询用户账户
     *
     * @param userId 用户ID
     * @return 用户账户
     */
    @Cacheable(cacheNames = CacheNames.SYS_USER_NAME, key = "#userId")
    @Override
    public String selectUserNameById(Long userId) {
        SysUser sysUser = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getUserName).eq(SysUser::getUserId, userId));
        return ObjectUtils.notNullGetter(sysUser, SysUser::getUserName);
    }

    /**
     * 通过用户ID查询用户昵称
     *
     * @param userId 用户ID
     * @return 用户昵称
     */
    @Override
    @Cacheable(cacheNames = CacheNames.SYS_NICKNAME, key = "#userId")
    public String selectNicknameById(Long userId) {
        SysUser sysUser = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getNickName).eq(SysUser::getUserId, userId));
        return ObjectUtils.notNullGetter(sysUser, SysUser::getNickName);
    }

    /**
     * 通过用户ID查询用户昵称
     *
     * @param userIds 用户ID 多个用逗号隔开
     * @return 用户昵称
     */
    @Override
    public String selectNicknameByIds(String userIds) {
        List<String> list = new ArrayList<>();
        for (Long id : StringUtils.splitTo(userIds, Convert::toLong)) {
            String nickname = SpringUtils.getAopProxy(this).selectNicknameById(id);
            if (StringUtils.isNotBlank(nickname)) {
                list.add(nickname);
            }
        }
        return StringUtils.joinComma(list);
    }

    /**
     * 通过用户ID查询用户手机号
     *
     * @param userId 用户id
     * @return 用户手机号
     */
    @Override
    public String selectPhonenumberById(Long userId) {
        SysUser sysUser = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getPhonenumber).eq(SysUser::getUserId, userId));
        return ObjectUtils.notNullGetter(sysUser, SysUser::getPhonenumber);
    }

    /**
     * 通过用户ID查询用户邮箱
     *
     * @param userId 用户id
     * @return 用户邮箱
     */
    @Override
    public String selectEmailById(Long userId) {
        SysUser sysUser = baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getEmail).eq(SysUser::getUserId, userId));
        return ObjectUtils.notNullGetter(sysUser, SysUser::getEmail);
    }

    /**
     * 通过用户ID查询用户列表
     *
     * @param userIds 用户ids
     * @return 用户列表
     */
    @Override
    public List<UserDTO> selectListByIds(List<Long> userIds) {
        if (CollUtil.isEmpty(userIds)) {
            return List.of();
        }
        List<SysUserVo> list = baseMapper.selectVoList(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getUserId, SysUser::getDeptId, SysUser::getUserName,
                SysUser::getNickName, SysUser::getUserType, SysUser::getEmail,
                SysUser::getPhonenumber, SysUser::getSex, SysUser::getStatus,
                SysUser::getCreateTime)
            .eq(SysUser::getStatus, SystemConstants.NORMAL)
            .in(SysUser::getUserId, userIds));
        return BeanUtil.copyToList(list, UserDTO.class);
    }

    /**
     * 通过角色ID查询用户ID
     *
     * @param roleIds 角色ids
     * @return 用户ids
     */
    @Override
    public List<Long> selectUserIdsByRoleIds(List<Long> roleIds) {
        if (CollUtil.isEmpty(roleIds)) {
            return List.of();
        }
        List<SysUserRole> userRoles = userRoleMapper.selectList(
            new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getRoleId, roleIds));
        return StreamUtils.toList(userRoles, SysUserRole::getUserId);
    }

    /**
     * 通过角色ID查询用户
     *
     * @param roleIds 角色ids
     * @return 用户
     */
    @Override
    public List<UserDTO> selectUsersByRoleIds(List<Long> roleIds) {
        if (CollUtil.isEmpty(roleIds)) {
            return List.of();
        }

        // 通过角色ID获取用户角色信息
        List<SysUserRole> userRoles = userRoleMapper.selectList(
            new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getRoleId, roleIds));

        // 获取用户ID列表
        Set<Long> userIds = StreamUtils.toSet(userRoles, SysUserRole::getUserId);

        return this.selectListByIds(new ArrayList<>(userIds));
    }

    /**
     * 通过部门ID查询用户
     *
     * @param deptIds 部门ids
     * @return 用户
     */
    @Override
    public List<UserDTO> selectUsersByDeptIds(List<Long> deptIds) {
        if (CollUtil.isEmpty(deptIds)) {
            return List.of();
        }
        List<SysUserVo> list = baseMapper.selectVoList(new LambdaQueryWrapper<SysUser>()
            .select(SysUser::getUserId, SysUser::getUserName, SysUser::getNickName, SysUser::getEmail, SysUser::getPhonenumber)
            .eq(SysUser::getStatus, SystemConstants.NORMAL)
            .in(SysUser::getDeptId, deptIds));
        return BeanUtil.copyToList(list, UserDTO.class);
    }

    /**
     * 通过岗位ID查询用户
     *
     * @param postIds 岗位ids
     * @return 用户
     */
    @Override
    public List<UserDTO> selectUsersByPostIds(List<Long> postIds) {
        if (CollUtil.isEmpty(postIds)) {
            return List.of();
        }

        // 通过岗位ID获取用户岗位信息
        List<SysUserPost> userPosts = userPostMapper.selectList(
            new LambdaQueryWrapper<SysUserPost>().in(SysUserPost::getPostId, postIds));

        // 获取用户ID列表
        Set<Long> userIds = StreamUtils.toSet(userPosts, SysUserPost::getUserId);

        return this.selectListByIds(new ArrayList<>(userIds));
    }

    /**
     * 根据用户 ID 列表查询用户昵称映射关系
     *
     * @param userIds 用户 ID 列表
     * @return Map，其中 key 为用户 ID，value 为对应的用户昵称
     */
    @Override
    public Map<Long, String> selectUserNicksByIds(List<Long> userIds) {
        if (CollUtil.isEmpty(userIds)) {
            return Collections.emptyMap();
        }
        List<SysUser> list = baseMapper.selectList(
            new LambdaQueryWrapper<SysUser>()
                .select(SysUser::getUserId, SysUser::getNickName)
                .in(SysUser::getUserId, userIds)
        );
        return StreamUtils.toMap(list, SysUser::getUserId, SysUser::getNickName);
    }


    @Override
    public List<Long> selectTenantUserIds(String tenantId) {
        return TenantHelper.ignore(
            () -> baseMapper.selectTenantUserIds(tenantId));
    }

    @Override
    public List<Long> selectTenantAdminUserIds(String tenantId) {
        return TenantHelper.ignore(
            () -> baseMapper.selectTenantAdminUserIds(tenantId));
    }
}
