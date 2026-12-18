package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.WorkspaceDocPlanBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.vo.WorkspaceDirVo;
import com.smartdock.assistant.domain.vo.WorkspaceDocInfoVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileContentVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileListVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVersionVo;
import com.smartdock.assistant.domain.vo.WorkspaceFileVo;
import com.smartdock.assistant.domain.vo.WorkspaceTrashItemVo;
import com.smartdock.assistant.engine.core.AssistantDocWorkLimits;
import com.smartdock.assistant.engine.doc.DocumentEngine;
import com.smartdock.assistant.engine.doc.InspectResult;
import com.smartdock.assistant.engine.doc.SheetView;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceDocTools;
import com.smartdock.assistant.engine.workspace.WorkspaceContent;
import com.smartdock.assistant.engine.workspace.WorkspaceDirs;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashRecord;
import com.smartdock.assistant.engine.workspace.WorkspaceVersion;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 会话文件只读接口 ＋ 恢复（写文件拍板板 Q9 / Q14，2026-12-04）。
 *
 * <p>防线 ① 在这里：先按 (租户, 会话) 查会话行，再比对 {@code userId}——不是本人 / 不认识的会话
 * 一律 404，响应体里连文件名都不出现（不告诉调用方「有没有这个会话」）。通过之后才用
 * {@code safeSegment} 拼目录，所以 threadId 里塞 {@code ../} 也拼不出会话文件夹外面。</p>
 *
 * <p>会话文件归<b>会话行所在的租户</b>（超管切了租户后对话，会话行和文件都落在被切到的那个租户下——
 * 多审二轮第 3 席 S3-1）：归属按它查会话行，目录也按它拼。写工具（{@code AssistantAgentFactory}）用的是
 * 同一个租户，所以这里读得到的就是助手写出来的。</p>
 *
 * <p>读成功后 {@code touch()} 会话文件夹：清理 job 的「30 天没访问」按树里最新修改时间算，
 * 光看文件会误删只读过的会话。</p>
 */
@Slf4j
@Service
public class WorkspaceFileService {

    /** 版本号只收正整数（防线 ③）：1–999999999，别的一律 400 */
    private static final Pattern VERSION = Pattern.compile("^[1-9]\\d{0,8}$");
    private static final ObjectMapper JSON = new ObjectMapper();
    /** 时间存储 / 展示口径：后端固定 GMT+8 墙上时间（与数据库 timestamp without time zone 一致） */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AssistantConversationMapper conversationMapper;
    private final Path base;
    /** 回收站台账（会话文件整理 Q1）：单测可不传（null）；Spring 里由 WorkspaceTrashLedgerAdapter 注入 */
    private final WorkspaceTrashLedger trashLedger;

    /** 右栏文本预览上限：默认 1 MB，yml / 环境变量可调（2026-12-06 用户拍板），夹在 1 KB–8 MB 之间 */
    private static final int PREVIEW_LIMIT_MIN = 1024;
    private static final int PREVIEW_LIMIT_MAX = 8 * 1024 * 1024;
    private int previewLimitBytes = 1024 * 1024;

    /** Spring 注入（application.yml 的 assistant.workspace.preview-limit-bytes）；非 Spring 场景保持 1 MB */
    @Value("${assistant.workspace.preview-limit-bytes:1048576}")
    public void setPreviewLimitBytes(int previewLimitBytes) {
        this.previewLimitBytes = Math.min(PREVIEW_LIMIT_MAX, Math.max(PREVIEW_LIMIT_MIN, previewLimitBytes));
    }

    /** 单测 / 非 Spring 场景：直接给工作区根（无回收站台账：旧测试的删除 / 回收站方法会报「回收站不可用」） */
    public WorkspaceFileService(AssistantConversationMapper conversationMapper, Path base) {
        this(conversationMapper, base, null);
    }

    /** 单测 / 非 Spring 场景，带台账（文件整理与回收站单测用） */
    public WorkspaceFileService(AssistantConversationMapper conversationMapper, Path base,
                                WorkspaceTrashLedger trashLedger) {
        this.conversationMapper = conversationMapper;
        this.base = base.toAbsolutePath().normalize();
        this.trashLedger = trashLedger;
    }

    /** Spring：工作区根是进程级单例（与压缩归档 / 写工具同一棵树）；台账走 MyBatis-Plus 实现 */
    @Autowired
    public WorkspaceFileService(AssistantConversationMapper conversationMapper, WorkspaceManager workspaceManager,
                                WorkspaceTrashLedger trashLedger) {
        this(conversationMapper, workspaceManager.getWorkspace(), trashLedger);
    }

    /** 清单（R6-1 起 files ＋ dirs 两段；files 每行字段与老接口一个不少） */
    public WorkspaceFileListVo list(String tenantId, Long userId, String threadId) {
        return listOf(storeFor(tenantId, userId, threadId));
    }

    /**
     * 新建文件夹（会话文件整理 Q1）：归属校验后调存储层；返回刷新后的清单（与 {@link #list} 同形）。
     */
    public WorkspaceFileListVo mkdir(String tenantId, Long userId, String threadId, String path) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        store.mkdir(path);
        return listOf(store);
    }

    /** 改名（Q1）：单段新名字、只改这一层；返回刷新后的清单 */
    public WorkspaceFileListVo rename(String tenantId, Long userId, String threadId, String path, String newName) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        store.rename(path, newName);
        return listOf(store);
    }

    /** 移动（Q1）：{@code targetDir} 为空串 = 会话根；返回刷新后的清单 */
    public WorkspaceFileListVo move(String tenantId, Long userId, String threadId, String path, String targetDir) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        store.move(path, targetDir);
        return listOf(store);
    }

    /** 软删除进回收站（Q1）：返回落库后的回收站条目（= 接口 TrashItemVo） */
    public WorkspaceTrashItemVo delete(String tenantId, Long userId, String threadId, String path) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        return toTrashVo(store.delete(path));
    }

    /** 回收站列表（Q1）：按删除时间倒序；过期项不显示 */
    public List<WorkspaceTrashItemVo> listTrash(String tenantId, Long userId, String threadId) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        List<WorkspaceTrashItemVo> out = new ArrayList<>();
        for (WorkspaceTrashRecord r : store.listTrash()) {
            out.add(toTrashVo(r));
        }
        return out;
    }

    /** 从回收站恢复（Q1）：放回原位置；返回刷新后的清单 */
    public WorkspaceFileListVo restoreTrash(String tenantId, Long userId, String threadId, String trashId) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        store.restoreTrash(trashId);
        return listOf(store);
    }

    /** list() 与整理接口返回值的共用装配：files ＋ dirs，读完 touch 会话文件夹（保留期按访问算） */
    private WorkspaceFileListVo listOf(WorkspaceStore store) {
        List<WorkspaceFileVo> files = new ArrayList<>();
        for (WorkspaceFile f : store.list()) {
            files.add(toVo(f));
        }
        List<WorkspaceDirVo> dirs = new ArrayList<>();
        for (WorkspaceDirs.DirInfo d : store.dirs()) {
            WorkspaceDirVo vo = new WorkspaceDirVo();
            vo.setPath(d.path());
            vo.setFiles(d.files());
            vo.setDirs(d.dirs());
            vo.setCreatedByAssistant(d.createdByAssistant());
            vo.setCreatedAt(d.createdAt());
            dirs.add(vo);
        }
        store.touch();
        WorkspaceFileListVo out = new WorkspaceFileListVo();
        out.setFiles(files);
        out.setDirs(dirs);
        return out;
    }

    private static WorkspaceTrashItemVo toTrashVo(WorkspaceTrashRecord r) {
        WorkspaceTrashItemVo vo = new WorkspaceTrashItemVo();
        vo.setTrashId(r.trashKey());
        vo.setOriginalPath(r.originalPath());
        vo.setName(r.name());
        vo.setIsDir(r.isDir());
        vo.setSizeBytes(r.sizeBytes());
        vo.setDeletedAt(epochMillis(r.deletedAt()));
        vo.setExpiresAt(epochMillis(r.expiresAt()));
        return vo;
    }

    private static long epochMillis(LocalDateTime time) {
        return time == null ? 0L : time.atZone(ZONE).toInstant().toEpochMilli();
    }

    /**
     * 网页端把文件传进会话文件夹（写文件总板 v1.2 Q13-1，2026-12-06）：字节原样落盘、标成原件
     * （之后助手只读它、不改它，要改就另存新文件）。文件名的清理在 {@link WorkspacePaths#uploadName}。
     */
    public WorkspaceFileVo upload(String tenantId, Long userId, String threadId, String originalName, byte[] bytes) {
        WorkspaceStore store = storeForUpload(tenantId, userId, threadId);
        WorkspaceFile file = store.writeBytes(WorkspacePaths.uploadName(originalName), bytes, true);
        store.touch();
        return toVo(file);
    }

    /**
     * 一份文档「长什么样」（附件卡片上的「1 张工作表 · 186 行」）：用文档引擎的「看结构」算，
     * 与文档工具箱同一套解析。算不出来（比如整本太大）不算失败——给 {@code note} 说清原因，卡片只显示名字和大小。
     */
    public WorkspaceDocInfoVo docInfo(String tenantId, Long userId, String threadId, String path) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        String rel = WorkspacePaths.normalizeReadPath(path);
        if (!WorkspacePaths.isDocument(rel)) {
            throw WorkspaceFileException.badRequest(rel + (WorkspacePaths.isImage(rel)
                ? " 是图片：文档速览只认 Excel / Word / PPT / PDF，图片直接显示就行"
                : WorkspacePaths.isArchive(rel)
                    ? " 是压缩包：文档速览只认 Excel / Word / PPT / PDF，压缩包下载后解开自己看"
                    : " 是纯文本文件：文档速览只认 Excel / Word / PPT / PDF，纯文本直接看内容就行"));
        }
        byte[] bytes = store.rawBytes(rel, null);
        store.touch();
        WorkspaceDocInfoVo vo = new WorkspaceDocInfoVo();
        vo.setPath(rel);
        String name = WorkspacePaths.fileName(rel);
        vo.setFormat(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        try {
            InspectResult result = new DocumentEngine(DocumentEngine.Limits.defaults()).inspect(bytes, name);
            vo.setParagraphs(result.paragraphs());
            vo.setSlides(result.slides());
            vo.setPages(result.pages());
            if (result.sheets() != null) {
                for (SheetView sheet : result.sheets()) {
                    WorkspaceDocInfoVo.Sheet one = new WorkspaceDocInfoVo.Sheet();
                    one.setName(sheet.name());
                    // 行数按有内容的行算：表头那一行也算一行
                    one.setRows(sheet.firstRow() == 0 ? 0 : sheet.lastRow() - sheet.firstRow() + 1);
                    one.setCols(sheet.cols());
                    if (sheet.headers() != null) {
                        one.setHeader(new ArrayList<>(sheet.headers()));
                    }
                    vo.getSheets().add(one);
                }
            }
        } catch (DocumentEngine.DocException e) {
            log.debug("[WorkspaceFile] 文档速览算不出来（不影响列表和下载）path={} code={}", rel, e.code());
            vo.setNote(e.code() == DocumentEngine.DocException.Code.TOO_LARGE
                ? "这份文档太大，算不出有几张表几行（照样能下载、能交给文档工具箱处理，超限时那边会说原因）"
                : "这份文档读不出结构：" + e.getMessage());
        }
        return vo;
    }

    /**
     * 确认卡「先看一遍」（写文件总板 v1.2 Q1-2）：用<b>真的那个工具</b>算一遍——只算不落盘、不记账，
     * 卡上就能显示会另存成哪个文件、前几行长什么样、新文件几张表几行。工具本身的失败（参数不对 / 做不了）
     * 也原样回来，卡片照实显示，不当成接口错误。
     */
    public JsonNode docPlan(String tenantId, Long userId, WorkspaceDocPlanBo bo) {
        WorkspaceStore store = storeFor(tenantId, userId, bo.getThreadId());
        WorkspaceDocTools tools = new WorkspaceDocTools(
            new ToolIdentity(userId, tenantId, ToolIdentity.LEVEL_MEMBER, null), store, null, bo.getThreadId(),
            AssistantDocWorkLimits.DEFAULT);
        String json = tools.plan(new WorkspaceDocTools.DocRequest(bo.getAction(), bo.getPath(), bo.getOutLabel(),
            bo.getSheet(), bo.getColumn(), bo.getColumnOp(), bo.getFactor(), bo.getDecimals(), bo.getMapping(),
            bo.getNewHeader(), bo.getOldText(), bo.getNewText(), bo.getMarkdown(), bo.getMaxChars(), bo.getOffset(),
            bo.getFirstRowIsData()));
        try {
            return JSON.readTree(json);
        } catch (IOException e) {
            throw new WorkspaceFileException(500, "确认卡预览的结果读不出来（内部错误）");
        }
    }

    public WorkspaceFileContentVo content(String tenantId, Long userId, String threadId,
                                          String path, String version) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        // 文档（Excel / Word / PPT / PDF）、图片与压缩包没有「文字内容」：回文件那一行就够了（content 为空），
        // 右栏按类型用下载接口取整份字节渲染（写文件总板 v1.2 Q9-1 / 预览页重做 Q8-3）。
        // 不许把二进制当 UTF-8 吐出去。
        String rel = WorkspacePaths.normalizeReadPath(path);
        if (WorkspacePaths.isDocument(rel) || WorkspacePaths.isImage(rel) || WorkspacePaths.isArchive(rel)) {
            WorkspaceFileContentVo vo = binaryContent(store, path, version);
            store.touch();
            return vo;
        }
        WorkspaceContent c = store.read(path, parseVersion(version), previewLimitBytes);
        store.touch();
        return toVo(c);
    }

    /** 文档 / 图片的「内容」= 元数据（版本 / 字节 / 是否当前版）；正文留空，查看器自己下载字节 */
    private static WorkspaceFileContentVo binaryContent(WorkspaceStore store, String path, String version) {
        List<WorkspaceVersion> versions = store.versions(path);
        WorkspaceFile current = store.list().stream()
            .filter((f) -> f.path().equalsIgnoreCase(path))
            .findFirst()
            .orElseThrow(() -> WorkspaceFileException.notFound("文件不存在：" + path));
        Integer wanted = parseVersion(version);
        int target = wanted == null ? current.version() : wanted;
        WorkspaceVersion v = versions.stream()
            .filter((x) -> x.version() == target)
            .findFirst()
            .orElseThrow(() -> WorkspaceFileException.notFound("没有这一版：" + path + " v" + target));
        WorkspaceFileContentVo vo = new WorkspaceFileContentVo();
        vo.setPath(current.path());
        vo.setName(current.name());
        vo.setExt(current.ext());
        vo.setContent("");
        vo.setTruncated(false);
        vo.setTotalBytes(v.bytes());
        vo.setLines(0);
        vo.setBytes(v.bytes());
        vo.setVersion(v.version());
        vo.setTotalVersions(versions.size());
        vo.setCurrent(v.version() == current.version());
        vo.setWrittenAt(v.writtenAt());
        vo.setOriginal(current.original());
        return vo;
    }

    public List<WorkspaceFileVersionVo> versions(String tenantId, Long userId, String threadId,
                                                 String path) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        List<WorkspaceFileVersionVo> out = new ArrayList<>();
        for (WorkspaceVersion v : store.versions(path)) {
            WorkspaceFileVersionVo vo = new WorkspaceFileVersionVo();
            vo.setVersion(v.version());
            vo.setWrittenAt(v.writtenAt());
            vo.setBytes(v.bytes());
            vo.setLines(v.lines());
            out.add(vo);
        }
        store.touch();
        return out;
    }

    /** 下载整份文件（不截断）；顺带把文件名给控制器写 Content-Disposition */
    public Download download(String tenantId, Long userId, String threadId, String path,
                             String version) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        Integer v = parseVersion(version);
        byte[] data = store.rawBytes(path, v);
        String name = WorkspacePaths.fileName(WorkspacePaths.normalizeReadPath(path));
        store.touch();
        return new Download(name, data);
    }

    /**
     * 恢复成某一版：先给当前内容留底，再写回旧内容（版本号 +1），返回恢复后的当前内容。
     * 文档（Excel / Word / PPT / PDF）没有「文字内容」：只回文件那一行（content 为空，右栏按类型预览）。
     */
    public WorkspaceFileContentVo restore(String tenantId, Long userId, String threadId,
                                          String path, String version, String expectedVersion) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        Integer v = parseVersion(version);
        if (v == null) {
            throw WorkspaceFileException.badRequest("要恢复成哪一版？version 不能为空");
        }
        // 整轮回滚带上「期望的当前版本」：存储层在写锁内再核一次，防止本地核完到执行之间又被别的客户端改过
        Integer expected = expectedVersion == null || expectedVersion.isBlank() ? null : parseVersion(expectedVersion);
        WorkspaceFile file = store.restore(path, v, expected);
        store.touch();
        if (WorkspacePaths.isDocument(file.path()) || WorkspacePaths.isImage(file.path())
            || WorkspacePaths.isArchive(file.path())) {
            return toVo(file, store.versions(file.path()).size());
        }
        return toVo(store.read(path, null));
    }

    /**
     * 撤回一次自动改文件（写文件总板 v1.2 Q7-1「每一项都能撤回」，第四档收尾卡上的「撤回」）：
     * 那次写入产出的是第 {@code version} 版——是覆盖就把文件恢复成上一版，是新建就把文件拿掉。
     * 归属与别的文件接口同口径：{@link #storeFor} 核过是本人的会话，不是本人一律 404。
     * 文件在那之后又被改过 / 已经不在了，由存储层拒绝（抛出，文件不动）。
     */
    public String undoAutoWrite(String tenantId, Long userId, String threadId, String path, int version) {
        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        String message = store.undoWrite(path, version);
        store.touch();
        return message;
    }

    /** 清单一行（列表 / 上传返回同一个形状） */
    private static WorkspaceFileVo toVo(WorkspaceFile f) {
        WorkspaceFileVo vo = new WorkspaceFileVo();
        vo.setPath(f.path());
        vo.setName(f.name());
        vo.setExt(f.ext());
        vo.setBytes(f.bytes());
        vo.setLines(f.lines());
        vo.setVersion(f.version());
        vo.setModifiedAt(f.modifiedAt());
        vo.setOriginal(f.original());
        return vo;
    }

    private static WorkspaceFileContentVo toVo(WorkspaceFile f, int totalVersions) {        WorkspaceFileContentVo vo = new WorkspaceFileContentVo();
        vo.setPath(f.path());
        vo.setName(f.name());
        vo.setExt(f.ext());
        vo.setContent("");
        vo.setTruncated(false);
        vo.setTotalBytes(f.bytes());
        vo.setLines(0);
        vo.setBytes(f.bytes());
        vo.setVersion(f.version());
        vo.setTotalVersions(totalVersions);
        vo.setCurrent(true);
        vo.setWrittenAt(f.modifiedAt());
        vo.setOriginal(f.original());
        return vo;
    }

    /** 下载结果：文件名 ＋ 字节 */
    public record Download(String name, byte[] data) {
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 上传口径（Q13）：新会话首次上传自动建草稿会话；已存在会话仍严格校归属（异主按不存在 404 防探测）。
     */
    private WorkspaceStore storeForUpload(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            throw WorkspaceFileException.badRequest("会话编号不能为空");
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null) {
            AssistantConversation draft = new AssistantConversation();
            draft.setId(IdWorker.getId());
            draft.setTenantId(tenantId);
            draft.setUserId(userId);
            draft.setThreadId(threadId);
            draft.setStatus("ACTIVE");
            draft.setDelFlag("0");
            conversationMapper.insertDraftIgnore(draft);
            conv = conversationMapper.selectByThread(tenantId, threadId);
        }
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw WorkspaceFileException.notFound("会话不存在或无权访问");
        }
        return newStore(tenantId, userId, threadId);
    }

    /** 归属按 {@code tenantId} 查会话行，目录也按它拼：会话行在哪、文件就在哪 */
    private WorkspaceStore storeFor(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            throw WorkspaceFileException.badRequest("会话编号不能为空");
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw WorkspaceFileException.notFound("会话不存在或无权访问");
        }
        return newStore(tenantId, userId, threadId);
    }

    /** 每次请求一个 store（带同一份回收站台账），默认配额口径与旧构造一致 */
    private WorkspaceStore newStore(String tenantId, Long userId, String threadId) {
        return new WorkspaceStore(base, tenantId, userId, threadId, trashLedger);
    }

    /** 版本参数：不带=当前；带了就必须是正整数（空串 / 空格 / "1.5" 一律 400，不猜） */
    private static Integer parseVersion(String version) {
        if (version == null) {
            return null;
        }
        if (!VERSION.matcher(version).matches()) {
            throw WorkspaceFileException.badRequest("版本号只收正整数（第几版，如 3）");
        }
        return Integer.valueOf(version);
    }

    private static WorkspaceFileContentVo toVo(WorkspaceContent c) {
        WorkspaceFileContentVo vo = new WorkspaceFileContentVo();
        vo.setPath(c.path());
        vo.setName(c.name());
        vo.setExt(c.ext());
        vo.setContent(c.content());
        vo.setTruncated(c.truncated());
        vo.setTotalBytes(c.totalBytes());
        vo.setLines(c.lines());
        vo.setBytes(c.bytes());
        vo.setVersion(c.version());
        vo.setTotalVersions(c.totalVersions());
        vo.setCurrent(c.current());
        vo.setWrittenAt(c.writtenAt());
        vo.setOriginal(c.original());
        return vo;
    }
}
