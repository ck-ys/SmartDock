package com.smartdock.assistant.engine.workspace;

/**
 * 会话文件清单里的一行（写文件拍板板 2026-12-04 Q9 / Q11）。
 *
 * @param path       相对会话文件夹的路径（正斜杠）
 * @param name       文件名
 * @param ext        小写扩展名（md / csv / json / txt；写文件总板 v1.2 起另有 xlsx / docx / pptx / pdf 四种文档）
 * @param bytes      字节数
 * @param lines      行数（文档恒为 0）
 * @param version    当前是第几次写入（第几版）
 * @param modifiedAt 最后修改时间（epoch 毫秒）
 * @param original   是不是上传的原件（写文件总板 v1.2 Q1-2：原件对助手只读，只另存、不改它）
 */
public record WorkspaceFile(String path, String name, String ext, long bytes, int lines, int version, long modifiedAt,
                            boolean original) {
}
