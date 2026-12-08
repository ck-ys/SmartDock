package com.smartdock.assistant.engine.workspace;

/**
 * 工作区占用统计（写文件拍板板 2026-12-04 Q8；管理页「会话文件」页签的「当前占用」一行）。
 *
 * @param totalBytes   会话文件 ＋ 留底的总字节数
 * @param sessionDirs  会话文件夹个数
 * @param oldestMillis 最久没被访问的那个会话文件夹的修改时间（epoch 毫秒；0 = 空工作区）
 */
public record WorkspaceUsage(long totalBytes, int sessionDirs, long oldestMillis) {
}
