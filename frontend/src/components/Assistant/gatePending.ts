/**
 * 须知门挂起期间的请求上下文（2026-12-26 活体审查 P1 修复配套）。
 * 工作区与全局抽屉是同一个门卡的两个宿主：原先 fwd/附件/戳分别存在各自组件本地，
 * 在 /ai/assistant 弹出门卡后不刷新切到 /index，缓存的工作区让位给抽屉，
 * 抽屉点「继续发送」会拿不到原挂起上下文（附件丢失、思考档位/专家首条丢）。
 * 改为两宿主共读一份挂起态；每次挂起覆盖、放行/取消清空。
 */
export type GateAttachment = { name: string; size?: number };
export type GatePendingState = {
  fwd: Record<string, unknown> | undefined;
  attachments: GateAttachment[] | undefined;
  stamp: string;
  /** 挂起草稿的宿主清理输入框的回调：另一个宿主接手放行时也要清掉原输入框，防切回后重复草稿 */
  clearHeld: (() => void) | undefined;
};
export const gatePending: GatePendingState = {
  fwd: undefined,
  attachments: undefined,
  stamp: '',
  clearHeld: undefined
};
export function clearGatePending(): void {
  gatePending.fwd = undefined;
  gatePending.attachments = undefined;
  gatePending.stamp = '';
  gatePending.clearHeld = undefined;
}
