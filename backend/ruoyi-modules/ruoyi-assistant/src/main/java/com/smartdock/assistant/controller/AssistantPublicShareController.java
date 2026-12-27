package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.assistant.domain.vo.PublicShareVo;
import com.smartdock.assistant.domain.vo.ShareImportVo;
import com.smartdock.assistant.service.PublicShareService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开分享端点（Q8-S，2026-12-27 契约 §5）：{@code /assistant/public/share/*} 在 Sa-Token 白名单中，
 * 匿名 GET 不挂权限注解且必须自带 no-store / noindex 头；导入端点虽在白名单内，仍手动校验登录与 use 权限。
 */
@Tag(name = "AI助手-公开分享", description = "匿名读取分享内容与登录后导入分享")
@RestController
@RequestMapping("/assistant/public/share")
@RequiredArgsConstructor
public class AssistantPublicShareController extends BaseController {

    public static final String USE_PERMISSION = "smartdock:assistant:use";

    private final ActiveScopeResolver scopeResolver;
    private final PublicShareService publicShareService;

    /** 匿名读取分享内容；无论成功失败都先写 no-store / noindex 响应头。 */
    @GetMapping("/{token}")
    public R<PublicShareVo> get(@PathVariable String token, HttpServletRequest request,
                                HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Robots-Tag", "noindex");
        return R.ok(publicShareService.getPublic(token, ServletUtils.getClientIP(request)));
    }

    /** 登录后导入分享：白名单绕过了注解拦截，方法内显式校验登录 + use 权限。 */
    @SaCheckPermission(USE_PERMISSION)
    @PostMapping("/{token}/import")
    public R<ShareImportVo> importShare(@PathVariable String token, HttpServletRequest request) {
        StpUtil.checkLogin();
        StpUtil.checkPermission(USE_PERMISSION);
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(publicShareService.importShare(token, ctx.tenantId(), ctx.userId(),
            ServletUtils.getClientIP(request)));
    }
}
