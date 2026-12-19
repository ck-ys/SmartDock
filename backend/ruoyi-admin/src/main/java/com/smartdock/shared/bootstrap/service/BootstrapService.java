package com.smartdock.shared.bootstrap.service;

import cn.hutool.crypto.digest.BCrypt;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.shared.bootstrap.domain.BootstrapResult;
import com.smartdock.shared.bootstrap.domain.BootstrapTokens;
import com.smartdock.shared.bootstrap.domain.bo.BootstrapBo;
import com.smartdock.shared.bootstrap.domain.vo.BootstrapStatusVo;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import com.smartdock.shared.security.domain.PwdChangeFlags;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.system.domain.SysTenant;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.mapper.SysTenantMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.regex.Pattern;

/**
 * 首启建 owner（B5 §3，计划 §4.6 / §4.7）：空库第一个账号必须由运维用环境变量里的口令创建，
 * 不能是安装包里预置的默认账号。
 *
 * <p>语义：没配口令 503 → 口令不对 401 → 已经有负责人 409 → 参数不合法 500（可读消息）→ 成功 200。
 * 口令只从配置项 {@code smartdock.bootstrap.token}（环境变量 {@code SMARTDOCK_BOOTSTRAP_TOKEN} 仍兼容）读，
 * 不落盘、不打日志（日志只写 configured=true/false）。</p>
 *
 * <p>并发：事务里先 {@code SELECT … FOR UPDATE} 锁 {@code sys_deployment id=1} 那一行，
 * 拿到锁后再数超管；两个请求同时进来只能成一个，后到的看到已提交的超管返回 409。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
public class BootstrapService {

    /** 与前端 register / resetPwd 同一段非法字符规则 */
    private static final Pattern ILLEGAL_PASSWORD_CHARS = Pattern.compile("[<>\"'\\\\|]");

    private final SysDeploymentMapper deploymentMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysTenantMapper tenantMapper;
    private final String bootstrapToken;
    private final boolean configured;

    public BootstrapService(SysDeploymentMapper deploymentMapper,
                            SysUserMapper userMapper,
                            SysUserRoleMapper userRoleMapper,
                            SysTenantMapper tenantMapper,
                            @Value("${smartdock.bootstrap.token:}") String bootstrapToken) {
        this.deploymentMapper = deploymentMapper;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.tenantMapper = tenantMapper;
        this.bootstrapToken = BootstrapTokens.normalize(bootstrapToken);
        this.configured = BootstrapTokens.configured(this.bootstrapToken);
        log.info("首启建 owner：初始化口令 configured={}", configured);
    }

    /**
     * 首启状态：needed = 默认租户里没有任何启用、未删除的超管账号；configured = 口令已配且够长。
     * 没配口令不是错误，是页面上要展示的一种状态。
     */
    public BootstrapStatusVo status() {
        long superAdmins = deploymentMapper.countEnabledSuperAdmins(TenantConstants.DEFAULT_TENANT_ID);
        return new BootstrapStatusVo(superAdmins == 0, configured);
    }

    /**
     * 创建第一个负责人。业务失败也返回 HTTP 200 + body.code；参数不合法抛 ServiceException（全局处理器回 500 + 可读消息）。
     */
    @Transactional(rollbackFor = Exception.class)
    public BootstrapResult bootstrap(BootstrapBo bo) {
        if (!configured) {
            return BootstrapResult.unavailable();
        }
        if (bo == null || !BootstrapTokens.matches(bootstrapToken, bo.getToken())) {
            return BootstrapResult.unauthorized();
        }
        String username = validateAndUsername(bo);

        SysDeployment deployment = deploymentMapper.selectRowForUpdate();
        if (deployment == null) {
            throw new ServiceException("部署形态还没初始化，请先完成首次设置");
        }
        // 锁住部署行之后再数：两个并发请求在这里排队，后到的看到前一个已提交的超管
        if (deploymentMapper.countEnabledSuperAdmins(TenantConstants.DEFAULT_TENANT_ID) > 0) {
            return BootstrapResult.conflict();
        }
        Long tenants = tenantMapper.selectCount(new LambdaQueryWrapper<SysTenant>()
            .eq(SysTenant::getTenantId, TenantConstants.DEFAULT_TENANT_ID));
        if (tenants == null || tenants == 0L) {
            throw new ServiceException("默认租户不存在，无法创建负责人");
        }
        Long superAdminRoleId = deploymentMapper.selectSuperAdminRoleId(TenantConstants.DEFAULT_TENANT_ID);
        if (superAdminRoleId == null) {
            throw new ServiceException("默认租户缺少超级管理员角色，请检查初始化数据");
        }

        SysUser owner = new SysUser();
        owner.setTenantId(TenantConstants.DEFAULT_TENANT_ID);
        owner.setUserName(username);
        owner.setNickName(username);
        owner.setUserType("sys_user");
        owner.setPassword(BCrypt.hashpw(bo.getPassword()));
        owner.setStatus(SystemConstants.NORMAL);
        owner.setDelFlag(SystemConstants.NORMAL);
        owner.setPwdChangeRequired(PwdChangeFlags.REQUIRED);
        owner.setRemark("首启创建的负责人");
        if (userMapper.insert(owner) != 1 || owner.getUserId() == null) {
            throw new ServiceException("创建负责人失败，请重试");
        }

        SysUserRole link = new SysUserRole();
        link.setUserId(owner.getUserId());
        link.setRoleId(superAdminRoleId);
        if (userRoleMapper.insert(link) != 1) {
            throw new ServiceException("绑定超级管理员角色失败，请重试");
        }

        // 形态保持现状，只把 owner 指向新建的账号（不碰 confirmed_at：形态向导照样弹一次）
        int updated = deploymentMapper.updateMode(
            deployment.getMode(), owner.getUserId(), deployment.getVersion(), owner.getUserId());
        if (updated != 1) {
            throw new ServiceException("部署形态被并发修改，请重试");
        }
        return BootstrapResult.success();
    }

    private static String validateAndUsername(BootstrapBo bo) {
        if (StringUtils.isBlank(bo.getUsername())) {
            throw new ServiceException("负责人账号不能为空");
        }
        String username = bo.getUsername().trim();
        if (username.length() < 2 || username.length() > 30) {
            throw new ServiceException("负责人账号长度需在 2 到 30 个字符之间");
        }
        if (StringUtils.isBlank(bo.getPassword())) {
            throw new ServiceException("负责人密码不能为空");
        }
        if (bo.getPassword().length() < 8 || bo.getPassword().length() > 30) {
            throw new ServiceException("负责人密码长度需在 8 到 30 个字符之间");
        }
        if (ILLEGAL_PASSWORD_CHARS.matcher(bo.getPassword()).find()) {
            throw new ServiceException("负责人密码不能包含非法字符：< > \" ' \\ |");
        }
        return username;
    }
}
