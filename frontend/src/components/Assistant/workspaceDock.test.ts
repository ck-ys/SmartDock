import { describe, expect, it } from 'vitest';
import { buildDockState } from './workspaceDock';

const copy = {
  rate: { text: '请求太频繁，被限流了', action: 'wait' as const },
  quota: { text: '这个模型的余额或配额用完了', action: 'quota' as const },
  auth: { text: '模型的钥匙无效或已过期', action: 'admin' as const },
  empty: { text: '服务商返回了空回答（这次没有正文）', action: 'retry' as const }
};

describe('Q7-B dock 横幅状态派生', () => {
  it('限流 429：等待态 + 倒计时 + 重试动作', () => {
    const d = buildDockState(
      { id: 't1', question: '再问', phase: 'error', rateLimited: true, retryAfterAt: 123, errorMsg: '请求太频繁' },
      copy
    );
    expect(d).toMatchObject({ kind: 'rate', isRate: true, retryAfterAt: 123, text: '请求太频繁，被限流了' });
    expect(d?.actions.map((a) => a.key)).toEqual(['retry']);
  });

  it('非限流 429（每日额度/管理员暂停）不冒充限流、不倒计时', () => {
    const d = buildDockState(
      { id: 't2', question: '再问', phase: 'error', errorMsg: '今日对话额度已用完（每人每日 20 回合），明日 0 点自动恢复' },
      copy
    );
    expect(d).toMatchObject({ kind: 'error', isRate: false, text: '今日对话额度已用完（每人每日 20 回合），明日 0 点自动恢复' });
    expect(d?.retryAfterAt).toBeUndefined();
    expect(d?.actions.map((a) => a.key)).toEqual(['retry']);
  });

  it('done 空回答 + issueCode=rate：按限流文案出横幅（无倒计时不给重试）', () => {
    const d = buildDockState({ id: 't3', question: '再问', phase: 'done', issueCode: 'rate', bufText: '', answerHtml: '', toolCalls: 0 }, copy);
    expect(d).toMatchObject({ kind: 'rate', isRate: true, text: '请求太频繁，被限流了' });
    expect(d?.actions).toEqual([]);
  });

  it('空回答 quota 可重问；auth 不给重试', () => {
    const quota = buildDockState({ id: 't4', question: '再问', phase: 'done', issueCode: 'quota', toolCalls: 0 }, copy);
    expect(quota?.actions.map((a) => a.key)).toEqual(['retry']);
    expect(quota?.text).toContain('余额或配额');
    const auth = buildDockState({ id: 't5', question: '再问', phase: 'done', issueCode: 'auth', toolCalls: 0 }, copy);
    expect(auth?.actions).toEqual([]);
    expect(auth?.text).toContain('联系管理员');
  });

  it('停止轮给继续说完；挂起中断给恢复确认 + 新建会话', () => {
    const stopped = buildDockState({ id: 't6', question: '问题', phase: 'stopped' }, copy);
    expect(stopped?.kind).toBe('stopped');
    expect(stopped?.actions.map((a) => a.key)).toEqual(['resume']);
    const interrupt = buildDockState(
      { id: 't7', question: '问题', phase: 'error', errorMsg: '上一次的确认已失效，再发一遍就好', errorCode: 'AGUI_INTERRUPT_CONTRACT_ERROR' },
      copy
    );
    expect(interrupt?.kind).toBe('interrupt');
    expect(interrupt?.actions.map((a) => a.key)).toEqual(['recover', 'new-session']);
  });

  it('正常完成轮与等待确认轮不弹横幅', () => {
    expect(buildDockState({ id: 't8', phase: 'done', bufText: '回答' }, copy)).toBeNull();
    expect(buildDockState({ id: 't9', phase: 'waiting' }, copy)).toBeNull();
  });
});
