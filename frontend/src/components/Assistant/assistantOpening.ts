/**
 * B2 首批止血（2026-12-16）：打开/切换会话加载历史期间（opening）禁发、防串 threadId。
 *
 * 纯状态守卫（宿主接入 setOpening / selection hooks）：
 * - begin：设 opening=true 并乐观选中目标会话；连续点击时保留最早一次「稳定会话」快照；
 * - commit：仅当前代数生效，撤下 opening；
 * - fail：仅当前代数生效，撤下 opening 并回滚到打开前的选中态（不把旧会话写串）；
 * - cancel：新建会话/离开时使在途打开作废（代数递增、opening 撤下）。
 * 页面级是否禁发由 shouldBlockSendForOpening 统一判定；发送提示 OPENING_BLOCKED_MSG。
 */
export const OPENING_BLOCKED_MSG = '会话还在加载，稍等一下再发送';

export function shouldBlockSendForOpening(opening: boolean): boolean {
  return opening === true;
}

export interface OpeningSelection<T> {
  selected: T | null;
  selectedId: string | number;
}

export interface OpeningGuardHooks<T> {
  setOpening: (opening: boolean) => void;
  getSelection?: () => OpeningSelection<T>;
  setSelection?: (selected: T | null, selectedId: string | number) => void;
}

export interface OpeningGuard<T> {
  readonly seq: number;
  readonly opening: boolean;
  begin: (target: T, targetId: string | number) => number;
  commit: (mySeq: number) => boolean;
  fail: (mySeq: number) => boolean;
  cancel: () => void;
}

export function createOpeningGuard<T>(hooks: OpeningGuardHooks<T>): OpeningGuard<T> {
  let seq = 0;
  let opening = false;
  let rollback: OpeningSelection<T> | null = null;
  return {
    get seq() {
      return seq;
    },
    get opening() {
      return opening;
    },
    begin(target, targetId) {
      // 连点 A→B：A 还没加载完，不是稳定态；保留最早一次快照，B 失败时回滚到最初会话
      if (!opening && hooks.getSelection) {
        rollback = hooks.getSelection();
      }
      seq += 1;
      opening = true;
      hooks.setOpening(true);
      hooks.setSelection?.(target, targetId);
      return seq;
    },
    commit(mySeq) {
      if (mySeq !== seq) {
        return false;
      }
      opening = false;
      rollback = null;
      hooks.setOpening(false);
      return true;
    },
    fail(mySeq) {
      if (mySeq !== seq) {
        return false;
      }
      opening = false;
      hooks.setOpening(false);
      if (rollback) {
        hooks.setSelection?.(rollback.selected, rollback.selectedId);
      }
      rollback = null;
      return true;
    },
    cancel() {
      seq += 1;
      opening = false;
      rollback = null;
      hooks.setOpening(false);
    }
  };
}
