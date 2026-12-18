package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 回收站条目出参（会话文件整理 Q1，2026-12-17，契约 §1-B 第 4–5 条）：
 * {@code delete} 单条返回与 {@code GET /trash} 列表里的一行同一个形状。
 *
 * <p>时间都是毫秒时间戳（GMT+8 墙上时间换算）：{@code expiresAt = deletedAt + 30 天}。
 * {@code isDir} 用包装 Boolean 以保住 JSON 字段名（{@code getIsDir()} → {@code isDir}；原生 boolean
 * 的 {@code isDir()} 会被 Jackson 认成 {@code dir}，与契约字段名不一致）。</p>
 */
@Data
public class WorkspaceTrashItemVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 回收站条目键（= 台账 trash_key，UUID 字符串） */
    private String trashId;

    /** 删除前相对会话根目录的原始路径（正斜杠） */
    private String originalPath;

    /** 文件名 / 目录名（单段） */
    private String name;

    /** 是否目录：true = 整棵目录进了回收站 */
    private Boolean isDir;

    /** 文件 / 目录树字节数（展示用；不计入会话配额） */
    private Long sizeBytes;

    /** 删除时间（毫秒时间戳） */
    private Long deletedAt;

    /** 过期时间（毫秒时间戳，= deletedAt + 30 天） */
    private Long expiresAt;
}
