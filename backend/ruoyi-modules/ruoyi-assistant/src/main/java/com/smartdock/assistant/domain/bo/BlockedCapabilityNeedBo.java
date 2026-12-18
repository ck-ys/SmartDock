package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 用户点「我需要这个能力」的入参（三张板并行 Q2，2026-12-17）。
 *
 * <p>{@code need} 可为空：为空时由服务取本会话最近一次被挡登记的需求摘要，仍没有就记
 * 「用户点了需要这个能力」。{@code threadId} 必须是本人的会话。</p>
 */
@Data
public class BlockedCapabilityNeedBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话 threadId */
    private String threadId;

    /** 用户想做的事一句话摘要（可为空，≤500 字） */
    private String need;
}
