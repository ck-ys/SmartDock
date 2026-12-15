package com.smartdock.assistant.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 自动化超预算审批人候选（计费批 Q8=1，2026-12-11 板）：
 * 只回 id / 昵称 / 账号，不暴露手机号邮箱。
 */
@Data
@AllArgsConstructor
public class AutomationApproverVo {

    private Long userId;
    private String nickName;
    private String userName;
}
