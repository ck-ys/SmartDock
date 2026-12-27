package com.smartdock.shared.demo.service;

import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.shared.demo.domain.bo.DemoLoginBo;
import com.smartdock.shared.demo.domain.vo.DemoConfigVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.vo.SysClientVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysClientService;
import org.dromara.web.domain.vo.LoginVo;
import org.dromara.web.service.SysLoginService;
import org.springframework.stereotype.Service;

/**
 * 一键进演示账号（演示模式板 Q1-1，2026-12-24 回执）：登录页「先体验演示账号」背后的登录。
 *
 * <p>与普通密码登录的差别只有两点：不验密码与验证码、会话短命。放行条件比普通登录更严——
 * 调用方指定不了账号，服务端按配置自己认，并且要同时满足：
 * 开关开着、客户端合法、账号存在且启用、不是超级管理员、带「演示成员」角色
 * （见 {@link DemoAccountService}）。任何一条不满足都拒绝，对外说法统一、不透露是哪一步没过。</p>
 *
 * <p>会话最长 4 小时、无操作 30 分钟过期：公开入口下不给脚本无限堆登录态留口子；
 * 各访客的登录态彼此独立，一个人退出不会把正在演示的人踢下线。</p>
 *
 * <p>日志：账号相关的拒绝写一条登录失败（{@code sys_logininfor}，不含密码 / 令牌）；
 * 开关关着、客户端不合法不写库——否则演示关着的正式站也会被探测刷大日志表。
 * 登录成功由 {@code UserActionListener} 照常记录。</p>
 *
 * @author smartdock
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemoLoginService {

    /** 对外统一的拒绝说法；内部原因只进日志 */
    static final String REFUSAL_MESSAGE = "演示账号暂时无法登录，请稍后再试或联系管理员";

    /** 演示会话最长存活 4 小时 */
    static final long DEMO_TIMEOUT_SECONDS = 4 * 60 * 60L;
    /** 演示会话无操作 30 分钟过期 */
    static final long DEMO_ACTIVE_TIMEOUT_SECONDS = 30 * 60L;

    private final DemoAccountService demoAccountService;
    private final ISysClientService clientService;
    private final SysLoginService loginService;
    private final SysUserMapper userMapper;

    /** 登录页用的配置（Q4-1）：只给开关与账号名，任何情况下都不下发密码 */
    public DemoConfigVo config() {
        boolean enabled = demoAccountService.isEnabled();
        return new DemoConfigVo(enabled, enabled ? demoAccountService.username() : StringUtils.EMPTY);
    }

    /**
     * 用演示账号登录。
     *
     * @param bo 只带客户端 id
     * @return 与普通登录同一套登录凭证
     */
    public LoginVo login(DemoLoginBo bo) {
        String tenantId = TenantConstants.DEFAULT_TENANT_ID;
        String username = demoAccountService.username();
        if (!demoAccountService.isEnabled()) {
            throw refuse(tenantId, "演示模式未开启", false);
        }
        SysClientVo client = requireClient(bo.getClientId());

        LoginUser loginUser = DemoAccountService.callInTenantPreserving(tenantId, () -> {
            SysUserVo user = userMapper.selectVoOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUserName, username));
            if (user == null || SystemConstants.DISABLE.equals(user.getStatus())) {
                throw refuse(tenantId, "演示账号不存在或已停用", true);
            }
            if (LoginHelper.isSuperAdmin(user.getUserId())) {
                throw refuse(tenantId, "超级管理员不能作为演示账号", true);
            }
            LoginUser built = loginService.buildLoginUser(user);
            if (!demoAccountService.isDemoAccount(user.getTenantId(), user.getUserName(), user.getUserId(),
                built.getRolePermission())) {
                throw refuse(tenantId, "该账号没有演示成员角色", true);
            }
            return built;
        });

        loginUser.setClientKey(client.getClientKey());
        loginUser.setDeviceType(client.getDeviceType());
        SaLoginParameter model = new SaLoginParameter();
        model.setDeviceType(client.getDeviceType());
        // 共享演示账号不做 Sa-Token 默认 12 人上限互踢（否则第 13 个访客登录会把第 1 个访客踢下线）；
        // 并发规模由 IP 限流 10 次/分 + 会话 4h/空闲 30m 自动过期兜底
        model.setMaxLoginCount(-1);
        model.setTimeout(DEMO_TIMEOUT_SECONDS);
        model.setActiveTimeout(DEMO_ACTIVE_TIMEOUT_SECONDS);
        model.setExtra(LoginHelper.CLIENT_KEY, client.getClientId());
        LoginHelper.login(loginUser, model);

        LoginVo loginVo = new LoginVo();
        loginVo.setAccessToken(StpUtil.getTokenValue());
        loginVo.setExpireIn(StpUtil.getTokenTimeout());
        loginVo.setClientId(client.getClientId());
        return loginVo;
    }

    /** 演示登录走与普通登录同一个「账号 + 密码」客户端：客户端不存在、停用、不允许密码登录都不行 */
    private SysClientVo requireClient(String clientId) {
        SysClientVo client = clientService.queryByClientId(clientId);
        if (client == null || !SystemConstants.NORMAL.equals(client.getStatus())
            || !StringUtils.contains(client.getGrantType(), "password")) {
            throw refuse(TenantConstants.DEFAULT_TENANT_ID, "客户端不支持演示登录", false);
        }
        return client;
    }

    private ServiceException refuse(String tenantId, String reason, boolean record) {
        log.info("演示登录被拒绝：{}", reason);
        if (record) {
            loginService.recordLogininfor(tenantId, demoAccountService.username(), Constants.LOGIN_FAIL, reason);
        }
        return new ServiceException(REFUSAL_MESSAGE);
    }
}
