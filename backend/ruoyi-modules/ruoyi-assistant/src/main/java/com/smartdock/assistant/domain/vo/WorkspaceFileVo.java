package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 会话文件清单一行（写文件拍板板 Q9，2026-12-04）。时间一律 epoch 毫秒，前端用统一相对时间格式化。
 */
@Data
public class WorkspaceFileVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 相对会话文件夹的路径（正斜杠） */
    private String path;

    private String name;

    /** 小写扩展名：md / csv / json / txt；写文件总板 v1.2 起另有 xlsx / docx / pptx / pdf 四种文档 */
    private String ext;

    private long bytes;

    private int lines;

    /** 第几版（第几次写入） */
    private int version;

    private long modifiedAt;

    /** 是不是上传的原件（写文件总板 v1.2 Q1-2：原件对助手只读，只另存、不改它） */
    private boolean original;
}
