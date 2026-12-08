package com.smartdock.assistant.engine.workspace;

/**
 * 读出来的一份文件内容（写文件拍板板 2026-12-04 Q9 防线 ④ / Q13）。
 *
 * @param path          相对路径
 * @param name          文件名
 * @param ext           小写扩展名
 * @param content       内容（超过上限时只给开头一段，按 UTF-8 字符边界切）
 * @param truncated     有没有被截断（前端按实际读到的字节提示「只显示前 X」）
 * @param totalBytes    文件真实大小（截断时也照实给）
 * @param lines         行数（按文件真实内容数）
 * @param bytes         服务端实际读的字节数（未截断时 = totalBytes）
 * @param version       这是第几版
 * @param totalVersions 一共还能查到几版（含当前；最多 5）
 * @param current       是不是当前版本
 * @param writtenAt     这一版的写入时间（epoch 毫秒）
 * @param original      是不是上传的原件（对助手只读）
 */
public record WorkspaceContent(String path, String name, String ext, String content, boolean truncated,
                               long totalBytes, int lines, long bytes, int version, int totalVersions,
                               boolean current, long writtenAt, boolean original) {
}
