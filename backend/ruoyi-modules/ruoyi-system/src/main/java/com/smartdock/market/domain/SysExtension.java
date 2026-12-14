package com.smartdock.market.domain;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 扩展市场目录条目（平台转向 B6，2026-12-14）。
 *
 * <p>市场只卖三类扩展：技能包 / 连接器 / 主题；业务模块（画像 / 计费 / 风控 / 任务 / 文件安全）
 * 走「业务模块」页的开关，永不在市场里。payload 是 jsonb：本实体只在读取侧把它当字符串
 * 拿出来（PG 驱动 getString 直接给 jsonb 文本），写入一律走
 * {@code SysExtensionMapper.upsert} 的 {@code ::jsonb} 定制 SQL——所以这里标
 * NEVER 策略，防止 MyBatis-Plus 生成的 insert/update 把 String 硬塞 jsonb 列报类型错。</p>
 *
 * @author smartdock
 */
@Data
@TableName("sys_extension")
public class SysExtension implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 扩展类别：技能包 */
    public static final String KIND_SKILL_PACK = "SKILL_PACK";

    /** 扩展类别：连接器（外部 MCP 服务模板） */
    public static final String KIND_CONNECTOR = "CONNECTOR";

    /** 扩展类别：主题（外观色板） */
    public static final String KIND_THEME = "THEME";

    /** 平台级表：条目「可用」取值 0（对齐 sys_config 的 0=正常口径） */
    public static final String ENABLED_YES = "0";

    /** 平台级表：条目「下架」取值 1 */
    public static final String ENABLED_NO = "1";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属来源（sys_extension_source.id） */
    private Long sourceId;

    /** 扩展标识（全平台唯一；安装表按它对账） */
    private String extKey;

    /** SKILL_PACK / CONNECTOR / THEME */
    private String kind;

    private String name;

    /** 一句话摘要（目录卡片用） */
    private String summary;

    /** 全量描述（详情页用） */
    private String description;

    /** 来源里的最新版本 */
    private String version;

    /** 最低应用版本（semver；空 = 不限） */
    private String minAppVersion;

    /** 类别载荷：技能清单 / 连接器参数 / 色板名；读写口径见类注释 */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String payload;

    /** 非表字段：处理器调用前由市场服务装入的引用提示（连接器 = 已装 mcp_server 行 id），实体读写不碰库 */
    @TableField(exist = false)
    private Long refIdHint;

    /** 逗号分隔标签（目录搜索命中面） */
    private String tags;

    /** 更新日志（详情页用） */
    private String changelog;

    /** 0=可用；1=下架（目录不列，已装不受影响） */
    private String enabled;

    private Date createTime;

    private Date updateTime;
}
