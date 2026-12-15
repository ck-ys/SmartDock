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

describe('状态弹窗（Composer）的额度行', () => {
  it('读 billingEnabled === false', () => {
    expect(composer).toContain('billingEnabled?: boolean');
    expect(composer).toContain('billingClosed.value = d?.billingEnabled === false');
  });
  it('计费关闭时两种模式都改说「计费 已关闭」，排在两种模式分支之前', () => {
    expect(composer).toMatch(
      /<template v-if="billingClosed">\s*<span class="ctxrow" :title="BILLING_CLOSED_HINT">[\s\S]{0,160}计费[\s\S]{0,80}已关闭[\s\S]{0,200}用量照记，不扣费；回合、日预算、积分限额不生效，联网搜索每日限额仍生效[\s\S]{0,60}<\/template>\s*<template v-else-if="billingMode === 'credits'">/
    );
  });
  it('计费关闭分支不渲染额度行：creditLimit 的行只属于计费开着的分支', () => {
    // 按分支切片，而不是用「billingClosed 后 40 字内不许出现 creditLimit」这种窄正则：
    // 额度行放在关闭分支的任意位置都必须被抓到（2026-12-14 回修，审查 P2-4 第 6 条）。
    const start = composer.indexOf('<template v-if="billingClosed">');
    const end = composer.indexOf('<template v-else-if="billingMode === \'credits\'">');
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    expect(composer.slice(start, end)).not.toContain('creditLimit');
  });
  it('计费关着时脚注不再写「积分订阅 / 钱包按量」（卡片里已有一行说明）', () => {
    // Q8-B 在脚注前插入了「平均缓存命中率」（可缺省），分隔点跟着改成条件渲染
    expect(composer).toMatch(
      /<template v-if="!billingClosed">\s*(?:<span v-if="ctxCachePct !== null" class="fs">·<\/span>\s*)?<span v-if="billingMode === 'credits'">积分订阅<\/span>\s*<span v-else>钱包按量<\/span>\s*<\/template>/
    );
  });
  it('「展开全部 N 项」按实际行数算：计费关着时只多一条说明行', () => {
    expect(composer).toMatch(/if \(billingClosed\.value\) \{\s*n \+= 1;[^\n]*\n\s*\} else if \(billingMode\.value === 'credits'\) \{/);
  });
  it('计费开着时两种模式的原行一个不少（今日额度 / 我的今日 / 消费方式）', () => {
    expect(composer).toMatch(/<template v-else>\s*<span class="ctxrow" :title="`每人每天各有一份/);
    expect(composer).toContain('<span v-if="ctxDetailOpen" class="ctxrow" title="助手对话当前扣哪本账：钱包按量');
    expect(composer).toContain('<span class="ctx-tag tag-credit">积分订阅</span>');
  });
});

describe('状态弹窗悬停时不透底', () => {
  it('悬停变淡只落在环图标上，不再落在按钮自身（弹层是按钮的子节点，会跟着变透明）', () => {
    expect(composer).toMatch(/&:hover \.ringwrap \{\s*opacity: 0\.8;\s*\}/);
    expect(composer).not.toMatch(/\.ring-btn \{[\s\S]{0,600}?&:hover \{\s*opacity: 0\.8/);
  });
});
