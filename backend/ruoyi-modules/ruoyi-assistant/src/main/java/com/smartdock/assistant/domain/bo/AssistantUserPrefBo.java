package com.smartdock.assistant.domain.bo;

import lombok.Data;

/**
 * 助手常规偏好入参（批C Q8 案1，2026-11-15）。
 *
 * <p>常规偏好八项（七项开关/枚举 + 回答偏好）一起保存（与前端「改哪项推整份」一致）：其余七项不传按默认值落库，
 * 不做部分更新——避免两台设备各改一半后互相盖出半新半旧的状态；回答偏好不传（旧前端/旧标签页）时沿用库里已有值，
 * 显式空串才清空，防止旧客户端改别的开关时把已填偏好顺手抹掉。</p>
 */
@Data
public class AssistantUserPrefBo {

    /** enter / ctrl-enter */
    private String sendKey;

    private Boolean streamOutput;

    private Boolean toolsOpen;

    private Boolean autoRetry;

    /** system / full / reduced */
    private String motion;

    /** standard / large */
    private String answerSize;

    private Boolean askAutoContinue;

    /** 回答偏好（最多 200 字；空=默认风格） */
    private String answerPreference;
}
