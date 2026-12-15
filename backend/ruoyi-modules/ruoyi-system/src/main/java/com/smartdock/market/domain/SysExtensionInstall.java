package com.smartdock.market.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 扩展安装态（平台转向 B6，2026-12-14）：按租户一行一条，UNIQUE (tenant_id, ext_key)。
 *
 * <p>租户级表，走租户插件——但读写一律显式带 tenantId 条件（Mapper 上
 * {@code @InterceptorIgnore} + 手写条件，同 {@code AssistantSkillMapper} 口径），
 * 不赌线程上的动态租户上下文：市场动作的 tenantId 由 controller 解析后显式传入。</p>
 *
 * @author smartdock
 */
@Data
@TableName("sys_extension_install")
public class SysExtensionInstall implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 安装态「启用」取值 0（本表对齐 RuoYi 的 0=正常口径） */
    public static final String ENABLED_YES = "0";

    /** 安装态「停用」取值 1 */
    public static final String ENABLED_NO = "1";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    /** 扩展标识（sys_extension.ext_key；来源删除后本行仍在，靠它对账） */
    private String extKey;

    /** SKILL_PACK / CONNECTOR / THEME（冗余存，来源删除后仍能分类渲染） */
    private String kind;

    /** 安装时的版本（来源更新后不动本列，直到用户点「更新」） */
    private String version;

    /** 0=启用；1=停用（连接器装完默认停用，超管配好地址/钥匙再启用） */
    private String enabled;

    /** 连接器 = mcp_server 行 id；技能包 / 主题为空 */
    private Long refId;

    /** 安装人 userId（连接器恒为超管） */
    private Long installedBy;

    private Date installedAt;

    private Date updateTime;
}
