package com.smartdock.assistant.domain.bo;

import lombok.Data;

/**
 * 助手常规偏好入参（批C Q8 案1，2026-11-15；2027-01-02 Q3-1 加 writeMode）。
 *
 * <p>常规偏好八项（七项开关/枚举 + 回答偏好）默认一起保存（与前端「改哪项推整份」一致）：其余七项不传按默认值落库，
 * 不做部分更新——避免两台设备各改一半后互相盖出半新半旧的状态；回答偏好不传（旧前端/旧标签页）时沿用库里已有值，
 * 显式空串才清空，防止旧客户端改别的开关时把已填偏好顺手抹掉。</p>
 *
 * <p>writeMode 可选，省略/null 走上面的原全量覆盖（兼容旧客户端）；patch 只更新传入的非 null 字段
 * （其余列保留库中原值，缺行插入时按原默认补齐）；initial 只在缺行时插入、冲突 DO NOTHING，
 * 防首次拉取的旧默认回填覆盖另一台设备已保存的偏好。</p>
 */
@Data
public class AssistantUserPrefBo {

    /** 写入模式：省略/null=原全量覆盖；patch=只改传入的非 null 项；initial=缺行才插入（冲突不覆盖） */
    private String writeMode;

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
