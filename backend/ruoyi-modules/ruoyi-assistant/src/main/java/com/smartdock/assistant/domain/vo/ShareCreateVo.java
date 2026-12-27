package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 创建分享成功出参（Q8-S，2026-12-27 契约 §5）。
 */
@Data
public class ShareCreateVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 分享记录 id */
    private Long id;

    /** 32 位分享 token */
    private String token;

    /** 公开分享页面地址（前端页面地址 + /s/{token}） */
    private String url;
}
