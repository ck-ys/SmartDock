package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 重命名项目入参（契约 §3.4）：{@code name} trim 后 1-60 码点；允许重名。
 * 不加运行时 Bean Validation 注解，由服务层抛 {@code ServiceException(400)}。
 */
@Data
public class FolderRenameBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id */
    private Long folderId;

    /** 新名称 */
    private String name;
}
