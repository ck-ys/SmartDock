package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.service.AssistantConversionService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话里的文档转换状态（Docker 转换运行时设计页 §10.1，2026-12-06）。
 *
 * <p>文件卡轮询这个接口：只回本人的任务，按会话过滤；没有转换任务时返回空列表（老会话不受影响）。
 * 前端只显示「排队中 / 转换中 · 已用 N 秒 / 已完成 / 失败」，<b>不显示百分比</b>。</p>
 */
@RestController
@RequestMapping("/assistant/conversion")
@RequiredArgsConstructor
public class AssistantConversionController extends BaseController {

    private final AssistantConversionService service;

    private String tenantId() {
        return TenantHelper.getTenantId();
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/tasks")
    public R<List<AssistantConversionService.TaskVo>> tasks(@RequestParam("threadId") String threadId,
                                                            @RequestParam(value = "path", required = false) String path) {
        return R.ok(path == null ? service.listThread(tenantId(), LoginHelper.getUserId(), threadId)
            : service.listForPreview(tenantId(), LoginHelper.getUserId(), threadId, path));
    }

    /**
     * 网页端「点 PPT 预览」下单（设计页 §10.1；走与助手工具同一套 service.submit）。
     * 重开只返回原任务，失败或取消后须本人另点重试。
     */
    public record SubmitBo(String threadId, String path, String target) {
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/tasks")
    public R<AssistantConversionService.SubmitView> submit(@RequestBody(required = false) SubmitBo bo) {
        // 请求体整个缺失 / 关键字段为空：回人话，不让它变成 500
        if (bo == null || bo.threadId() == null || bo.threadId().isBlank()
            || bo.path() == null || bo.path().isBlank()) {
            throw new ConversionException("PARAM", "请指定要转换的文件（会话编号和文件路径都要带）");
        }
        // 子会话只读：子体不装转换工具，子 thread 不能下文档转换单
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.threadId());
        return R.ok(service.submitView(tenantId(), LoginHelper.getUserId(), bo.threadId(), bo.path(), bo.target()));
    }

    /** 只有排队中的能取消：已经开跑的要等它转完（取消会把工人手上的活变成孤儿） */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/cancel")
    public R<Void> cancel(@PathVariable("id") Long id) {
        service.cancelOwn(tenantId(), LoginHelper.getUserId(), id);
        return R.ok();
    }

    /** 本人明确重试失败或取消的任务，沿用原任务号和累计尝试次数。 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/{id}/retry")
    public R<Void> retry(@PathVariable("id") Long id) {
        service.retryOwn(tenantId(), LoginHelper.getUserId(), id);
        return R.ok();
    }

    @ExceptionHandler(ConversionException.class)
    public R<Void> onConversionError(ConversionException e) {
        return R.fail(e.getMessage());
    }
}
