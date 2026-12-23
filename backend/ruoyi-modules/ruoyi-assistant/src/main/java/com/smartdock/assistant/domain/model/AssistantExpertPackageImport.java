package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家包导入流水（二期之三 · WP2，只追加）。
 *
 * <p>流水表是审计账本（只追加）：扫描即写入 {@code SCANNED}（通过待确认）或 {@code REJECTED}（硬拒收），
 * 确认导入 / 更新 / 内置安装写入 {@code IMPORTED}。不保存包内原始内容与疑似密钥原文。</p>
 */
@Data
@TableName("assistant_expert_package_import")
public class AssistantExpertPackageImport implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 专家包标识（被拒收可为空） */
    private String packageId;

    /** 原始文件名（仅保留文件名，不含本地路径） */
    private String originalFilename;

    /** ZIP 文件 SHA-256（内置安装为包内容指纹） */
    private String zipSha256;

    /** 流水状态：SCANNED / REJECTED / IMPORTED */
    private String status;

    /** 脱敏后的扫描 findings JSON */
    private String findingsJson;

    /** 包内 license 声明 */
    private String license;

    /** 操作人 */
    private Long createdBy;

    /** 时间 */
    private LocalDateTime createdAt;
}
