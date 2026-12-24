package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 外部知识库连接（租户级，二期之二 WP1 DDL）。
 *
 * <p>凭据只存密文（{@code credential_ciphertext}，独立密钥 {@code SMARTDOCK_KB_CREDENTIAL_KEY}
 * 加密）与掩码（{@code credential_mask}）；接口只回掩码，明文永不进 VO / 日志 / 快照。
 * {@code config_json} 是 jsonb 列（存 {@code allowedKbIds} / {@code kbNames}），写路径一律走
 * 自制 SQL 的 {@code ::jsonb} 强转（MP 标准 insert 对 jsonb 报 42804）。</p>
 */
@Data
@TableName("kb_connection")
public class KbConnection implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号（所有查询显式带 tenant_id，不接受前端传入） */
    private String tenantId;

    /** WEKNORA / RAGFLOW / MAXKB / LANGCHAIN_CHATCHAT / QANYTHING */
    private String provider;

    /** 连接名称 */
    private String displayName;

    /** 服务地址（http/https，保存前经 SSRF 校验与规范化） */
    private String baseUrl;

    /** 工作空间标识（WeKnora 为 X-Tenant-ID） */
    private String workspaceRef;

    /** 鉴权方式（本批固定 API_KEY） */
    private String authType;

    /** 凭据密文（ENC_ 前缀，独立密钥 AES） */
    private String credentialCiphertext;

    /** 凭据掩码（如 sk-****abcd），唯一出接口的凭据形态 */
    private String credentialMask;

    /** 非敏感配置 JSON（jsonb）：allowedKbIds / kbNames */
    private String configJson;

    /** 连接 / 读取超时（毫秒） */
    private Integer timeoutMs;

    /** 1=启用 0=停用 */
    private String enabled;

    /** 1=管理员已显式确认允许访问内网地址 0=默认 */
    private String allowPrivateNetwork;

    /** 最近一次测试连接状态：CONNECTED / UNAUTHORIZED / FAILED / UNCONFIGURED */
    private String lastTestStatus;

    private LocalDateTime lastTestAt;

    private String lastTestMessage;

    private Long createBy;

    private LocalDateTime createTime;

    private Long updateBy;

    private LocalDateTime updateTime;
}
