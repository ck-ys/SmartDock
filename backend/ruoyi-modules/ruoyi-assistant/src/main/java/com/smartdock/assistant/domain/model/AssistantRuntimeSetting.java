package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 运行环境（第二道门）开关与最近一次体检（写文件总板 v1.2 Q4-1 / Q5-1，2026-12-06）。
 *
 * <p>全局一行（tenant_id=000000）：一份装给所有租户。开关默认关；打开时三步检测全过才算开
 * （找到命令 → 连得上服务 → 跑得起加固过的小房间），之后每天凌晨复检、每次使用前再探。</p>
 *
 * <p>字段用字符 {@code '0'/'1'} 表示布尔，与仓内既有表（del_flag / status）同一写法，不另起 boolean 列。</p>
 */
@Data
@TableName("assistant_runtime_setting")
public class AssistantRuntimeSetting implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 全局行固定 000000 */
    private String tenantId;

    /** '1'=管理员打开过（还要求 status=READY 才真的放出「运行脚本」） */
    private String enabled;

    /** UNKNOWN / READY / UNAVAILABLE */
    private String status;

    /** 最近一次体检：① 找得到 docker 命令（'1'/'0'） */
    private String stepFind;

    /** ② 连得上 Docker 服务 */
    private String stepDaemon;

    /** ③ 跑得起加固过的测试小房间 */
    private String stepProbe;

    /** 没通过的那一步的人话原因（通过时为空） */
    private String detail;

    private Date lastCheckAt;

    private Long updateBy;

    private Date updateTime;
}
