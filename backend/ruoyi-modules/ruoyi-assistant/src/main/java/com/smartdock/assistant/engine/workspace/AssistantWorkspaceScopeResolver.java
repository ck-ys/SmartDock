package com.smartdock.assistant.engine.workspace;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 工作区统一解析器（项目工作区批次，2026-12-20）。
 *
 * <p>文件服务、转换服务、Agent 工厂都从这里拿「这次操作落哪个磁盘目录、是不是项目共享目录、
 * 项目是否已归档」。为什么不各自查库拼接：普通会话按 {@code threadId} 落盘、项目任务按
 * {@code folder.workspace_key} 落盘，若各处规则不一致，项目文件会悄悄写进任务自己的目录，
 * 出现「同一个项目两个任务互相看不见文件」；归档判定也只在解析器里做一次，避免某条链路漏检。</p>
 *
 * <p>异常用 {@link WorkspaceFileException}（带真实 HTTP 状态）：文件链路原生需要 404/403 状态，
 * R 风格服务（项目服务 / 会话服务 / 工厂）自行捕获后转 {@code ServiceException(msg, status)}；
 * {@code WorkspaceFileService} 直接透传由文件控制器 {@code @ExceptionHandler} 翻成 HTTP 状态。
 * 防探测：严格解析（{@code resolve} / {@code resolveByFolder}）里会话不存在、异主、跨租户一律 404、不区分原因；
 * 运行期 {@code resolveForRuntime} 对会话不存在 / 查会话行出错有意降级（返回普通 threadId 作用域），见该方法注释。</p>
 */
@Component
public class AssistantWorkspaceScopeResolver {

    private static final Logger log = LoggerFactory.getLogger(AssistantWorkspaceScopeResolver.class);

    private final AssistantConversationMapper conversationMapper;
    private final AssistantFolderMapper folderMapper;

    /** Spring 主构造（两个 mapper 都注入）；标 {@code @Autowired} 避免与下面兼容构造歧义 */
    @Autowired
    public AssistantWorkspaceScopeResolver(AssistantConversationMapper conversationMapper,
                                           AssistantFolderMapper folderMapper) {
        this.conversationMapper = conversationMapper;
        this.folderMapper = folderMapper;
    }

    /**
     * 兼容旧测试 / 无项目表场景：{@code folderMapper=null}；仅普通会话可用，
     * 遇 {@code folder_id} 一律 404（fail closed，不回退任务目录）。
     */
    public AssistantWorkspaceScopeResolver(AssistantConversationMapper conversationMapper) {
        this(conversationMapper, null);
    }

    /**
     * 解析结果：磁盘目录键 + 当前任务号 + 项目归属 + 归档标记。
     *
     * @param workspaceKey 磁盘共享 / 会话目录键（普通会话=threadId；项目=folder.workspace_key）
     * @param threadId     当前任务号；按项目解析 / 项目信息场景为 null
     * @param folderId     项目 id；null=普通会话
     * @param archived     项目 is_archived='1'
     * @param folder       项目实体（普通会话为 null，避免调用方二次查库）
     */
    public record WorkspaceScope(
        String workspaceKey,
        String threadId,
        Long folderId,
        boolean archived,
        AssistantFolder folder
    ) {
        public boolean hasFolder() {
            return folderId != null;
        }

        public boolean projectScope() {
            return folderId != null;
        }
    }

    /**
     * 严格解析：按会话行找它归属的工作区。
     * 会话不存在 / 异主 / 跨租户 / 已删 → 404；threadId 空 → 400；
     * 会话挂在项目上但项目查不到 / 异主 → 404（不回退 threadId 目录，避免读错目录或泄文件）。
     */
    public WorkspaceScope resolve(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            throw WorkspaceFileException.badRequest("会话编号不能为空");
        }
        AssistantConversation conversation = conversationMapper.selectByThread(tenantId, threadId);
        if (conversation == null || !Objects.equals(userId, conversation.getUserId())) {
            throw WorkspaceFileException.notFound("会话不存在或无权访问");
        }
        Long folderId = conversation.getFolderId();
        if (folderId == null) {
            return new WorkspaceScope(threadId, threadId, null, false, null);
        }
        AssistantFolder folder = folderMapper == null ? null : folderMapper.selectOwned(tenantId, userId, folderId);
        if (folder == null) {
            throw WorkspaceFileException.notFound("项目不存在或无权访问");
        }
        return projectScopeOf(folder, folderId, threadId);
    }

    /**
     * 按项目 id 解析：folderId 空 / ≤0 → 400；不存在 / 异主 / 跨租户 / 已删 → 404；
     * 归档项目返回 {@code archived=true}（由调用方按读 / 写决定允许还是 403）。
     */
    public WorkspaceScope resolveByFolder(String tenantId, Long userId, Long folderId) {
        if (folderId == null || folderId <= 0L) {
            throw WorkspaceFileException.badRequest("项目编号不正确");
        }
        AssistantFolder folder = folderMapper == null ? null : folderMapper.selectOwned(tenantId, userId, folderId);
        if (folder == null) {
            throw WorkspaceFileException.notFound("项目不存在或无权访问");
        }
        return projectScopeOf(folder, folderId, null);
    }

    /**
     * 运行期解析（Agent 工厂无身份桥 scope 时的兜底）。
     *
     * <p>为什么保留降级：无 folderId 的旧请求在 {@code persistUserSide} 里 PG 闪断时仍吞掉 {@code DataAccessException}
     * 继续对话，若这里把「会话行查不到 / 查询失败」也抛 404，会把原有的降级聊天打断。折中口径：
     * 「会话行不存在」或「查会话行这一步本身 DB 异常」时降级普通 threadId 目录。后一种情况手里只有 threadId、
     * 还不知道是不是项目任务，所以挡不住「已有项目任务、这次请求又没带 folderId、恰好撞上查询抖动」时
     * 这一轮落到任务自己的目录（读不到项目文件、新写的文件项目面板看不到；不覆盖项目文件，下一轮请求恢复；
     * 带 folderId 的请求由 {@code persistUserSide} 以 503 拒绝，走不到这里）。
     * 会话行查到且带 {@code folder_id} 之后：项目查询失败 503、项目丢失 404，fail closed。</p>
     */
    public WorkspaceScope resolveForRuntime(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return new WorkspaceScope(threadId == null ? "" : threadId, threadId, null, false, null);
        }
        AssistantConversation conversation;
        try {
            conversation = conversationMapper.selectByThread(tenantId, threadId);
        } catch (DataAccessException e) {
            log.warn("[WorkspaceScope] 查询会话行失败，按旧行为降级普通工作区 threadId={}", threadId, e);
            return new WorkspaceScope(threadId, threadId, null, false, null);
        }
        if (conversation == null) {
            log.debug("[WorkspaceScope] 会话行不存在，按普通工作区运行 threadId={}", threadId);
            return new WorkspaceScope(threadId, threadId, null, false, null);
        }
        if (!Objects.equals(userId, conversation.getUserId())) {
            throw WorkspaceFileException.notFound("会话不存在或无权访问");
        }
        Long folderId = conversation.getFolderId();
        if (folderId == null) {
            return new WorkspaceScope(threadId, threadId, null, false, null);
        }
        AssistantFolder folder;
        try {
            folder = folderMapper == null ? null : folderMapper.selectOwned(tenantId, userId, folderId);
        } catch (DataAccessException e) {
            log.warn("[WorkspaceScope] 查询项目工作区失败，fail-closed 拒绝 threadId={} folderId={}", threadId, folderId, e);
            throw new WorkspaceFileException(503, "项目工作区暂不可用，请稍后重试");
        }
        if (folder == null) {
            throw WorkspaceFileException.notFound("项目不存在或无权访问");
        }
        return projectScopeOf(folder, folderId, threadId);
    }

    private WorkspaceScope projectScopeOf(AssistantFolder folder, Long requestedFolderId, String threadId) {
        String workspaceKey = folder.getWorkspaceKey();
        if (workspaceKey == null || workspaceKey.isBlank()) {
            throw new WorkspaceFileException(500, "项目工作区不可用");
        }
        Long resolvedFolderId = folder.getId() != null ? folder.getId() : requestedFolderId;
        boolean archived = "1".equals(folder.getIsArchived());
        return new WorkspaceScope(workspaceKey, threadId, resolvedFolderId, archived, folder);
    }
}
