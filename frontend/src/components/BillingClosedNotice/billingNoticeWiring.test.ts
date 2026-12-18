/**
 * 接线守卫（平台转向 §3.4.5）：「计费已关闭」要在首屏、设置页、用量页三处明示，
 * 状态弹窗的标签也要跟上——纯函数写好了不等于页面挂了它。
 * 读源码钉住四处挂载点 + 类型里有后端的 billingEnabled（此前类型里就没有，等于零消费）。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const notice = read('index.vue');
const agentPage = read('../../views/smartdock/agent/index.vue');
const settingsPage = read('../../views/smartdock/agent/settings.vue');
const usagePage = read('../../views/smartdock/ai-usage/index.vue');
const composer = read('../Assistant/Composer.vue');
const api = read('../../api/smartdock/assistant/index.ts');

describe('「计费已关闭」提示的挂载点', () => {
  it('助手状态类型里有后端下发的 billingEnabled', () => {
    expect(api).toMatch(/billingEnabled\?: boolean/);
  });
  it('首屏：工作台顶栏下挂了提示条，会话区高度按提示条条数扣', () => {
    expect(agentPage).toContain('<BillingClosedNotice />');
    expect(agentPage).toContain("import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue'");
    expect(agentPage).toContain('var(--notice-h, 0px)');
  });
  it('设置页：顶栏与正文之间挂了提示条', () => {
    expect(settingsPage).toContain('<BillingClosedNotice />');
    expect(settingsPage).toContain("import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue'");
  });
  it('用量页：页头下面挂了提示条', () => {
    expect(usagePage).toContain('<BillingClosedNotice />');
    expect(usagePage).toContain("import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue'");
  });
  it('模块目录里没有 billing 键时不显示（旧后端不能误报「计费已关闭」）', () => {
    expect(notice).toContain('moduleKeys: moduleStore.modules.map');
    expect(agentPage).toContain('moduleKeys: moduleStore.modules.map');
  });
  it('「去开启」先判工作台权限：进不了工作台的人只给文字，不给走不到的链接', () => {
    expect(notice).toContain("checkPermi(['agentws:workspace:use'])");
    expect(notice).toContain('canEnterWorkspace: canEnterWorkspace.value');
  });
});

describe('状态弹窗（Composer）的额度行（Q4-1 新结构）', () => {
  it('读 billingEnabled === false', () => {
    expect(composer).toContain('billingEnabled?: boolean');
    expect(composer).toContain('billingClosed.value = d?.billingEnabled === false');
  });
  it('计费关闭时只显示「计费 已关闭」，排在两种模式分支之前，且两处文案统一引用 BILLING_CLOSED_TEXT', () => {
    expect(composer).toContain("import { BILLING_CLOSED_HINT, BILLING_CLOSED_TEXT } from '@/components/BillingClosedNotice/billingNotice'");
    expect(composer).toMatch(
      /<template v-if="billingClosed">\s*<span class="ctxsec-hd"><b>计费<\/b><span class="ctx-tag tag-closed">已关闭<\/span><\/span>[\s\S]{0,260}\{\{ BILLING_CLOSED_TEXT \}\}[\s\S]{0,40}<\/template>\s*<template v-else-if="billingMode === 'credits'">/
    );
    expect(composer).toMatch(/<template v-if="billingClosed">[\s\S]{0,520}\{\{ BILLING_CLOSED_TEXT \}\}/);
    expect(composer).not.toContain('用量照记，不扣费；回合、日预算、积分限额不生效，联网搜索每日限额仍生效');
  });
  it('计费关闭提示条本身渲染 BILLING_CLOSED_TEXT / BILLING_CLOSED_HINT', () => {
    expect(notice).toContain('{{ BILLING_CLOSED_TEXT }}');
    expect(notice).toContain(':title="BILLING_CLOSED_HINT"');
  });
  it('计费关闭分支不渲染额度行：creditLimit 的行只属于计费开着的分支', () => {
    const start = composer.indexOf('<template v-if="billingClosed">');
    const end = composer.indexOf("<template v-else-if=\"billingMode === 'credits'\">");
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    expect(composer.slice(start, end)).not.toContain('creditLimit');
  });
  it('Q4 工作台分支去掉了展开全部与底部重复脚注；旧页分支保留旧结构', () => {
    const newStart = composer.indexOf('<template v-if="props.agentWorkspace">');
    const m = composer.slice(newStart).match(/<template v-else>\r?\n\s*<span class="ctx-top">/);
    expect(newStart).toBeGreaterThan(-1);
    expect(m?.index ?? -1).toBeGreaterThan(-1);
    const oldStart = newStart + (m?.index ?? 0);
    const newBranch = composer.slice(newStart, oldStart);
    const oldBranch = composer.slice(oldStart);
    expect(newBranch).not.toContain('ctxDetailOpen');
    expect(newBranch).not.toContain('展开全部');
    expect(newBranch).not.toContain('class="ctxfoot"');
    expect(oldBranch).toContain('ctxDetailOpen');
    expect(oldBranch).toContain('展开全部');
    expect(oldBranch).toContain('class="ctxfoot"');
  });
  it('计费开着时两种模式都有独立段标题：今日积分（积分订阅）/ 今日额度（钱包按量）', () => {
    expect(composer).toContain('<b>今日积分</b><span class="ctx-tag tag-credit">积分订阅</span>');
    expect(composer).toContain('<b>今日额度</b><span class="ctx-tag tag-wallet">钱包按量</span>');
    expect(composer).toContain('<span class="cl">个人今日</span>');
    expect(composer).toContain('creditUsedToday == null');
  });
});

describe('状态弹窗悬停时不透底', () => {
  it('悬停变淡只落在环图标上，不再落在按钮自身（弹层是按钮的子节点，会跟着变透明）', () => {
    expect(composer).toMatch(/&:hover \.ringwrap \{\s*opacity: 0\.8;\s*\}/);
    expect(composer).not.toMatch(/\.ring-btn \{[\s\S]{0,600}?&:hover \{\s*opacity: 0\.8/);
  });
});
