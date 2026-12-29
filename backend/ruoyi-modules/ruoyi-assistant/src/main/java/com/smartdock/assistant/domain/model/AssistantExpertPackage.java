package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 租户级已安装专家包（二期之三 · WP2）。
 *
 * <p>一行代表「本租户当前安装的某个专家包」，指向当前生效版本 {@code currentVersion} /
 * {@code contentHash}；历史版本内容在 {@code assistant_expert_package_version} 只读快照中，
 * 回滚只切换指针，不删除历史。{@code packageId} 是包内 {@code plugin.json} 的 {@code name}，
 * 租户内唯一。</p>
 */
@Data
@TableName("assistant_expert_package")
public class AssistantExpertPackage implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 专家包标识（包内 plugin.json name；租户内唯一） */
    private String packageId;

    /** 展示名 */
    private String displayName;

    /** 说明 */
    private String description;

    /** 来源类型：builtin=内置推荐包安装 / zip=上传 ZIP 导入 */
    private String sourceKind;

    /** 来源分级：official=官方精选（内置推荐包） / verified=社区验证（预留） / self=自导入（ZIP） */
    private String certification;

    /** 来源地址（仅登记，不主动拉取） */
    private String sourceUrl;

    /** 来源参考（zip 指纹或 builtin 标识，仅作追溯） */
    private String sourceRef;

    /** 当前生效版本号 */
    private String currentVersion;

    /** 当前生效内容指纹（SHA-256 小写 hex） */
    private String contentHash;

    /** 白名单投影后的包清单 JSON */
    private String manifestJson;

    /** 安装操作人 */
    private Long installedBy;

    /** 安装时间 */
    private LocalDateTime installedAt;

    /** 最后修改人（更新/回滚） */
    private Long updateBy;

    /** 最后修改时间 */
    private LocalDateTime updateTime;
}
