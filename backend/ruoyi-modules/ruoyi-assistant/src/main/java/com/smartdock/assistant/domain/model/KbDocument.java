package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识库文档台账（只记元数据与状态，不保存文档本体）。
 *
 * <p>状态机：UPLOADING（上传中）→ PARSING（解析中）→ READY（已就绪）/ FAILED（解析失败）。
 * 删除先调外库成功后再删台账；外库失败保留台账。</p>
 */
@Data
@TableName("kb_document")
public class KbDocument implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long connectionId;

    /** 外部知识库 id */
    private String kbId;

    /** 外部文档 id（WeKnora knowledge id） */
    private String externalDocId;

    /** 净化后的文件名 */
    private String fileName;

    private String mimeType;

    private Long sizeBytes;

    /** 内容 SHA-256（同库重复提示） */
    private String contentHash;

    /** UPLOADING / PARSING / READY / FAILED */
    private String uploadStatus;

    private String errorMessage;

    private Long createBy;

    private LocalDateTime createTime;

    private Long updateBy;

    private LocalDateTime updateTime;
}
