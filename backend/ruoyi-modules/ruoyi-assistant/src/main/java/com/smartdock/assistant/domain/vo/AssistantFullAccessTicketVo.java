package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 完全访问风险确认回执（业务走向板 Q7 D3，2026-12-16）。
 *
 * <p>服务端签发的随机回执，绑定当前登录用户与当前生效租户；前端拿到后随 AGUI
 * {@code forwardedProps.fullAccessTicket} 上行。服务端校验通过才允许 {@code autoLevel=full}
 * （含旧 {@code auto}），缺/过期/伪造/跨用户跨租户一律降级 {@code ask}。</p>
 */
@Data
public class AssistantFullAccessTicketVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 随机回执（只在签发响应里下发一次；服务端与共享存储只留哈希） */
    private String ticket;

    /** 过期时刻（epoch 毫秒） */
    private long expiresAt;

    /** 有效期（秒），供前端安排刷新（默认 1800 秒） */
    private long ttlSeconds;
}
