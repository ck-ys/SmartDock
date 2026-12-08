package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;

import java.util.Map;
import java.util.function.BiFunction;

/**
 * 动手之前的闸（写文件总板 v1.2 Q8-1，2026-12-06）：改文件之前必须先读过，而且读的时候要记版本号。
 *
 * <p>为什么不走框架的权限规则：官方规则拒绝时给模型的是一句写死的英文（{@code Permission denied by rules}），
 * 带不了「你先去读一遍」这样的话——模型只会反复试。所以判定放在这里，由
 * {@link AssistantToolGuardMiddleware} 在<b>确认卡之前</b>拦下，把原因写给模型（它会转告用户并先去读），
 * 没读过的调用根本不出卡。</p>
 *
 * <p>三档结论：</p>
 * <ul>
 *   <li>文件不存在：新建，不用读 → 放行（{@code edit_file} 会自己得到「文件不存在」）；</li>
 *   <li>账本里没有这个文件（{@link AssistantReadLedger}）：没读过 → 拒，让它先用 read_file 读；</li>
 *   <li>账本里有，但文件的改时间 / 大小和读的时候对不上：读过后被别处改了 → 拒，让它重新读一遍再出差异。</li>
 * </ul>
 *
 * <p>这是第一道防线；第二道在写工具里（{@link WorkspaceWriteTools} 动手时把这里给的版本号交给
 * {@link WorkspaceStore}，在会话锁里再对一次）。</p>
 */
public class AssistantToolGuard {

    /** 要先读过才能改的工具 → 它改的是哪个入参里的文件 */
    private static final Map<String, String> FILE_TOOLS = Map.of(
        "write_file", "path",
        "edit_file", "path");

    private final BiFunction<String, String, WorkspaceStore.FileStamp> currentStamp;

    /**
     * @param currentStamp （会话 threadId，模型给的路径）→ 文件此刻的版本号；文件不存在回 null，
     *                     路径不合法抛 {@link WorkspaceFileException}
     */
    public AssistantToolGuard(BiFunction<String, String, WorkspaceStore.FileStamp> currentStamp) {
        this.currentStamp = currentStamp;
    }

    /**
     * 确认卡之前的判定：回 null = 放行；回一句话 = 拒绝，这句话给模型看（也说清下一步做什么）。
     * 工具不在管辖范围、入参里没有路径——回 null（这里只管改文件的两件）。路径不合法（绝对路径、带 ..、
     * 越界、不支持的类型）也算拒：这种调用根本不该出卡，原因照存储层那句话回。
     */
    public String denyReason(String threadId, String toolName, Map<String, Object> input) {
        try {
            expectedVersion(threadId, toolName, input);
            return null;
        } catch (WorkspaceFileException e) {
            return e.getMessage();
        }
    }

    /** {@link #expectedVersion(String, String, String)} 的入参版：路径从工具入参里取 */
    public WorkspaceStore.FileStamp expectedVersion(String threadId, String toolName, Map<String, Object> input) {
        String argName = toolName == null ? null : FILE_TOOLS.get(toolName);
        Object raw = argName == null || input == null ? null : input.get(argName);
        return raw instanceof String path ? expectedVersion(threadId, toolName, path) : null;
    }

    /**
     * 改文件之前必须持有的版本号——读的时候记下的那一版，动手时交给存储层核对。
     *
     * @return 版本号；回 null 表示新建文件（不用读）或者这个工具不在管辖范围
     * @throws WorkspaceFileException 没读过 / 读过之后被改过（400，文案给模型看）；路径不合法（原样抛出）
     */
    public WorkspaceStore.FileStamp expectedVersion(String threadId, String toolName, String path) {
        if (toolName == null || !FILE_TOOLS.containsKey(toolName) || threadId == null || threadId.isBlank()
            || path == null || path.isBlank()) {
            return null;
        }
        if (WorkspacePaths.isDocument(path)) {
            // 文档不走「先读后改」：纯文本的写 / 改根本碰不了它，该走文档工具箱另存
            throw WorkspaceFileException.badRequest(WorkspacePaths.DOCUMENT_NOT_TEXT);
        }
        if (WorkspacePaths.isImage(path)) {
            // 图片同理（预览页重做 Q8-3）：二进制，纯文本通道写不了
            throw WorkspaceFileException.badRequest(WorkspacePaths.IMAGE_NOT_TEXT);
        }
        if (WorkspacePaths.isArchive(path)) {
            // 压缩包同理（W3c 裁定 10）：二进制，纯文本通道写不了
            throw WorkspaceFileException.badRequest(WorkspacePaths.ARCHIVE_NOT_TEXT);
        }
        WorkspaceStore.FileStamp now = currentStamp.apply(threadId, path);
        if (now == null) {
            return null;
        }
        AssistantReadLedger.Stamp seen = new AssistantReadLedger.Stamp(now.modifiedAt(), now.size());
        switch (AssistantReadLedger.verify(threadId, now.key(), seen)) {
            case NOT_READ:
                throw WorkspaceFileException.notReadYet(path);
            case STALE:
                throw WorkspaceFileException.changedSinceRead(path);
            default:
                return now;
        }
    }
}
