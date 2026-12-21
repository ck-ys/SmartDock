package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 置顶 / 取消置顶入参（契约 §3.5）。缺 {@code pinned} 由服务层报 400。
 */
@Data
public class FolderPinBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long folderId;

    /** true=置顶，false=取消置顶 */
    private Boolean pinned;
}
