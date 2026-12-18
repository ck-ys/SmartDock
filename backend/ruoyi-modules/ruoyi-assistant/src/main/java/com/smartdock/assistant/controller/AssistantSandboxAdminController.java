package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.AssistantSandboxConfigBo;
import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.service.AssistantSandboxConfigService;
import com.smartdock.assistant.service.AssistantSandboxMetricsService;
import com.smartdock.assistant.support.SandboxAccessResolver;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Q17 设置页「运行环境（沙箱）」后端契约（2026-12-16 拍板）：
 * GET/POST /assistant/runtime/sandbox/config、GET /assistant/runtime/sandbox/metrics。
 *
 * <p>权限 {@code smartdock:assistant:runtime} + 后端角色×部署形态校权：
 * 平台超管/Org 平台管理员可读可写；Solo/Shared owner 只读；租户管理员/普通成员 403。
 * 前端隐藏按钮不算权限，这里每口都强制校验；保存写审计（@Log）；指标只读不落库。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/assistant/runtime/sandbox")
public class AssistantSandboxAdminController extends BaseController {

    private final AssistantSandboxConfigService configService;
    private final AssistantSandboxMetricsService metricsService;
    private final SandboxAccessResolver accessResolver;

    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping("/config")
    public R<AssistantSandboxVo.ConfigVo> config() {
        requireRead();
        return R.ok(configService.current());
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @Log(title = "助手运行环境-沙箱资源参数", businessType = BusinessType.UPDATE)
    @PostMapping("/config")
    public R<AssistantSandboxVo.ConfigVo> saveConfig(@RequestBody AssistantSandboxConfigBo bo) {
        requireWrite();
        if (bo == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        return R.ok(configService.save(bo, LoginHelper.getUserId()));
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping("/metrics")
    public R<AssistantSandboxVo.MetricsVo> metrics() {
        requireRead();
        return R.ok(metricsService.metrics());
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping("/status")
    public R<AssistantSandboxVo.StatusVo> status() {
        requireRead();
        return R.ok(configService.status());
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @PostMapping("/trial")
    public R<AssistantSandboxVo.TrialRunVo> trial() {
        requireWrite();
        return R.ok(configService.trial());
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping("/trial/recent")
    public R<List<AssistantSandboxVo.TrialRunVo>> recentTrials() {
        requireRead();
        return R.ok(configService.recentTrials());
    }

    /** 普通成员可调：只回三态 + 原因类别 + 人话；不走管理员 accessResolver，也不带任何敏感细节 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/member-status")
    public R<AssistantSandboxVo.MemberStatusVo> memberStatus() {
        return R.ok(configService.memberStatus());
    }

    private void requireRead() {
        SandboxAccessResolver.Access access = accessResolver.resolve(LoginHelper.getUserId());
        if (!access.canRead()) {
            throw new ServiceException(access.reason() == null ? "无权查看沙箱配置与实时指标" : access.reason(), 403);
        }
    }

    private void requireWrite() {
        SandboxAccessResolver.Access access = accessResolver.resolve(LoginHelper.getUserId());
        if (!access.canWrite()) {
            throw new ServiceException(access.canRead()
                ? "当前部署形态下仅可只读查看沙箱状态与实时指标，不能修改平台级参数"
                : (access.reason() == null ? "无权修改沙箱资源参数" : access.reason()), 403);
        }
    }
}
