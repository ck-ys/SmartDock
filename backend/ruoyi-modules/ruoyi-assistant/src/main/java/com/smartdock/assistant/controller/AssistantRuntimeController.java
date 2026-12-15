package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.service.AssistantRuntimeService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.HttpStatus;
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

/**
 * 运行环境（第二道门）管理接口（写文件总板 v1.2 Q4-1 / Q5-1 / Q15-1，2026-12-06）。
 *
 * <p>权限 {@code smartdock:assistant:runtime} 只授超级管理员（菜单行 11996 只给角色 1），
 * 租户管理员既进不了页签、也调不通接口。接口层自己也认一次超管（{@link #requireSuperAdmin}，
 * 第三轮多审 B4）：这个开关管的是「后端能不能指挥宿主机的 Docker」，权限串哪天被授给了别的角色，方法体还挡着。
 * 整页只有：一句它是什么、一个开关、三步检测结果；
 * 环境没装只给安装命令和文档位置——<b>没有「安装」接口</b>（Q15-1：服务端不替管理员改系统）。</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/assistant/admin/runtime")
public class AssistantRuntimeController extends BaseController {

    private final AssistantRuntimeService runtimeService;
    private final PlatformAdminResolver platformAdminResolver;

    /** 页面数据：开关 ＋ 最近一次体检（不重跑三步） */
    @SaCheckPermission("smartdock:assistant:runtime")
    @GetMapping
    public R<AssistantRuntimeService.RuntimeVo> view() {
        requireSuperAdmin("查看助手的运行环境");
        return R.ok(runtimeService.view());
    }

    /** 是不是平台管理员（账号 1 或部署 owner；测试覆写） */
    protected boolean superAdmin() {
        return platformAdminResolver.isPlatformAdmin(LoginHelper.getUserId());
    }

    /** 不是超级管理员就拒（403）。在 service 之前、在跑任何命令之前 */
    private void requireSuperAdmin(String what) {
        if (!superAdmin()) {
            throw new ServiceException("只有超级管理员能" + what, HttpStatus.FORBIDDEN);
        }
    }

    /** 打开 / 关闭开关：打开＝先跑三步，全绿才落库为开 */
    public record ToggleBo(boolean enabled) {
    }

    @SaCheckPermission("smartdock:assistant:runtime")
    @Log(title = "助手运行环境", businessType = BusinessType.UPDATE)
    @PostMapping("/toggle")
    public R<AssistantRuntimeService.RuntimeVo> toggle(@RequestBody ToggleBo bo) {
        requireSuperAdmin("打开或关闭助手的运行环境");
        return R.ok(runtimeService.setEnabled(bo != null && bo.enabled(), LoginHelper.getUserId()));
    }

    /** 「重新检测」：跑一遍三步并落库（开着且没过 → 不可用） */
    @SaCheckPermission("smartdock:assistant:runtime")
    @Log(title = "助手运行环境", businessType = BusinessType.UPDATE)
    @PostMapping("/check")
    public R<AssistantRuntimeService.RuntimeVo> check() {
        requireSuperAdmin("重新检测助手的运行环境");
        return R.ok(runtimeService.checkNow(LoginHelper.getUserId()));
    }
}
