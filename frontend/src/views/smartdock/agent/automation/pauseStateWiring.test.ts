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
  it('模块目录没读到时不按「全关」判：现判函数从 moduleOpenOf 来，进页面顺手拉一次目录', () => {
    expect(page).toContain('moduleOpenOf(moduleStore)');
    expect(page).not.toMatch(/moduleStore\.isEnabled\(/);
    expect(page).toMatch(/onMounted\([\s\S]*?if \(!moduleStore\.loaded\) void moduleStore\.fetch\(\);/);
  });
});

/**
 * 能力中心的「自动化」节是同一批数据的第二个出口：自动化页说「已暂停 · X未开启」，
 * 这里还写「开着 · 下次 …」就是在骗人。钉住两处走同一套口径。
 */
describe('能力中心 · 自动化清单与自动化页同一口径', () => {
  const caps = readFileSync(resolve(__dirname, '../../assistant/caps/index.vue'), 'utf8');
  it('徽标与「下次」那一行都走 pauseState 里给能力中心备的两个函数', () => {
    expect(caps).toContain('capsBadgeOf(');
    expect(caps).toContain('capsNextOf(');
    expect(caps).toContain('moduleOpenOf(moduleStore)');
    // 提醒色要真的绑到那一行上（2026-12-14 活体抓到过：函数算了 warn，模板没绑，文字是灰的）
    expect(caps).toContain(':class="{ warn: capsNextOf(a, moduleOpen).warn }"');
  });
  it('不再自己按 enabled 拼「开着 · 下次」', () => {
    expect(caps).not.toContain("a.enabled === '1' ? '开着' : '停着'");
    expect(caps).not.toContain('`下次 ${a.nextRunAt}`');
  });
  it('进这一节时模块目录没读到就拉一次', () => {
    expect(caps).toMatch(/async function loadAutomation\(\)[\s\S]*?if \(!moduleStore\.loaded\) void moduleStore\.fetch\(\);/);
  });
});
