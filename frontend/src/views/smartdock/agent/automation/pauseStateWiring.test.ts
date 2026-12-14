/**
 * 接线守卫（平台转向 STEP 3）：纯函数 pauseState 写好了不等于页面在用——
 * 2026-12-14 之前后端就一直在下发 pausedByModule，前端类型里都没有它。
 * 这里读页面源码，钉住「卡片的下次行 / 立即运行 / 筛选 / 模块开关重读」四条线确实接上了。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const api = readFileSync(resolve(__dirname, '../../../../api/smartdock/assistant/automation.ts'), 'utf8');

describe('自动化页 · 因模块关闭暂停的接线', () => {
  it('类型里有后端的两个字段', () => {
    expect(api).toMatch(/usedModules\?: string\[\]/);
    expect(api).toMatch(/pausedByModule\?: string \| null/);
  });
  it('卡片「下次」那一行走 scheduleLine，不再直接写死 nextRunAt', () => {
    expect(page).toContain('scheduleLine(');
    expect(page).not.toContain('下次 {{ row.nextRunAt }}');
  });
  it('「立即运行」走 canRunNow 闸', () => {
    expect(page).toContain('canRunNow(');
    expect(page).toContain(':disabled="runningId === row.id || !runGate(row).ok"');
  });
  it('筛选与徽标走 pauseState 的口径', () => {
    expect(page).toContain('matchesAutomationFilter(');
    expect(page).toContain('badgeStateOf(');
  });
  it('模块开关后重读，并登记了作用域销毁自动取消的监听', () => {
    expect(page).toContain("useOnModuleChange(() => {");
    expect(page).toContain('void load(true);');
  });
});
