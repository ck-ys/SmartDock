import { describe, expect, it } from 'vitest';
import {
  OPENING_BLOCKED_MSG,
  createOpeningGuard,
  shouldBlockSendForOpening,
  type OpeningGuardHooks
} from './assistantOpening';

type Row = { id: number | string; threadId: string };

function setupGuard() {
  const state: {
    opening: boolean;
    selected: Row | null;
    selectedId: string | number;
    threadId: string;
    sent: Array<[string, string]>;
  } = {
    opening: false,
    selected: { id: 1, threadId: 'old' },
    selectedId: '1',
    threadId: 'old',
    sent: []
  };
  const hooks: OpeningGuardHooks<Row> = {
    setOpening: (o) => {
      state.opening = o;
    },
    getSelection: () => ({ selected: state.selected, selectedId: state.selectedId }),
    setSelection: (selected, selectedId) => {
      state.selected = selected;
      state.selectedId = selectedId;
    }
  };
  const guard = createOpeningGuard<Row>(hooks);
  function trySend(text: string) {
    if (shouldBlockSendForOpening(state.opening)) return false;
    state.sent.push([state.threadId, text]);
    return true;
  }
  return { state, guard, trySend };
}

describe('shouldBlockSendForOpening / OPENING_BLOCKED_MSG', () => {
  it('加载中禁发；未加载时放行；提示是人话', () => {
    expect(shouldBlockSendForOpening(true)).toBe(true);
    expect(shouldBlockSendForOpening(false)).toBe(false);
    expect(OPENING_BLOCKED_MSG).toContain('加载');
    expect(OPENING_BLOCKED_MSG).toContain('稍等');
  });
});

describe('createOpeningGuard: 慢加载期禁发 / 失败回滚 / 晚归防覆盖', () => {
  it('mock 慢加载：加载中发送被拦，不会带着旧 threadId 发出去；applyHistory 完成后才可发', async () => {
    const { state, guard, trySend } = setupGuard();
    const target: Row = { id: 2, threadId: 'next' };
    let finishLoad!: () => void;
    const slow = new Promise<void>((r) => {
      finishLoad = r;
    });

    const mySeq = guard.begin(target, '2');
    expect(state.opening).toBe(true);
    expect(state.selected).toBe(target);
    expect(state.selectedId).toBe('2');

    // 历史还在路上：点发送必须被拦，且不能拿旧 threadId 发出去
    expect(trySend('加载中点发送')).toBe(false);
    expect(state.sent).toEqual([]);
    expect(state.threadId).toBe('old');

    finishLoad();
    await slow;
    // applyHistory 完成：threadId 切到新会话，再 commit 撤下 opening
    state.threadId = 'next';
    state.selected = target;
    state.selectedId = '2';
    expect(guard.commit(mySeq)).toBe(true);
    expect(state.opening).toBe(false);
    expect(trySend('加载完成后的问题')).toBe(true);
    expect(state.sent).toEqual([['next', '加载完成后的问题']]);
  });

  it('加载失败：opening 撤下，选中态回滚到打开前的原会话', () => {
    const { state, guard } = setupGuard();
    const before = state.selected;
    const target: Row = { id: 2, threadId: 'next' };
    const mySeq = guard.begin(target, '2');
    expect(guard.fail(mySeq)).toBe(true);
    expect(state.opening).toBe(false);
    expect(state.selected).toBe(before);
    expect(state.selectedId).toBe('1');
    expect(state.threadId).toBe('old');
  });

  it('连点 A→B：快照保留最初的稳定会话；A 晚归 commit 不覆盖 B，也不提前撤 opening', () => {
    const { state, guard } = setupGuard();
    const original = state.selected;
    const a: Row = { id: 2, threadId: 'a' };
    const b: Row = { id: 3, threadId: 'b' };
    const seqA = guard.begin(a, '2');
    const seqB = guard.begin(b, '3');
    expect(state.opening).toBe(true);
    expect(state.selected).toBe(b);

    // A 晚归：不是当前代数，不能提交/不能覆盖 B
    expect(guard.commit(seqA)).toBe(false);
    expect(state.opening).toBe(true);

    // B 失败：回滚到最初快照 original，而不是半途的 A
    expect(guard.fail(seqB)).toBe(true);
    expect(state.opening).toBe(false);
    expect(state.selected).toBe(original);
    expect(state.selectedId).toBe('1');
  });

  it('新建会话等取消：opening 立刻撤下，在途旧请求晚归 commit 无效', () => {
    const { state, guard } = setupGuard();
    const seq = guard.begin({ id: 2, threadId: 'next' }, '2');
    guard.cancel();
    expect(state.opening).toBe(false);
    expect(guard.commit(seq)).toBe(false);
    expect(guard.seq).toBeGreaterThan(seq);
  });
});
