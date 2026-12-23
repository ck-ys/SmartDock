package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家包版本快照（二期之三 · WP2，只读）。
 *
 * <p>每次导入 / 更新落一份与包内容指纹对应的快照；回滚只从快照恢复，不删历史。
 * {@code filesJson} 只保存声明式文本正文与脚本 / hooks 元数据（路径、大小、sha256），
 * 不保存脚本内容；{@code scanJson} 保存脱敏后的扫描结论。</p>
 */
@Data
@TableName("assistant_expert_package_version")
public class AssistantExpertPackageVersion implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 专家包标识 */
    private String packageId;

    /** 版本号（来自包内 plugin.json version） */
    private String version;

    /** 内容指纹（SHA-256 小写 hex） */
    private String contentHash;

    /** 白名单投影后的包清单 JSON */
    private String manifestJson;

    /** 声明式文件快照与脚本元数据 JSON（含本地修改备份 localOverrides） */
    private String filesJson;

    /** 扫描结论 JSON（findings / 统计 / zip 指纹） */
    private String scanJson;

    /** 写入操作人 */
    private Long createdBy;

    /** 写入时间 */
    private LocalDateTime createdAt;
}
