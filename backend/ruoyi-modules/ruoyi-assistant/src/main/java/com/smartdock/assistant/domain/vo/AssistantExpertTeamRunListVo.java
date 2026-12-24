package com.smartdock.assistant.domain.vo;

import java.util.List;

/** 会话的开团记录列表（第三期，契约 §6.2）：按 create_time desc 最多 10 条。 */
public record AssistantExpertTeamRunListVo(
    List<AssistantExpertTeamRunVo> items
) {
}
