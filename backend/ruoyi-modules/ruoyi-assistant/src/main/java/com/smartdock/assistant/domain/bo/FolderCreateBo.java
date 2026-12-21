package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 创建项目任务入参（契约 §3.7）：{@code threadId} 可回退 {@code X-Thread-Id} 头；
 * {@code name} 由服务层校验（trim 后 1-60 码点）。不加运行时 Bean Validation 注解——
 * 现有全局处理器会把校验异常包成 body.code=500，契约要求业务校验一律 400。
 */
@Data
public class FolderCreateBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 任务号 / 项目工作区键（≤128） */
    private String threadId;

    /** 项目名称（1-60 码点） */
    private String name;
}
