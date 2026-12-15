package com.smartdock.market.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 扩展市场来源行（平台转向 B6，2026-12-14）。
 *
 * <p>官方源 source_key=official、builtin=1（启动幂等灌入，接口拒删）；自定义源由超管粘贴
 * 清单 JSON 新增。平台级表（tenant.excludes），没有租户列——所有读写都是全平台一份。</p>
 *
 * @author smartdock
 */
@Data
@TableName("sys_extension_source")
public class SysExtensionSource implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 来源类别：官方 */
    public static final String KIND_OFFICIAL = "OFFICIAL";

    /** 来源类别：自定义 */
    public static final String KIND_CUSTOM = "CUSTOM";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 来源标识（官方固定 official；自定义随机 custom-xxxxxx） */
    private String sourceKey;

    private String name;

    /** OFFICIAL / CUSTOM */
    private String kind;

    /** 1=内置官方源，接口拒绝删除 */
    private String builtin;

    /** 清单内容 sha-256 十六进制；官方源重灌时相同则跳过 */
    private String manifestHash;

    private Long createBy;

    private Date createTime;

    private Long updateBy;

    private Date updateTime;
}
