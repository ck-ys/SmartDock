import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const issue = vi.fn();
let currentToken = 'token-a';
vi.mock('@/api/smartdock/ai', () => ({
  issueAssistantFullAccessTicket: (...args: unknown[]) => issue(...args)
}));
vi.mock('@/utils/auth', () => ({
  getToken: () => currentToken
}));

import { ensureFullAccessTicket, clearFullAccessTicket } from './fullAccessTicket';

describe('完全访问风险确认回执（Q7 D3）', () => {
  beforeEach(() => {
    issue.mockReset();
    currentToken = 'token-a';
    clearFullAccessTicket();
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-16T10:00:00Z'));
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('首次申请回执并缓存；有效期足够时同一回执复用不重复打接口', async () => {
    issue.mockResolvedValue({ code: 200, data: { ticket: 'tk-1', expiresAt: Date.now() + 1_800_000, ttlSeconds: 1800 } });
    expect(await ensureFullAccessTicket()).toBe('tk-1');
    expect(await ensureFullAccessTicket()).toBe('tk-1');
    expect(issue).toHaveBeenCalledTimes(1);
  });

  it('剩余不足 30 秒时自动换新回执', async () => {
    const now = Date.now();
    issue
      .mockResolvedValueOnce({ data: { ticket: 'tk-old', expiresAt: now + 40_000 } })
      .mockResolvedValueOnce({ data: { ticket: 'tk-new', expiresAt: now + 2_000_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-old');
    vi.setSystemTime(now + 11_000);
    expect(await ensureFullAccessTicket()).toBe('tk-new');
    expect(issue).toHaveBeenCalledTimes(2);
  });

  it('接口失败或空回执 fail-closed 返回空串且清掉已有旧缓存', async () => {
    const now = Date.now();
    issue.mockResolvedValueOnce({ data: { ticket: 'tk-old', expiresAt: now + 1_800_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-old');
    issue.mockRejectedValueOnce(new Error('network'));
    expect(await ensureFullAccessTicket(true)).toBe('');
    issue.mockResolvedValueOnce({ data: { ticket: 'tk-after-fail', expiresAt: now + 1_800_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-after-fail');

    issue.mockResolvedValueOnce({ data: { ticket: '   ' } });
    expect(await ensureFullAccessTicket(true)).toBe('');
    issue.mockResolvedValueOnce({ data: { ticket: 'tk-after-blank', expiresAt: now + 1_800_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-after-blank');
    expect(issue).toHaveBeenCalledTimes(5);
  });

  it('切换登录会话后不复用上一账号的回执缓存', async () => {
    const now = Date.now();
    issue
      .mockResolvedValueOnce({ data: { ticket: 'tk-a', expiresAt: now + 1_800_000 } })
      .mockResolvedValueOnce({ data: { ticket: 'tk-b', expiresAt: now + 1_800_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-a');
    expect(await ensureFullAccessTicket()).toBe('tk-a');
    currentToken = 'token-b';
    expect(await ensureFullAccessTicket()).toBe('tk-b');
    expect(issue).toHaveBeenCalledTimes(2);
  });

  it('未登录（空 token）不申请回执；等待期间切换登录账号的旧响应不写缓存', async () => {
    currentToken = '';
    expect(await ensureFullAccessTicket(true)).toBe('');
    expect(issue).not.toHaveBeenCalled();

    currentToken = 'token-a';
    let resolveIssue!: (v: unknown) => void;
    issue.mockReturnValueOnce(new Promise((resolve) => { resolveIssue = resolve; }));
    const pending = ensureFullAccessTicket(true);
    currentToken = 'token-b';
    resolveIssue({ data: { ticket: 'tk-stale-a', expiresAt: Date.now() + 1_800_000 } });
    expect(await pending).toBe('');

    issue.mockResolvedValueOnce({ data: { ticket: 'tk-fresh-b', expiresAt: Date.now() + 1_800_000 } });
    expect(await ensureFullAccessTicket()).toBe('tk-fresh-b');
    expect(issue).toHaveBeenCalledTimes(2);
  });

  it('接线守卫：退出登录清理回执缓存', () => {
    const userStore = fs.readFileSync(
      path.resolve(__dirname, '../../store/modules/user.ts'), 'utf8');
    expect(userStore).toMatch(/import \{ clearFullAccessTicket \}/);
    expect(userStore).toMatch(/clearSession[\s\S]*clearFullAccessTicket\(\)[\s\S]*removeToken\(\)/);
  });

  it('接线守卫：主发送与确认补跑都注入 fullAccessTicket，确认弹层先要回执再切档', () => {
    const root = path.resolve(__dirname);
    const hook = fs.readFileSync(path.join(root, 'useAssistant.ts'), 'utf8');
    const composer = fs.readFileSync(path.join(root, 'Composer.vue'), 'utf8');
    expect(hook).toMatch(/fullAccessTicket\s*\?\s*\{ fullAccessTicket \}/);
    expect(hook).toMatch(/resumeTicket\s*\?\s*\{ fullAccessTicket: resumeTicket \}/);
    expect(composer).toMatch(/ensureFullAccessTicket\(\)[\s\S]*applyAuto\(i\)/);
    expect(composer).toMatch(/<button[^>]*confirmFull[^>]*>[\s\S]*confirmingFull/);
  });
});
