/**
 * 「演示环境」提示条 + 退出演示（旧板 Q7-1 + 简化板 v2.0 Q5-1，2026-12-25 回执）。
 *
 * 底线：① 只在演示账号登录时出现；② 细条高 36px 不变，右端多一颗「退出演示」；
 * ③ 点退出先弹确认框，确认后 userStore.logout() 并跳回 /login；④ 手机档 ≤600px 隐藏中间那句。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { DEMO_NOTICE_HEIGHT_PX, DEMO_NOTICE_TEXT, DEMO_RULES, shouldShowDemoNotice } from './demoNotice';

describe('shouldShowDemoNotice · 只认后端下发的 true', () => {
  it('演示账号 → 显示；其余 → 不显示', () => {
    expect(shouldShowDemoNotice({ demoAccount: true })).toBe(true);
    expect(shouldShowDemoNotice({ demoAccount: false })).toBe(false);
    expect(shouldShowDemoNotice({})).toBe(false);
    expect(shouldShowDemoNotice(undefined)).toBe(false);
    expect(shouldShowDemoNotice(null)).toBe(false);
    expect(shouldShowDemoNotice({ demoAccount: 'true' } as never)).toBe(false);
  });
});

describe('文案与尺寸', () => {
  it('细条 36px；那句话是「数据每天 04:00 自动复原」', () => {
    expect(DEMO_NOTICE_HEIGHT_PX).toBe(36);
    expect(DEMO_NOTICE_TEXT).toBe('数据每天 04:00 自动复原');
  });
  it('演示规则三行保留 04:00 还原说明', () => {
    expect(DEMO_RULES.map((r) => r.lead)).toEqual(['可以体验', '不开放', '数据会复原']);
    expect(DEMO_RULES[2].text).toContain('每天 04:00 自动还原');
  });
});

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const notice = read('index.vue');
const agentPage = read('../../views/smartdock/agent/index.vue');
const settingsPage = read('../../views/smartdock/agent/settings.vue');
const appMain = read('../../layout/components/AppMain.vue');

describe('组件自身', () => {
  it('显隐走 shouldShowDemoNotice（与工作台扣高度是同一个判断）', () => {
    expect(notice).toContain('v-if="visible"');
    expect(notice).toContain('shouldShowDemoNotice(userStore)');
  });
  it('细条上有「演示环境」「查看演示规则 →」与右端「退出演示」', () => {
    expect(notice).toContain('<i class="demo-notice__dot" aria-hidden="true"></i>演示环境');
    expect(notice).toContain('查看演示规则 →');
    expect(notice).toContain('role="status"');
    expect(notice).toContain('data-demo-notice');
    expect(notice).toContain(':title="DEMO_NOTICE_TEXT"');
    expect(notice).toContain('v-for="rule in DEMO_RULES"');
    expect(notice).toContain('class="demo-notice__exit"');
    expect(notice).toContain('@click="handleExitDemo"');
    expect(notice.indexOf('class="demo-notice__exit"')).toBeGreaterThan(notice.indexOf('</el-popover>'));
  });
  it('退出先弹确认框 → userStore.logout() → router.replace(/login)', () => {
    expect(notice).toContain('ElMessageBox.confirm(');
    expect(notice).toContain('await userStore.logout()');
    expect(notice).toContain("await router.replace('/login')");
    expect(notice.indexOf('ElMessageBox.confirm(')).toBeLessThan(notice.indexOf('await userStore.logout()'));
  });
  it('手机档 ≤600px 隐藏中间文案与分隔点，保住退出按钮不重叠', () => {
    expect(notice).toMatch(/@media \(max-width: 600px\)[\s\S]*?\.demo-notice__tx,\s*\.demo-notice__sep\s*\{\s*display: none;/);
  });
});

describe('三处挂载点保持不动', () => {
  it('工作台、设置页、后台内容区都挂了 DemoNotice', () => {
    expect(agentPage).toContain('<DemoNotice />');
    expect(agentPage).toContain('demoNotice: shouldShowDemoNotice(userStore)');
    expect(settingsPage.indexOf('<DemoNotice />')).toBeGreaterThan(settingsPage.indexOf('</header>'));
    expect(appMain).toContain('<DemoNotice />');
  });
});
