package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.bo.WorkspaceDocPlanBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileDeleteBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMkdirBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMoveBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileRenameBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileRestoreBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileTrashRestoreBo;
import com.smartdock.assistant.domain.vo.WorkspaceDocInfoVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileContentVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileListVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVersionVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVo;
import com.smartdock.assistant.domain.vo.WorkspaceTrashItemVo;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.service.WorkspaceFileService;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * 会话文件接口（写文件拍板板 Q9 / Q14，2026-12-04）：列文件 / 读内容 / 列版本 / 下载 / 恢复成这版。
 *
 * <p><b>为什么返回 {@code ResponseEntity} 而不是直接 {@code R}：</b>文件接口要真实的 404 / 400
 * （不是本人的会话、没这一版、路径非法），而 {@code ServiceException} 会被全局异常处理器包成
 * HTTP 200 ＋ {@code R.fail}。控制器内的 {@code @ExceptionHandler} 优先于全局 advice，
 * 把 {@link WorkspaceFileException} 翻成对应状态码；错误响应同样带安全头。</p>
 *
 * <p>每个响应都带 {@code X-Content-Type-Options: nosniff} 与 {@code Cache-Control: private, no-store}
 * （防线 ⑤ / ⑥）：浏览器不许自己猜类型，会话文件不进任何共享缓存。</p>
 *
 * <p>JSON 接口走 {@code ResponseEntity}（为了带真实状态码）；<b>下载例外</b>，见
 * {@link #download} 的说明（预置类型头在容器上会多出一行，得直接写响应）。</p>
 */
@RestController
@RequestMapping("/assistant/workspace/file")
public class AssistantWorkspaceFileController {

    private final WorkspaceFileService service;

    public AssistantWorkspaceFileController(WorkspaceFileService service) {
        this.service = service;
    }

    /**
     * 租户：跟着「当前切到的租户」走（与会话列表 / 附件同一口径——超管切了租户后对话，会话行落在被切到的租户下，
     * 多审回修 S2-03）。会话文件也归这个租户（多审二轮第 3 席 S3-1）：会话行在哪、文件就在哪，
     * 读 / 写 / 清理 / 占用统计永远是同一个租户段。
     */
    protected String tenantId() {
        return TenantHelper.getTenantId();
    }

    /** 登录用户（测试覆写） */
    protected Long userId() {
        return LoginHelper.getUserId();
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/list")
    public ResponseEntity<R<WorkspaceFileListVo>> list(@RequestParam("threadId") String threadId) {
        // R6-1（2026-12-08）：回包从「文件数组」改成 {files, dirs} 两段——files 每行字段一个不少，
        // dirs 是目录清单（树形渲染与「刚由助手新建」徽章的数据源）；老前端由 API 层做兼容映射
        return json(R.ok(service.list(tenantId(), userId(), threadId)));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/content")
    public ResponseEntity<R<WorkspaceFileContentVo>> content(@RequestParam("threadId") String threadId,
                                                             @RequestParam("path") String path,
                                                             @RequestParam(value = "version", required = false) String version) {
        return json(R.ok(service.content(tenantId(), userId(), threadId, path, version)));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/versions")
    public ResponseEntity<R<List<WorkspaceFileVersionVo>>> versions(@RequestParam("threadId") String threadId,
                                                                    @RequestParam("path") String path) {
        return json(R.ok(service.versions(tenantId(), userId(), threadId, path)));
    }

    /**
     * 下载整份文件（不截断）。<b>直接写 {@link HttpServletResponse}，不走 {@code ResponseEntity<byte[]>}</b>：
     * 2026-12-04 活体实测，后一种写法预置的类型头在本服务的 Web 容器上会变成两行 Content-Type
     * （第一行 application/json、第二行才是按扩展名写死的那行），浏览器只认第一行——防线 ⑤ 等于没生效；
     * 单测用的 MockMvc 看不到容器怎么序列化响应头，所以一直是绿的。写法与仓里其它 CSV 导出接口一致。
     * 失败（不是本人的会话 / 没这一版）发生在写任何响应之前，仍由下面的 {@code @ExceptionHandler} 翻成带安全头的状态码。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/download")
    public void download(@RequestParam("threadId") String threadId,
                         @RequestParam("path") String path,
                         @RequestParam(value = "version", required = false) String version,
                         HttpServletResponse response) throws IOException {
        WorkspaceFileService.Download d = service.download(tenantId(), userId(), threadId, path, version);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setContentType(contentTypeOf(d.name()).toString());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename*=UTF-8''" + URLEncoder.encode(d.name(), StandardCharsets.UTF_8).replace("+", "%20"));
        response.setContentLength(d.data().length);
        response.getOutputStream().write(d.data());
    }

    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/restore")
    public ResponseEntity<R<WorkspaceFileContentVo>> restore(@RequestBody WorkspaceFileRestoreBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.restore(tenantId(), userId(), bo.getThreadId(), bo.getPath(), bo.getVersion(),
            bo.getExpectedVersion())));
    }

    /**
     * 网页端传文件进会话文件夹（写文件总板 v1.2 Q13-1，2026-12-06）：只传副本、字节原样、标成原件。
     * 先按声明的大小挡一道（{@code getBytes()} 之前），真正的上限仍在存储层（配额 / 单文件一起核对）。
     * 项目工作区批次（契约 §3.10 / P1-6）：表单可选 {@code folderId}，透传给服务做项目归属校验与
     * 草稿建立 / 空目录 CAS 补挂；不传保持旧行为。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/upload")
    public ResponseEntity<R<WorkspaceFileVo>> upload(@RequestParam("threadId") String threadId,
                                                     @RequestParam(value = "folderId", required = false) Long folderId,
                                                     @RequestPart("file") MultipartFile file) throws IOException {
        SubagentReadOnlyGuard.assertWritable(tenantId(), threadId);
        if (file.getSize() > WorkspaceStore.DEFAULT_FILE_LIMIT) {
            // 「这份有多大」向上取整（和前置过滤器的提示同一个口径）：刚超一点时说「这份有 10 MB」，
            // 跟在「单个文件最多 10 MB」后面读起来像没超
            long sizeMb = (file.getSize() + (1L << 20) - 1) >> 20;
            throw WorkspaceFileException.badRequest("文件太大：单个文件最多 "
                + (WorkspaceStore.DEFAULT_FILE_LIMIT >> 20) + " MB，这份有 "
                + Math.max(1, sizeMb) + " MB（把文件拆小一点再传，或者只传要处理的那几张表）");
        }
        return json(R.ok(service.upload(tenantId(), userId(), threadId, file.getOriginalFilename(), file.getBytes(),
            folderId)));
    }

    /** 旧 2 参签名兼容（既有测试直接 2 参调用；HTTP 入口始终走带可选 folderId 的 3 参重载） */
    ResponseEntity<R<WorkspaceFileVo>> upload(String threadId, MultipartFile file) throws IOException {
        return upload(threadId, null, file);
    }

    /** 一份文档「长什么样」：附件卡片上那行「1 张工作表 · 186 行」（只读，不记账、不改文件） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/doc-info")
    public ResponseEntity<R<WorkspaceDocInfoVo>> docInfo(@RequestParam("threadId") String threadId,
                                                         @RequestParam("path") String path) {
        return json(R.ok(service.docInfo(tenantId(), userId(), threadId, path)));
    }

    /**
     * 确认卡「先看一遍」：卡片出来之前用同一个文档工具箱算一遍（只算不落盘）。
     * 工具自己的失败（参数不对 / 做不了）装在那个 {@code ok=false} 的 JSON 里，HTTP 仍是 200——卡片照实显示。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/doc-preview")
    public ResponseEntity<R<JsonNode>> docPreview(@RequestBody WorkspaceDocPlanBo bo) {
        return json(R.ok(service.docPlan(tenantId(), userId(), bo)));
    }

    /** 新建文件夹（会话文件整理 Q1，2026-12-17）：返回刷新后的清单（与 /list 同形） */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/mkdir")
    public ResponseEntity<R<WorkspaceFileListVo>> mkdir(@RequestBody WorkspaceFileMkdirBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.mkdir(tenantId(), userId(), bo.getThreadId(), bo.getPath())));
    }

    /** 改名（Q1）：newName 只能是单段名字；目标已存在 → 400 人话错误 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/rename")
    public ResponseEntity<R<WorkspaceFileListVo>> rename(@RequestBody WorkspaceFileRenameBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.rename(tenantId(), userId(), bo.getThreadId(), bo.getPath(), bo.getNewName())));
    }

    /** 移动（Q1）：targetDir 为空串 = 会话根；返回刷新后的清单 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/move")
    public ResponseEntity<R<WorkspaceFileListVo>> move(@RequestBody WorkspaceFileMoveBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.move(tenantId(), userId(), bo.getThreadId(), bo.getPath(), bo.getTargetDir())));
    }

    /** 软删除进回收站（Q1）：返回回收站条目（TrashItemVo），不物理删除 */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/delete")
    public ResponseEntity<R<WorkspaceTrashItemVo>> delete(@RequestBody WorkspaceFileDeleteBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.delete(tenantId(), userId(), bo.getThreadId(), bo.getPath())));
    }

    /** 回收站列表（Q1）：按删除时间倒序，过期项不显示 */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/trash")
    public ResponseEntity<R<List<WorkspaceTrashItemVo>>> trash(@RequestParam("threadId") String threadId) {
        return json(R.ok(service.listTrash(tenantId(), userId(), threadId)));
    }

    /** 从回收站恢复（Q1）：原位置被占用 → 400；过期项不可恢复（400） */
    @SaCheckPermission("smartdock:assistant:use")
    @PostMapping("/trash/restore")
    public ResponseEntity<R<WorkspaceFileListVo>> restoreTrash(@RequestBody WorkspaceFileTrashRestoreBo bo) {
        SubagentReadOnlyGuard.assertWritable(tenantId(), bo.getThreadId());
        return json(R.ok(service.restoreTrash(tenantId(), userId(), bo.getThreadId(), bo.getTrashId())));
    }

    /** 文件接口的失败：真实状态码 ＋ 人话 ＋ 安全头（控制器内处理器优先于全局 advice） */
    @ExceptionHandler(WorkspaceFileException.class)
    public ResponseEntity<R<Void>> onFileError(WorkspaceFileException e) {
        return ResponseEntity.status(e.status()).headers(securityHeaders())
            .body(R.fail(e.status(), e.getMessage()));
    }

    /**
     * 上传超过容器上限（spring.servlet.multipart 那道）时抛的异常：翻成人话的 400，不让它变成 500。
     * 只管「异常在进了控制器之后才冒出来」的情形（比如解析被拖到读参数的时候）。容器在进过滤器之前就拒的
     * 那条路走不到这里——2026-12-06 在 12 上实测是连接直接被重置；带大小的上传超限时，真实容器上先回人话的
     * 是 {@link WorkspaceUploadSizeFilter}（它按声明的大小比会话单文件上限）。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<R<Void>> onTooBig(MaxUploadSizeExceededException e) {
        return ResponseEntity.badRequest().headers(securityHeaders())
            .body(R.fail(400, "文件太大：单个文件最多 " + (WorkspaceStore.DEFAULT_FILE_LIMIT >> 20)
                + " MB（把文件拆小一点再传，或者只传要处理的那几张表）"));
    }

    private static <T> ResponseEntity<R<T>> json(R<T> body) {
        return ResponseEntity.ok().headers(securityHeaders()).body(body);
    }

    private static HttpHeaders securityHeaders() {
        HttpHeaders h = new HttpHeaders();
        h.set("X-Content-Type-Options", "nosniff");
        h.set(HttpHeaders.CACHE_CONTROL, "private, no-store");
        return h;
    }

    /** 类型头按扩展名写死（防线 ⑤）：不认识的一律 text/plain，绝不让浏览器按内容猜 */
    private static MediaType contentTypeOf(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "md" -> MediaType.parseMediaType("text/markdown;charset=UTF-8");
            case "csv" -> MediaType.parseMediaType("text/csv;charset=UTF-8");
            case "json" -> MediaType.parseMediaType("application/json;charset=UTF-8");
            // 四种文档（写文件总板 v1.2）：一律当附件下载，不在浏览器里原地打开
            case "xlsx" -> MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            case "docx" -> MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case "pptx" -> MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation");
            case "pdf" -> MediaType.parseMediaType("application/pdf");
            // 图片（预览页重做 Q8-3）：右栏和放大层靠 blob → objectURL 显示，类型头必须对
            case "png" -> MediaType.parseMediaType("image/png");
            case "jpg", "jpeg" -> MediaType.parseMediaType("image/jpeg");
            // 压缩包（W3c 裁定 10）：一律当附件下载；.py 走 default 的 text/plain，不许 text/html
            case "zip" -> MediaType.parseMediaType("application/zip");
            default -> MediaType.parseMediaType("text/plain;charset=UTF-8");
        };
    }
}
