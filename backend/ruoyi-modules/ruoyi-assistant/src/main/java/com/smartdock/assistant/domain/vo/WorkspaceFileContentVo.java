package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会话文件内容（写文件拍板板 Q9 防线 ④ / Q13，2026-12-04）。
 *
 * <p>超过读接口上限（默认 1 MB，assistant.workspace.preview-limit-bytes 可调）时只返回开头一段：
 * {@code truncated=true}、{@code totalBytes} 照实给，前端按实际拿到的字节提示「只显示前 X」并引导下载。</p>
 */
@Data
public class WorkspaceFileContentVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String path;

    private String name;

    private String ext;

    private String content;

    /** 内容是否被截断（读接口上限，默认 1 MB、可配） */
    private boolean truncated;

    /** 文件真实字节数（截断时也照实给） */
    private long totalBytes;

    private int lines;

    /** 服务端实际读到的字节数 */
    private long bytes;

    /** 这是第几版 */
    private int version;

    /** 一共还能查到几版（含当前，最多 5） */
    private int totalVersions;

    /** 是不是当前版本（旧版本可恢复） */
    private boolean current;

    private long writtenAt;

    /** 是不是上传的原件（写文件总板 v1.2 Q1-2）；文档没有文字内容，content 为空、只回文件信息 */
    private boolean original;
}
