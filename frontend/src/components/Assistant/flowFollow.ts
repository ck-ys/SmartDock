export interface FlowFollowFlags {
  follow: boolean;
  turnCount: number;
  queueCount: number;
}

/**
 * 工单5 M390-05：欢迎态 = 还没有任何回合与排队消息。
 * 打开会话页 / 新会话停在顶部（scrollTop=0），顶栏不会盖住欢迎语第一行。
 */
export function isWelcomeFlow(turnCount: number, queueCount: number): boolean {
  return !(turnCount > 0) && !(queueCount > 0);
}

/** 自动贴底判定：用户处于跟随状态，且已经有消息内容；欢迎态一律不自动滚到底 */
export function shouldStickToBottom(flags: FlowFollowFlags): boolean {
  return flags.follow && !isWelcomeFlow(flags.turnCount, flags.queueCount);
}
