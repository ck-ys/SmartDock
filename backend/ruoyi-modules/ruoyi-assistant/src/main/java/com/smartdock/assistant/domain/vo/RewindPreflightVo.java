package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 消息回退预检出参（Q8-E，2026-12-27 契约 §5）：当前平台无安全文件回退/检查点机制，
 * 恒返回 supported=false、blocked=true、files=[]，reason 为用户可读原因。
 */
@Data
public class RewindPreflightVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 是否支持回退（当前恒 false） */
    private boolean supported;

    /** 不支持原因（用户可读） */
    private String reason;

    /** 是否被阻断（当前恒 true） */
    private boolean blocked;

    /** 受影响文件列表（当前恒空） */
    private List<RewindFileVo> files = new ArrayList<>();
}
