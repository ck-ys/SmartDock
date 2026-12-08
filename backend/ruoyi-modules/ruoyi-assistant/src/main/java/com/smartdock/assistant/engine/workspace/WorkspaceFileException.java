package com.smartdock.assistant.engine.workspace;

/**
 * 会话文件操作的「带状态码的失败」（写文件拍板板 2026-12-04）。
 *
 * <p>为什么不用 ServiceException：{@code ServiceException} 被全局异常处理器包成 HTTP 200 + {@code R.fail}，
 * 而文件接口需要真实的 404（不是你的会话 / 没这一版）和 400（路径非法 / 版本号不是正整数），
 * 浏览器与下载链路都按状态码判。控制器内 {@code @ExceptionHandler} 把它翻成
 * {@code ResponseEntity.status(e.status())}。</p>
 */
public class WorkspaceFileException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public WorkspaceFileException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public static WorkspaceFileException badRequest(String message) {
        return new WorkspaceFileException(400, message);
    }

    public static WorkspaceFileException notFound(String message) {
        return new WorkspaceFileException(404, message);
    }

    /**
     * 先读后改的第一道闸（写文件总板 v1.2 Q8-1）：这个会话还没读过这个文件。
     * 文案直接进工具结果给模型看，所以话里要说清「下一步做什么」。
     */
    public static WorkspaceFileException notReadYet(String path) {
        return new WorkspaceFileException(400, "还没读过 " + path + "：改文件之前必须先用 read_file 把它读一遍。"
            + "这次没有执行，文件没动。读完再改。");
    }

    /** 先读后改的版本号没对上：读过之后文件被别处改了（用户恢复了旧版 / 别的窗口改了它）——不写，让它重新读 */
    public static WorkspaceFileException changedSinceRead(String path) {
        return new WorkspaceFileException(400, path + " 在你读过之后被改过了（可能是用户恢复了旧版，或者别的窗口改了它）。"
            + "请用 read_file 重新读一遍，再重新出差异。这次没有执行，文件没动。");
    }

    /** 先读后改的版本号没对上：读过之后文件已经不在了——不写，让它先看看现在有什么 */
    public static WorkspaceFileException goneSinceRead(String path) {
        return new WorkspaceFileException(400, path + " 在你读过之后已经不在了（被删除或被替换）。"
            + "请先用 list_files 看一眼现在有哪些文件，再决定怎么做。这次没有执行。");
    }
}
