package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 用户点「我需要这个能力」的回执（三张板并行 Q2，2026-12-17）：固定字段 {@code ok/recorded}。
 *
 * <ul>
 *   <li>{@code ok=true, recorded=true}：已登记（或 60 秒内已经登记过一条，幂等返回）；</li>
 *   <li>{@code ok=true, recorded=false}：当前运行环境可用（状态 C），无需登记，不写库。</li>
 * </ul>
 */
@Data
public class BlockedCapabilityNeedVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 请求是否被正常受理 */
    private boolean ok;

    /** 这次调用是否留下了登记（状态 C 时不写库，为 false） */
    private boolean recorded;

    public BlockedCapabilityNeedVo() {
    }

    public BlockedCapabilityNeedVo(boolean ok, boolean recorded) {
        this.ok = ok;
        this.recorded = recorded;
    }
}
