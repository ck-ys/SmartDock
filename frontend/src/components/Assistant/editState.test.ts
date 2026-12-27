import { describe, expect, it } from 'vitest';
import {
  canSubmitEdit,
  cutHistoryForEdit,
  cutTurnsForEdit,
  editErrorMessage,
  loadedConfigFields,
  loadedConfigOfTurn,
  matchEditTarget,
  userMessageActions,
  visibleUserTurnPosition,
  workspaceRewindOption,
  type RewindPreflight
} from './editState';

const SAFE_PREFLIGHT: RewindPreflight = {
  supported: true,
  blocked: false,
  files: [{ path: 'src/a.ts', safe: true }]
};

describe('Q8 消息编辑：用户消息动作入口', () => {
  it('只有最后一条用户消息有编辑入口，更早的消息只有复制', () => {
    const first = userMessageActions({ index: 0, total: 3, turnId: 't1' });
    expect(first).toEqual({ canCopy: true, canEdit: false, editingHere: false });
    const last = userMessageActions({ index: 2, total: 3, turnId: 't3' });
    expect(last).toEqual({ canCopy: true, canEdit: true, editingHere: false });
    const single = userMessageActions({ index: 0, total: 1, turnId: 't1' });
    expect(single.canEdit).toBe(true);
  });

  it('正在编辑的那条消息：原气泡不变、编辑入口隐藏、显示「正在下方编辑」标记', () => {
    const editing = userMessageActions({ index: 1, total: 2, turnId: 't2', editingTurnId: 't2' });
    expect(editing).toEqual({ canCopy: true, canEdit: false, editingHere: true });
    const other = userMessageActions({ index: 1, total: 2, turnId: 't2', editingTurnId: 't9' });
    expect(other.canEdit).toBe(true);
    expect(other.editingHere).toBe(false);
  });

  it('GLM54 P2-8 补跑轮不占位：最后一条真实用户消息之后跟着 confirmResume 轮时仍有编辑入口', () => {
    const turns = [{ id: 't1' }, { id: 'r1', confirmResume: true }];
    const pos = visibleUserTurnPosition(turns, 't1');
    expect(pos).toEqual({ index: 0, total: 1 });
    expect(userMessageActions({ index: pos.index, total: pos.total, turnId: 't1' }).canEdit).toBe(true);
    // 补跑轮不是用户消息：不出编辑入口
    expect(userMessageActions({ index: 0, total: 1, turnId: 'r1', confirmResume: true }).canEdit).toBe(false);
    // 后面已有新真实消息：旧消息没有编辑入口，新消息有
    const more = [{ id: 't1' }, { id: 'r1', confirmResume: true }, { id: 't2' }];
    expect(visibleUserTurnPosition(more, 't1')).toEqual({ index: 0, total: 2 });
    expect(visibleUserTurnPosition(more, 't2')).toEqual({ index: 1, total: 2 });
    expect(visibleUserTurnPosition(more, 'nope')).toEqual({ index: -1, total: 2 });
  });
});

describe('Q8 消息编辑：空文本 + 无附件不能发送', () => {
  it('空文本且无附件 / 无引用 -> 不可提交', () => {
    expect(canSubmitEdit({ text: '', attachmentCount: 0, quoteCount: 0 })).toBe(false);
    expect(canSubmitEdit({ text: '   \n\t ', attachmentCount: 0, quoteCount: 0 })).toBe(false);
  });

  it('有文字或有附件（或有引用）-> 可提交', () => {
    expect(canSubmitEdit({ text: '改一下', attachmentCount: 0, quoteCount: 0 })).toBe(true);
    expect(canSubmitEdit({ text: '', attachmentCount: 1, quoteCount: 0 })).toBe(true);
    expect(canSubmitEdit({ text: '', attachmentCount: 0, quoteCount: 1 })).toBe(true);
  });
});

describe('Q8 消息编辑：「同时重置文件」预检门', () => {
  it('默认预检通过且所有文件安全：可勾选', () => {
    const opt = workspaceRewindOption({ preflight: SAFE_PREFLIGHT });
    expect(opt.disabled).toBe(false);
    expect(opt.reason).toBe('');
  });

  it('supported=false：禁用并展示后端给的人话原因', () => {
    const opt = workspaceRewindOption({
      preflight: { supported: false, reason: '当前平台还没有安全回退机制', blocked: true, files: [] }
    });
    expect(opt.disabled).toBe(true);
    expect(opt.reason).toContain('当前平台还没有安全回退机制');
  });

  it('supported=false 但后端没给 reason：也有兜底原因', () => {
    const opt = workspaceRewindOption({ preflight: { supported: false, blocked: false, files: [] } });
    expect(opt.disabled).toBe(true);
    expect(opt.reason.length).toBeGreaterThan(0);
  });

  it('任一文件不安全：禁用并点名文件与原因', () => {
    const opt = workspaceRewindOption({
      preflight: {
        supported: true,
        blocked: true,
        reason: '存在无法安全回退的文件',
        files: [
          { path: 'src/a.ts', safe: true },
          { path: 'dist/out.js', safe: false, reason: '被外部进程修改' }
        ]
      }
    });
    expect(opt.disabled).toBe(true);
    expect(opt.reason).toContain('dist/out.js');
    expect(opt.reason).toContain('被外部进程修改');
  });

  it('预检加载中 / 失败 / 未返回：一律禁用并给原因', () => {
    expect(workspaceRewindOption({ preflight: null, loading: true }).disabled).toBe(true);
    expect(workspaceRewindOption({ preflight: null, loading: true }).reason).toContain('正在检查');
    const failed = workspaceRewindOption({ preflight: null, error: '预检接口超时' });
    expect(failed.disabled).toBe(true);
    expect(failed.reason).toContain('预检接口超时');
    const none = workspaceRewindOption({ preflight: null });
    expect(none.disabled).toBe(true);
    expect(none.reason.length).toBeGreaterThan(0);
  });
});

describe('Q8 消息编辑：提交回退只切掉目标及其之后', () => {
  const turns = [
    { id: 't1', question: '第一问' },
    { id: 't2', question: '第二问' },
    { id: 't3', question: '第三问' }
  ];

  it('目标为最后一条：保留之前全部，移除目标本身（随后重发新内容）', () => {
    const cut = cutTurnsForEdit(turns, 't3');
    expect(cut).not.toBeNull();
    expect(cut!.kept.map((t) => t.id)).toEqual(['t1', 't2']);
    expect(cut!.removed.map((t) => t.id)).toEqual(['t3']);
  });

  it('目标不在列表 / 不是最后一条时不给结果（只允许切最后一条）', () => {
    expect(cutTurnsForEdit(turns, 'nope')).toBeNull();
    expect(cutTurnsForEdit(turns, 't2')).toBeNull();
  });

  it('GLM54 P2-8 补跑轮不挡编辑：目标后只跟补跑轮时可切（连同补跑轮一起移除），补跑轮本身不可切', () => {
    const withResume = [
      { id: 't1' },
      { id: 'r1', confirmResume: true },
      { id: 'r2', confirmResume: true }
    ];
    const cut = cutTurnsForEdit(withResume, 't1');
    expect(cut).not.toBeNull();
    expect(cut!.kept).toEqual([]);
    expect(cut!.removed.map((t) => t.id)).toEqual(['t1', 'r1', 'r2']);
    expect(cutTurnsForEdit(withResume, 'r1')).toBeNull();
    // 后面已有新真实消息：旧消息仍不给切；切新消息时保留前面的补跑轮
    const later = [{ id: 't1' }, { id: 'r1', confirmResume: true }, { id: 't2' }];
    expect(cutTurnsForEdit(later, 't1')).toBeNull();
    expect(cutTurnsForEdit(later, 't2')!.kept.map((t) => t.id)).toEqual(['t1', 'r1']);
  });

  it('history 镜像从最后一条 user 消息起截断（旧回答不再随重跑上行）', () => {
    const history = [
      { role: 'user', content: '第一问' },
      { role: 'assistant', content: '第一答' },
      { role: 'user', content: '第二问' },
      { role: 'assistant', content: '第二答' }
    ];
    const cut = cutHistoryForEdit(history);
    expect(cut.kept.map((m) => m.content)).toEqual(['第一问', '第一答']);
    expect(cut.removed.map((m) => m.content)).toEqual(['第二问', '第二答']);
  });

  it('history 没有 user 消息时原样返回', () => {
    const history = [{ role: 'system', content: 'x' }];
    const cut = cutHistoryForEdit(history);
    expect(cut.kept).toEqual(history);
    expect(cut.removed).toEqual([]);
  });
});

describe('Q8 消息编辑：回合配置只在有记录时载入', () => {
  it('没有任何记录：全部返回 null（调用方保留输入框当前设置）', () => {
    expect(loadedConfigFields(null)).toEqual({
      modelConfigId: null,
      modelName: null,
      thinkTier: null,
      autoLevel: null,
      planEnabled: null
    });
    expect(loadedConfigFields(undefined)).toEqual({
      modelConfigId: null,
      modelName: null,
      thinkTier: null,
      autoLevel: null,
      planEnabled: null
    });
  });

  it('有记录的字段原样取出，空字符串 / 非法档位不采用', () => {
    const got = loadedConfigFields({
      modelConfigId: '12',
      modelName: 'deepseek-chat',
      thinkTier: 'deep',
      autoLevel: 'self',
      planEnabled: true
    });
    expect(got).toEqual({
      modelConfigId: '12',
      modelName: 'deepseek-chat',
      thinkTier: 'deep',
      autoLevel: 'self',
      planEnabled: true
    });
    expect(
      loadedConfigFields({
        modelConfigId: '  ',
        modelName: '   ',
        thinkTier: 'unknown',
        autoLevel: 'weird' as never,
        planEnabled: false
      })
    ).toEqual({ modelConfigId: null, modelName: null, thinkTier: null, autoLevel: null, planEnabled: false });
  });

  it('回合记录只有模型名时才载入（当前消息表唯一落库的配置列）；空 / 缺失返回 null', () => {
    expect(loadedConfigOfTurn({ model: 'deepseek-chat' })).toEqual({ modelName: 'deepseek-chat' });
    expect(loadedConfigOfTurn({ model: '  ' })).toBeNull();
    expect(loadedConfigOfTurn({ model: null })).toBeNull();
    expect(loadedConfigOfTurn({})).toBeNull();
  });
});

describe('Q8 消息编辑：错误提示人话化', () => {
  it('优先取后端 msg，其次 message，最后给兜底', () => {
    expect(editErrorMessage({ msg: '文件冲突' })).toBe('文件冲突');
    expect(editErrorMessage(new Error('接口失败'))).toBe('接口失败');
    expect(editErrorMessage(null)).toBe('提交失败，请稍后重试');
  });
});

describe('Q8 消息编辑：核对要编辑的是不是库里最后一条用户消息', () => {
  const MSGS = [
    { id: 'a1', role: 'user', content: '第一问' },
    { id: 'a2', role: 'assistant', content: '第一答' },
    { id: 'a3', role: 'user', content: '第二问' },
    { id: 'a4', role: 'assistant', content: '第二答' }
  ];

  it('回合带消息行 id：与库里最后一条用户消息同 id 才放行', () => {
    expect(matchEditTarget(MSGS, { msgId: 'a3', question: '第二问' })).toEqual({ ok: true, messageId: 'a3' });
    // 记录的 id 不是最后一条 = 别处又发了新消息（比如另一个标签页）→ 不给编辑
    expect(matchEditTarget(MSGS, { msgId: 'a1', question: '第一问' })).toEqual({
      ok: false,
      reason: '这段对话里有了新消息，请刷新后再编辑'
    });
  });

  it('回合没记消息行 id（本页刚发出没刷新）：按原文对，原文不同也不给提交', () => {
    expect(matchEditTarget(MSGS, { msgId: null, question: '第二问' })).toEqual({ ok: true, messageId: 'a3' });
    expect(matchEditTarget(MSGS, { msgId: undefined, question: '第二问 ' })).toEqual({ ok: true, messageId: 'a3' });
    expect(matchEditTarget(MSGS, { msgId: null, question: '别的话' })).toEqual({
      ok: false,
      reason: '这段对话里有了新消息，请刷新后再编辑'
    });
  });

  it('库里没有用户消息、或最后一条没有行 id：提示刷新', () => {
    expect(matchEditTarget([], { msgId: null, question: 'x' })).toEqual({ ok: false, reason: '没找到这条消息，请刷新页面后再编辑' });
    expect(matchEditTarget([{ id: undefined, role: 'user', content: 'x' }], { msgId: null, question: 'x' })).toEqual({
      ok: false,
      reason: '没找到这条消息，请刷新页面后再编辑'
    });
  });
});
