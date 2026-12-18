/**
 * Q20 数据保留说明页纯函数 + 接线守卫：
 * 保留期数字（消息 90 / 会话按最后活动 180 / 写操作审计 180 / 工作区 30）来自后端策略接口，
 * 缺失显示占位不伪造；页面必须有三态、非合规声明、导出我的数据 / 删除我的数据入口（二次确认 + 审计提示）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildRetentionPolicyView, formatRetentionDays } from './retentionView';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('数据保留策略展示口径', () => {
  it('数字格式：有效天数为「N 天」，缺失/非数字为 --', () => {
    expect(formatRetentionDays(90)).toBe('90 天');
    expect(formatRetentionDays(0)).toBe('--');
    expect(formatRetentionDays(null)).toBe('--');
    expect(formatRetentionDays(undefined)).toBe('--');
    expect(formatRetentionDays('abc')).toBe('--');
    expect(formatRetentionDays(Number.NaN)).toBe('--');
  });

  it('四类保留期从策略接口读取，并写清全体成员 / 7 天提醒 / 置顶不清理 / 非合规声明', () => {
    const view = buildRetentionPolicyView({
      messageRetentionDays: 90,
      sessionRetentionDays: 180,
      writeAuditRetentionDays: 180,
      workspaceRetentionDays: 30,
      remindBeforeDays: 7
    });
    expect(view.complete).toBe(true);
    expect(view.items.map((i) => i.label)).toEqual(['消息', '会话', '写操作审计', '工作区']);
    expect(view.items.map((i) => i.value)).toEqual(['90 天', '180 天', '180 天', '30 天']);
    expect(view.notes.join('｜')).toContain('全体成员');
    expect(view.notes.join('｜')).toContain('到期前 7 天在个人收件箱提醒一次');
    expect(view.notes.join('｜')).toContain('置顶会话不清理');
    expect(view.disclaimer).toContain('便于内部审计与追溯');
    expect(view.disclaimer).toContain('不构成合规认证');
  });

  it('兼容别名键；字段缺失显示 -- 且 complete=false（不伪造数字）', () => {
    const view = buildRetentionPolicyView({ messageDays: 90, sessionDays: 180, auditDays: 180, workspaceDays: 30, remindBeforeExpiryDays: 7 });
    expect(view.items.map((i) => i.value)).toEqual(['90 天', '180 天', '180 天', '30 天']);
    const empty = buildRetentionPolicyView({});
    expect(empty.complete).toBe(false);
    expect(empty.items.map((i) => i.value)).toEqual(['--', '--', '--', '--']);
    expect(buildRetentionPolicyView(null).complete).toBe(false);
  });
});

describe('数据保留说明页接线', () => {
  const page = read('./index.vue');
  const api = read('../../../../api/smartdock/assistant/retention.ts');

  it('策略走 GET /assistant/retention/policy；加载失败有人话错误与重试', () => {
    expect(api).toContain("url: '/assistant/retention/policy'");
    expect(page).toContain('getAssistantRetentionPolicy');
    expect(page).toContain('loading');
    expect(page).toContain('loadError');
    expect(page).toContain('保留说明暂时读不到');
    expect(page).toContain('重试');
  });

  it('写明非合规声明、全体成员生效、7 天个人收件箱提醒、置顶会话不清理', () => {
    const view = read('./retentionView.ts');
    expect(page).toContain('policyView.notes');
    expect(page).toContain('policyView.disclaimer');
    expect(page).toContain('不构成合规认证');
    expect(view).toContain('便于内部审计与追溯');
    expect(view).toContain('不构成合规认证');
    expect(view).toContain('对全体成员生效');
    expect(view).toContain('个人收件箱');
    expect(view).toContain('置顶会话不清理');
  });

  it('提供导出我的数据 / 删除我的数据入口；删除必须二次确认且提示留审计，失败显示错误', () => {
    expect(page).toContain('导出我的数据');
    expect(page).toContain('删除我的数据');
    expect(page).toContain('exportMyAssistantData');
    expect(page).toContain('deleteMyAssistantData');
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).toContain('记入审计');
    expect(page).toContain('catch');
    expect(page).toContain('删除我的数据失败');
    expect(api).toContain("url: '/assistant/retention/my-data/delete'");
    expect(api).toContain("download('/assistant/retention/my-data/export'");
  });

  it('空态：后端返回空策略也给说明骨架而非白屏', () => {
    expect(page).toContain('buildRetentionPolicyView');
    expect(page).toContain('policyView.items');
    expect(page).toContain('policyView');
  });
});
