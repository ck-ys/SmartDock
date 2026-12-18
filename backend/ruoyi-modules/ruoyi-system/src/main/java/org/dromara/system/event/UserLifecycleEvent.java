package org.dromara.system.event;

import java.io.Serializable;

/**
 * 用户生命周期事件（Q20-1 离场止损）：停用 / 删除 / 角色变更后广播给依赖模块。
 *
 * <p>ruoyi-system 不odeline 不依赖 ruoyi-assistant（模块依赖方向固定），因此这里只发事件，
 * 自动化暂停、待审批转交、会话失效后的能力收敛由监听方处理。事件在事务提交后发出，
 * 调用方须在 afterCommit 语境（或直接用 ApplicationEventPublisher 在事务内发布亦可，
 * 监听方只做幂等的 UPDATE，不依赖事务回滚语义）。</p>
 *
 * @param tenantId         用户所属租户
 * @param userId           用户 ID
 * @param userType         用户类型（loginId 前缀，通常 sys_user）
 * @param action           动作
 * @param transferToUserId 删除时指定的接收人；其它动作恒为 null
 * @author smartdock
 */
public record UserLifecycleEvent(String tenantId, Long userId, String userType, Action action,
                                 Long transferToUserId) implements Serializable {

    public enum Action {
        /** 账号被停用：自动化/待审批暂停（不计失败、不发通知），旧 token 已踢 */
        DISABLED,
        /** 账号被删除：自动化/待审批转交或暂停 */
        DELETED,
        /** 角色或数据范围变更：旧 token 已踢，自动化下次执行按新权限重查 */
        ROLE_CHANGED,
        /** 重新启用：自动化保持暂停，必须本人确认后恢复（监听方无需自动恢复） */
        ENABLED
    }

    public UserLifecycleEvent(String tenantId, Long userId, String userType, Action action) {
        this(tenantId, userId, userType, action, null);
    }
}
