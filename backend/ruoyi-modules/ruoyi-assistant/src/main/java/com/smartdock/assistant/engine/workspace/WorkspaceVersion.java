package com.smartdock.assistant.engine.workspace;

/**
 * 历史版本清单里的一行（写文件拍板板 2026-12-04 Q14）。
 *
 * @param version   第几版
 * @param writtenAt 写入时间（epoch 毫秒）
 * @param bytes     这一版的字节数
 * @param lines     这一版的行数
 */
public record WorkspaceVersion(int version, long writtenAt, long bytes, int lines) {
}
