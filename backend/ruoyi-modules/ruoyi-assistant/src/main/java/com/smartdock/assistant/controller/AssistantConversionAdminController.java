package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.service.AssistantConversionService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.HttpStatus;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文档转换管理页（Docker 转换运行时设计页 §10.2，2026-12-06）。
 *
 * <p>只授超级管理员（菜单 11997 / 权限 {@code smartdock:conversion:view}，
 * 操作权限 {@code smartdock:conversion:manage} 也只有 role 1）。接口层自己也认一次超管
 * （{@link #requireSuperAdmin}，第三轮多审 B4）：这页看得到全站的转换任务、能替所有人暂停接单，
 * 权限串哪天被授给了别的角色，方法体还挡着。</p>
 *
 * <p>管理页只读运行池 + 队列 + 最近任务；启停工人是部署命令，后端<b>不</b>碰 Docker
 * （设计页 §08：不挂 docker.sock）。这里只提供「暂停接单 / 恢复接单」和失败重试 / 取消排队。</p>
 */
@RestController
@RequestMapping("/assistant/conversion/admin")
@RequiredArgsConstructor
public class AssistantConversionAdminController extends BaseController {

    private final AssistantConversionService service;
    private final PlatformAdminResolver platformAdminResolver;

    @SaCheckPermission("smartdock:conversion:view")
    @GetMapping("/overview")
    public R<AssistantConversionService.AdminVo> overview() {
        requireSuperAdmin("查看文档转换的运行情况");
        return R.ok(service.adminView());
    }

    /** 是不是平台管理员（账号 1 或部署 owner；测试覆写） */
    protected boolean superAdmin() {
        return platformAdminResolver.isPlatformAdmin(LoginHelper.getUserId());
    }

    /** 不是超级管理员就拒（403）。在 service 之前、在动任何东西之前 */
    private void requireSuperAdmin(String what) {
        if (!superAdmin()) {
            throw new ServiceException("只有超级管理员能" + what, HttpStatus.FORBIDDEN);
        }
    }

    @Data
    public static class PauseBo {
        private boolean paused;
    }

    @SaCheckPermission("smartdock:conversion:manage")
    @PostMapping("/pause")
    public R<Void> pause(@RequestBody PauseBo bo) {
        requireSuperAdmin("暂停或恢复文档转换的接单");
        service.setPaused(LoginHelper.getUserId(), bo.isPaused());
        return R.ok();
    }

    @SaCheckPermission("smartdock:conversion:manage")
    @PostMapping("/{id}/retry")
    public R<Void> retry(@PathVariable("id") Long id) {
        requireSuperAdmin("重试文档转换任务");
        service.adminRetry(id);
        return R.ok();
    }

    @SaCheckPermission("smartdock:conversion:manage")
    @PostMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable("id") Long id) {
        requireSuperAdmin("取消排队中的文档转换任务");
        service.adminCancel(id);
        return R.ok();
    }

    @ExceptionHandler(ConversionException.class)
    public R<Void> onConversionError(ConversionException e) {
        return R.fail(e.getMessage());
    }
}
