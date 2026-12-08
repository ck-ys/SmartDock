package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 恢复某一版的入参（写文件拍板板 Q14，2026-12-04）。
 *
 * <p>{@code version} 用字符串收：接口只认 {@code ^[1-9]\d{0,8}$}，其它一律 400——
 * 让非法值在到达存储层之前就被挡住（防线 ③）。</p>
 */
@Data
public class WorkspaceFileRestoreBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String threadId;

    private String path;

    private String version;
}
