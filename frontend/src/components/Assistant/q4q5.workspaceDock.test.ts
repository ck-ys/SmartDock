import { describe, expect, it } from 'vitest';
import { buildDockState } from './workspaceDock';

const copy = {
  quota_daily: { text: '这个模型今天的免费次数已用完，明天恢复', action: 'quotaDaily' as const },
  quota: { text: '这个模型的余额或配额用完了', action: 'quota' as const },
  rate: { text: '请求太频繁，被限流了', action: 'wait' as const },
  auth: { text: '模型的钥匙无效或已过期', action: 'admin' as const }
};

describe('Q4 quota_daily 不渲染底部 dock 横幅（只出消息流卡片）', () => {
  it('error 轮带 issueCode=quota_daily 返回 null', () => {
    expect(
      buildDockState(
        { id: 't1', question: 'q', phase: 'error', issueCode: 'quota_daily', errorMsg: '今天的免费额度已用完' },
        copy
      )
    ).toBeNull();
  });

  it('done 空回答带 issueCode=quota_daily 返回 null', () => {
    expect(
      buildDockState(
        { id: 't2', question: 'q', phase: 'done', issueCode: 'quota_daily', bufText: '', answerHtml: '', toolCalls: 0 },
        copy
      )
    ).toBeNull();
  });

  it('知识库阻断（BLOCKED）由红卡独立提示，底部 dock 返回 null（避免与卡片自相矛盾）', () => {
    expect(
      buildDockState(
        { id: 't6', question: 'q', phase: 'error', knowledgeStatus: 'BLOCKED', errorMsg: '知识库不可用' },
        copy
      )
    ).toBeNull();
    expect(
      buildDockState(
        { id: 't7', question: 'q', phase: 'done', knowledgeStatus: 'BLOCKED', bufText: '', answerHtml: '', toolCalls: 0 },
        copy
      )
    ).toBeNull();
  });

  it('普通 429 仍走 rate dock；旧 quota/auth 空回答 dock 行为不变', () => {
    const rate = buildDockState(
      { id: 't3', question: 'q', phase: 'error', rateLimited: true, retryAfterAt: 123, errorMsg: '请求太频繁' },
      copy
    );
    expect(rate).toMatchObject({ kind: 'rate', isRate: true, retryAfterAt: 123 });
    expect(rate?.actions.map((a) => a.key)).toEqual(['retry']);

    const quota = buildDockState(
      { id: 't4', question: 'q', phase: 'done', issueCode: 'quota', bufText: '', answerHtml: '', toolCalls: 0 },
      copy
    );
    expect(quota?.kind).toBe('empty');
    expect(quota?.text).toContain('余额或配额');
    expect(quota?.actions.map((a) => a.key)).toEqual(['retry']);

    const auth = buildDockState(
      { id: 't5', question: 'q', phase: 'done', issueCode: 'auth', bufText: '', answerHtml: '', toolCalls: 0 },
      copy
    );
    expect(auth?.text).toContain('联系管理员');
    expect(auth?.actions).toEqual([]);
  });
});
