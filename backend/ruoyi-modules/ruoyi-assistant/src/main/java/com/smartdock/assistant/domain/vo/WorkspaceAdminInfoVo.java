package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 管理页「会话文件」页签（写文件拍板板 Q8，2026-12-04）：五行全部现算。
 */
@Data
public class WorkspaceAdminInfoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 存储根目录（服务器本地路径）；只有超级管理员拿得到，租户管理员是 null（前端显示「—」） */
    private String basePath;

    /** 多少天没访问自动清理 */
    private long retentionDays;

    /** 每个会话上限（MB） */
    private long sessionQuotaMb;

    /** 每个用户上限（MB，含留底） */
    private long userQuotaMb;

    /** 每个文件保留几版 */
    private int backupVersions;

    /** 当前占用字节数（租户管理员只算本租户） */
    private long usedBytes;

    /** 会话文件夹数（租户管理员只算本租户） */
    private long sessionDirs;

    /** 最久没动的时间（epoch ms，0=没有） */
    private long oldestAccessedAt;
}
