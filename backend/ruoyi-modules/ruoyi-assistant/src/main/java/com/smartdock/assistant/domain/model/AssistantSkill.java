package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 技能在线层（5b 批，2026-10-28 拍板 题1 甲/题2 甲）：技能内容的数据库行。
 *
 * <p>层序语义：jar 内置（classpath /skills）→ 部署机目录（config/skills）→ <b>本表（最高）</b>，
 * 同 skill_id 后层胜。{@code tenant_id='000000'} 行=全局基线；租户行覆盖同 skill_id 全局行
 * （A 单位改的 B 单位看不见）。管理台删掉在线行=自动露出下层（内置=恢复出厂）。</p>
 *
 * <p>无触发词列（题7 甲）：{@code description}（一句话说明）是模型判断什么时候用这个
 * 技能的唯一依据。租户管理员维护，显式保存 tenantId，不继承 TenantEntity（与公告表同款）。</p>
 *
 * @author smartdock
 */
@Data
@TableName("assistant_skill")
public class AssistantSkill implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id")
    private Long id;

    /** 租户编号（000000=全局基线行） */
    private String tenantId;

    /** 技能标识（与 jar 内置同名=覆写；租户+技能 唯一索引） */
    private String skillId;

    /** 显示名（空=用 skillId） */
    private String displayName;

    /** 一句话说明（模型触发唯一依据；上限 1024，超长保存拦） */
    private String description;

    /** 最低角色：member/publisher/admin（对内置覆写只升不降，题5 防呆①） */
    private String minRole;

    /** 正文 Markdown（题5 防呆③：上限 2 万字） */
    private String body;

    /** 停用：1=本行存在但不参与装载（内置技能「彻底不要」的形态） */
    private Integer disabled;

    /** 所属业务模块（平台转向 B2，2026-12-14）：core=核心恒可见；其余跟随模块开关（空读作 core） */
    private String moduleKey;

    /** Q16（2026-12-16）：成员自助安装/来源追溯字段——来源标识（official/来源 id/import） */
    private String source;

    /** Q16：安装包版本 */
    private String version;

    /** Q16：SKILL.md 内容指纹（SHA-256） */
    private String sha256;

    /** Q16：安装操作人（成员自助安装时记录；管理员保存行可为空） */
    private Long installedBy;

    /** Q16：安装时间 */
    private Date installedAt;

    /** Q16：1=技能包含 scripts/references/assets，0/null=纯提示词 */
    private Integer hasScripts;

    /** 专家包（二期之三）：来源专家包标识；NULL=非专家包技能 */
    private String packageId;

    /** 专家包（二期之三）：来源包版本 */
    private String packageVersion;

    /** 专家包（二期之三）：包内原始正文哈希（本地修改判定基线；手工保存不覆盖） */
    private String originSha256;

    /** 创建人（userId） */
    private Long createBy;

    /** 创建时间 */
    private java.util.Date createTime;

    /** 最后修改人（审计位） */
    private Long updateBy;

    /** 最后修改时间 */
    private java.util.Date updateTime;
}
