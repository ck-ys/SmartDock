/**
 * 「演示环境」提示条 + 退出演示（旧板 Q7-1 + 简化板 v2.0 Q5-1，2026-12-25 回执；第二批 Q8-1，2027-01-01）。
 *
 * 底线：① 只在演示账号登录时出现；② 细条高 36px 不变，单行保留「演示环境」「每天 04:00 复原」
 * 「演示规则」「退出演示」；③ 点退出先弹确认框，确认后 userStore.logout() 并跳回 /login；
 * ④ 手机档 ≤600px 也保留复原时间，只收掉分隔点，规则与退出仍各自可点。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { DEMO_NOTICE_HEIGHT_PX, DEMO_NOTICE_TEXT, DEMO_RESET_TIME, DEMO_RULES, shouldShowDemoNotice } from './demoNotice';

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

describe('文案与尺寸（Q8-1）', () => {
  it('细条 36px；中间那句话是「每天 04:00 复原」', () => {
    expect(DEMO_NOTICE_HEIGHT_PX).toBe(36);
    expect(DEMO_NOTICE_TEXT).toBe('每天 04:00 复原');
  });
  it('时间取自现行演示规则：细条与规则浮层共用同一个 04:00，原规则内容保留', () => {
    expect(DEMO_RESET_TIME).toBe('04:00');
    expect(DEMO_NOTICE_TEXT).toContain(DEMO_RESET_TIME);
    expect(DEMO_RULES.map((r) => r.lead)).toEqual(['可以体验', '不开放', '数据会复原']);
    expect(DEMO_RULES[0].text).toBe('对话、建任务、试用专家团，查看画像与分析。');
    expect(DEMO_RULES[1].text).toBe('系统管理（用户、角色、模型钥匙、额度、模块开关）。');
    expect(DEMO_RULES[2].text).toContain(`每天 ${DEMO_RESET_TIME} 自动还原`);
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
  it('细条上有「演示环境」「每天 04:00 复原」「演示规则」与右端「退出演示」', () => {
    expect(notice).toContain('<i class="demo-notice__dot" aria-hidden="true"></i>演示环境');
    expect(notice).toContain(':title="DEMO_NOTICE_TEXT">{{ DEMO_NOTICE_TEXT }}');
    expect(notice).toContain('>演示规则</button>');
    expect(notice).not.toContain('查看演示规则');
    expect(notice).toContain('role="status"');
    expect(notice).toContain('data-demo-notice');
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
  it('保持 36px 单行：不折行，时间文案不靠隐藏来腾位置', () => {
    expect(notice).toMatch(/\.demo-notice\s*\{[\s\S]*?height:\s*36px;/);
    expect(notice).toMatch(/\.demo-notice__tx\s*\{[\s\S]*?white-space:\s*nowrap;/);
    expect(notice).toMatch(/\.demo-notice__link\s*\{[\s\S]*?white-space:\s*nowrap;/);
    expect(notice).toMatch(/\.demo-notice__link\s*\{[\s\S]*?text-decoration:\s*underline;/);
  });
  it('手机档 ≤600px 保留复原时间，只收掉分隔点，规则和退出仍各自可点', () => {
    const start = notice.indexOf('@media (max-width: 600px)');
    expect(start).toBeGreaterThan(-1);
    const mobileBlock = notice.slice(start, notice.indexOf('<style lang="scss">', start));
    expect(mobileBlock).toMatch(/\.demo-notice__sep\s*\{\s*display:\s*none;/);
    expect(mobileBlock).not.toMatch(/\.demo-notice__tx[^{}]*\{[^}]*display:\s*none/);
    expect(mobileBlock).not.toMatch(/\.demo-notice__tx\s*,\s*\.demo-notice__sep\s*\{\s*display:\s*none;/);
    expect(mobileBlock).toMatch(/font-size:\s*12px;/);
    expect(mobileBlock).toMatch(/\.demo-notice__link\s*\{[^}]*\}/);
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
