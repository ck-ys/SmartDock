/**
 * B1 首批止血（2026-12-16）：生成中切会话/新建先确认，确认后只停一次并给「已中断」回执。
 *
 * 纯函数模块：判定与文案可单测；宿主（工作台/抽屉）只负责把确认框、stop、toast 接进来。
 * 纪律：
 * - 没有在生成 → 直接放行（不弹框、不 stop）；
 * - 点当前正在生成的同一个会话 → 直接放行（同 threadId 不确认也不停流）；
 * - 确认框取消 → 返回 false，宿主不得改选中/不得 stop；
 * - 确认框打开期间再点入口 → 并发第二次直接拒绝，避免重复弹框/重复 stop；
 * - 确认期间回答已自然结束 → 不再 stop，也不谎报「已中断」。
 */
export type InterruptKind = 'switch' | 'new';

export interface InterruptState {
  sending: boolean;
  currentThreadId?: string;
  targetThreadId?: string;
}

/** 是否需要先弹确认：生成中且目标不是当前生成中的会话（新建没有 targetThreadId） */
export function shouldConfirmInterrupt(s: InterruptState): boolean {
  if (!s.sending) {
    return false;
  }
  if (s.targetThreadId && s.currentThreadId && s.targetThreadId === s.currentThreadId) {
    return false;
  }
  return true;
}

export interface InterruptDialogCopy {
  title: string;
  message: string;
  confirmButtonText: string;
  cancelButtonText: string;
  type: 'warning';
}

export function interruptDialogCopy(kind: InterruptKind): InterruptDialogCopy {
  if (kind === 'new') {
    return {
      title: '当前还在回答中，确定要新建会话吗？',
      message: '当前回答还在生成。继续会先停止这次回答，再新建会话；不想中断可以取消。',
      confirmButtonText: '停止并新建',
      cancelButtonText: '继续等待',
      type: 'warning'
    };
  }
  return {
    title: '当前还在回答中，确定要切换会话吗？',
    message: '当前回答还在生成。继续会先停止这次回答，再切换到所选会话；不想中断可以取消。',
    confirmButtonText: '停止并切换',
    cancelButtonText: '继续等待',
    type: 'warning'
  };
}

/** 确认后的宿主级回执（toast）：明确含「已中断」，不依赖会被切换清掉的 turn 提示 */
export function interruptedReceipt(kind: InterruptKind): string {
  return kind === 'new' ? '已中断当前回答，已开始新会话' : '已中断当前回答，已切换到所选会话';
}

export interface InterruptConfirmOptions {
  title: string;
  message: string;
  confirmButtonText: string;
  cancelButtonText: string;
  type: 'warning';
}

export interface InterruptGuardDeps {
  getSending: () => boolean;
  getThreadId: () => string;
  confirm: (opts: InterruptConfirmOptions) => Promise<unknown>;
  stop: (pauseQueue?: boolean) => void;
  notify: (text: string, kind?: 'ok' | 'err' | 'info') => void;
}

export interface InterruptGuard {
  /** 返回 true=可以继续执行切换/新建；false=取消或正在确认中，宿主应原地返回 */
  proceed: (kind: InterruptKind, targetThreadId?: string) => Promise<boolean>;
  readonly pending: boolean;
}

export function createInterruptGuard(deps: InterruptGuardDeps): InterruptGuard {
  let pending = false;
  return {
    get pending() {
      return pending;
    },
    async proceed(kind, targetThreadId) {
      if (pending) {
        return false;
      }
      if (
        !shouldConfirmInterrupt({
          sending: deps.getSending(),
          currentThreadId: deps.getThreadId(),
          targetThreadId
        })
      ) {
        return true;
      }
      pending = true;
      try {
        try {
          await deps.confirm(interruptDialogCopy(kind));
        } catch {
          return false;
        }
        if (!deps.getSending()) {
          return true;
        }
        deps.stop(true);
        deps.notify(interruptedReceipt(kind), 'info');
        return true;
      } finally {
        pending = false;
      }
    }
  };
}
