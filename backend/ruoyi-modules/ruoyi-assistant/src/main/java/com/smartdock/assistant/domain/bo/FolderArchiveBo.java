package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 归档 / 恢复项目入参（契约 §3.5）：归档是软归档（不物理删），传 false 恢复。
 */
@Data
public class FolderArchiveBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long folderId;

    /** true=归档，false=恢复 */
    private Boolean archived;
}
