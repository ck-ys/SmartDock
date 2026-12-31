package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.assistant.domain.bo.KbCallLogQueryBo;
import com.smartdock.assistant.domain.bo.KbConnectionBo;
import com.smartdock.assistant.domain.vo.KbCallLogPageVo;
import com.smartdock.assistant.domain.vo.KbConnectionVo;
import com.smartdock.assistant.domain.vo.KbDocumentListVo;
import com.smartdock.assistant.domain.vo.KbDocumentVo;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbProviderVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.smartdock.assistant.service.AssistantKbCallLogService;
import com.smartdock.assistant.service.AssistantKbConnectionService;
import com.smartdock.assistant.service.AssistantKbDocumentService;
import com.smartdock.assistant.service.AssistantKbProviderRegistry;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 助手知识库接口（前缀 {@code /assistant/knowledge}，二期之二 WP2）。
 *
 * <p>权限口径：类型清单 / 连接读 / 文档读走 {@code smartdock:assistant:use}（成员可读，只回掩码）；
 * 连接保存 / 测试连接 / 列库 / 上传 / 重试 / 删除走 {@code smartdock:assistant:config}
 * （列库兼容 {@code smartdock:assistant:subagent:edit} 或 config）。控制器只做参数与权限门卫，
 * 业务全部在服务层；含明文 API Key 的写接口不记录请求体 / 响应体。</p>
 */
@Tag(name = "助手知识库", description = "外接知识库连接、文档台账与检索配置（二期之二）")
@RestController
@RequestMapping("/assistant/knowledge")
@RequiredArgsConstructor
public class AssistantKnowledgeController extends BaseController {

    private final AssistantKbConnectionService connectionService;
    private final AssistantKbDocumentService documentService;
    private final AssistantKbProviderRegistry providerRegistry;
    private final ActiveScopeResolver scopeResolver;
    private final AssistantKbCallLogService callLogService;

    /** 知识库类型与能力清单（5 家固定顺序，只有 WeKnora 可用） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/providers")
    public R<List<KbProviderVo>> providers() {
        return R.ok(providerRegistry.listProviders());
    }

    /** 当前租户连接状态（空态 / 掩码 / 允许范围） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/connection")
    public R<KbConnectionVo> connection() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        KbConnectionVo vo = connectionService.getConnection(ctx.tenantId());
        if (!ctx.configManager()) {
            vo = vo.withoutWorkspaceRef();
        }
        return R.ok(vo);
    }

    /** 保存连接（请求体含明文 API Key，禁止进操作日志） */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-知识库连接保存", businessType = BusinessType.UPDATE,
        isSaveRequestData = false, isSaveResponseData = false)
    @PutMapping("/connection")
    public R<KbConnectionVo> saveConnection(@RequestBody KbConnectionBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(connectionService.saveConnection(ctx.tenantId(), ctx.userId(), bo));
    }

    /** 测试连接（可带未保存的 API Key；请求体不进操作日志） */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-知识库连接测试", businessType = BusinessType.OTHER, isSaveRequestData = false)
    @PostMapping("/connection/test")
    public R<KbTestResultVo> testConnection(@RequestBody KbConnectionBo bo) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(connectionService.testConnection(ctx.tenantId(), ctx.userId(), bo));
    }

    /** 列外库知识库（供配置者 / 专家编辑选择允许范围） */
    @SaCheckPermission(value = {"smartdock:assistant:subagent:edit", "smartdock:assistant:config"},
        mode = SaMode.OR)
    @GetMapping("/knowledge-bases")
    public R<List<KbKnowledgeBaseVo>> knowledgeBases() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(connectionService.listKnowledgeBases(ctx.tenantId(), ctx.userId()));
    }

    /** 文档列表（本地台账与知识库服务文档同源合并；可选按知识库过滤） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/documents")
    public R<KbDocumentListVo> documents(@RequestParam(required = false) String kbId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(documentService.list(ctx.tenantId(), ctx.userId(), kbId));
    }

    /** 上传文档（multipart：file + kbId；文件本体不进操作日志） */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-知识库文档上传", businessType = BusinessType.INSERT, isSaveRequestData = false)
    @PostMapping("/documents")
    public R<KbDocumentVo> upload(@RequestParam("file") MultipartFile file,
                                  @RequestParam("kbId") String kbId) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(documentService.upload(ctx.tenantId(), ctx.userId(), kbId, file));
    }

    /** 重试解析失败的文档 */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-知识库文档重试", businessType = BusinessType.UPDATE)
    @PostMapping("/documents/{id}/retry")
    public R<KbDocumentVo> retry(@PathVariable("id") Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        return R.ok(documentService.retry(ctx.tenantId(), ctx.userId(), id));
    }

    /** 删除文档（先删外部再删台账） */
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-知识库文档删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/documents/{id}")
    public R<Void> delete(@PathVariable("id") Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        documentService.delete(ctx.tenantId(), ctx.userId(), id);
        return R.ok();
    }

    /** 检索日志分页与最近 30 天引用命中率（仅配置管理员；租户取自登录态） */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/call-logs")
    public R<KbCallLogPageVo> callLogs(
        @RequestParam(value = "pageNum", required = false) Integer pageNum,
        @RequestParam(value = "pageSize", required = false) Integer pageSize,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "connectionId", required = false) Long connectionId,
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "from", required = false) String from,
        @RequestParam(value = "to", required = false) String to) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        KbCallLogQueryBo query = new KbCallLogQueryBo(pageNum, pageSize, status, connectionId,
            keyword, from, to);
        return R.ok(callLogService.page(ctx.tenantId(), query));
    }
}
