package org.dromara.system.event;

import java.io.Serializable;

/**
 * 租户生命周期事件（Q20-1 单位离场止损）：停用 / 到期 / 注销 / 续期启用。
 *
 * <p>租户侧状态变更发生在 ruoyi-system；后台任务（自动化认领/开跑、每日摘要推送）在
 * ruoyi-assistant，因此同样通过事件广播。租户停用或到期期间：登录被拒、会话被踢、写操作
 * 被状态守卫拒绝、自动化与摘要不执行且不计失败/不发通知；续期或重新启用后仍保持暂停，
 * 由负责人确认后再恢复。</p>
 *
 * @param tenantId 租户编号
 * @param action   动作
 * @author smartdock
 */
public record TenantLifecycleEvent(String tenantId, Action action) implements Serializable {

    public enum Action {
        /** 停用：冻结登录、踢全租户会话、禁止写 */
        DISABLED,
        /** 重新启用（或续期）：保持暂停，等待负责人确认 */
        ENABLED,
        /** 注销：已完成导出/备份确认后清业务数据/文件/模型钥匙/成员 */
        CANCELLED,
        /** 到期前提醒触发（负责人收件箱） */
        EXPIRING
    }
}
