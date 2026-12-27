/**
 * B3 首批止血（2026-12-16）：Esc 分层优先级（工作台/抽屉共用）。
 *
 * 优先级（高 → 低）：
 * 0. 命令面板（Q7，GLM54 P2-7）→ 只关面板（全屏模态盖在最上层，焦点落到 body 也先收它）
 * 1. 重命名输入框 → 只取消重命名（不停生成）
 * 2. pending 确认卡 → 聚焦/提示确认卡（不停止、不关面板）
 * 3. 帮助弹层 → 关帮助
 * 4. 状态胶囊浮层（Q10-02）→ 只关浮层并回焦胶囊
 * 5. 会话内查找条（Q10-26）→ 关查找
 * 6. 各菜单/侧栏（个人菜单 / 任务筛选 / 更多 / 任务菜单 / 会话菜单 / 侧栏）
 * 7. 输入区弹层（命令 / 组合 / auto / ring / 风险确认等）
 * 8. 须知门 → 吞掉 Esc
 * 9. 无任何弹层且生成中 → 停止生成（输入框聚焦也算，和停止按钮 title「Esc 同效」一致）
 * 10. 其它 → none（宿主可自行决定是否收起面板）
 *
 * 注意：inputFocused 只是上下文，不作为提前拦截条件——只有重命名这类输入弹层才优先。
 */
export type EscAction =
  | 'palette'
  | 'cancel-rename'
  | 'pending-ask'
  | 'help'
  | 'capsule'
  | 'find'
  | 'user-menu'
  | 'task-filter'
  | 'more-menu'
  | 'task-menu'
  | 'session-menu'
  | 'side'
  | 'composer-pop'
  | 'gate'
  | 'stop'
  | 'none';

export interface EscContext {
  /** Q7 / GLM54 P2-7：命令面板正在展开（全屏模态，优先级最高） */
  paletteOpen?: boolean;
  renaming?: boolean;
  pendingAsk?: boolean;
  helpOpen?: boolean;
  /** Q10-02：状态胶囊浮层正在展开 */
  capsuleOpen?: boolean;
  /** Q10-26：会话内查找条正在展开 */
  findOpen?: boolean;
  /** Q10-08：左下个人菜单正在展开 */
  userMenuOpen?: boolean;
  taskFilterOpen?: boolean;
  moreOpen?: boolean;
  taskMenuOpen?: boolean;
  sessionMenuOpen?: boolean;
  sideOpen?: boolean;
  composerPopOpen?: boolean;
  gateOpen?: boolean;
  sending?: boolean;
  /** 仅作上下文记录：输入框聚焦不再阻断 fallback stop */
  inputFocused?: boolean;
}

export function resolveEscAction(ctx: EscContext): EscAction {
  if (ctx.paletteOpen) return 'palette';
  if (ctx.renaming) return 'cancel-rename';
  if (ctx.pendingAsk) return 'pending-ask';
  if (ctx.helpOpen) return 'help';
  if (ctx.capsuleOpen) return 'capsule';
  if (ctx.findOpen) return 'find';
  if (ctx.userMenuOpen) return 'user-menu';
  if (ctx.taskFilterOpen) return 'task-filter';
  if (ctx.moreOpen) return 'more-menu';
  if (ctx.taskMenuOpen) return 'task-menu';
  if (ctx.sessionMenuOpen) return 'session-menu';
  if (ctx.sideOpen) return 'side';
  if (ctx.composerPopOpen) return 'composer-pop';
  if (ctx.gateOpen) return 'gate';
  if (ctx.sending) return 'stop';
  return 'none';
}
