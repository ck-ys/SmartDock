import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const ws = read('AssistantWorkspace.vue');
const drawer = read('AssistantDrawer.vue');

function fnBody(src: string, name: string): string {
  const asyncAt = src.indexOf(`async function ${name}(`);
  const syncAt = src.indexOf(`function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 函数还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  expect(end, `${name} 函数有结尾`).toBeGreaterThan(start);
  return src.slice(start, end);
}

/** B1 短期止血接线守卫（node 环境无 DOM，读源码钉住宿主入口） */
describe('B1 切会话/新建：生成中先确认，确认后停一次并回执', () => {
  it('两个宿主都接 createInterruptGuard：用 ElMessageBox.confirm 弹框、stop 只走守卫、toast 发回执', () => {
    for (const [name, src] of [
      ['AssistantWorkspace.vue', ws],
      ['AssistantDrawer.vue', drawer]
    ] as const) {
      expect(src, name).toMatch(/from ['"](?:@\/components\/Assistant\/|\.\/)assistantAbort['"]/);
      expect(src, name).toContain('createInterruptGuard({');
      expect(src, name).toMatch(/createInterruptGuard\(\{[\s\S]{0,900}confirm:\s*\(/);
      expect(src, name).toMatch(/createInterruptGuard\(\{[\s\S]{0,900}stop:\s*\(/);
      expect(src, name).toMatch(/createInterruptGuard\(\{[\s\S]{0,900}notify:\s*\(/);
    }
    expect(drawer).toContain("import { ElMessage, ElMessageBox } from 'element-plus';");
  });

  it('工作台：openConversation 先确认再进入加载，不再静默 stop(true)', () => {
    const fn = fnBody(ws, 'openConversation');
    expect(fn).toContain("await interruptGuard.proceed('switch', c.threadId)");
    expect(fn).not.toContain('stop(true)');
    expect(fn.indexOf('interruptGuard.proceed')).toBeLessThan(fn.indexOf('openingGuard.begin'));
  });

  it('工作台：onNewSession/moreNew 走确认守卫，确认后 newSession 不二次 stop', () => {
    const fn = fnBody(ws, 'onNewSession');
    expect(fn).toContain("await interruptGuard.proceed('new')");
    expect(fn).toContain('newSession({ skipStop: true })');
    expect(fn).not.toContain('stop(true)');
    const more = fnBody(ws, 'moreNew');
    expect(more).toContain('void onNewSession()');
  });

  it('抽屉：onFpOpen 先确认再加载，不再静默 stop(true)', () => {
    const fn = fnBody(drawer, 'onFpOpen');
    expect(fn).toContain("await interruptGuard.proceed('switch', c.threadId)");
    expect(fn).not.toContain('stop(true)');
    expect(fn.indexOf('interruptGuard.proceed')).toBeLessThan(fn.indexOf('openingGuard.begin'));
  });

  it('抽屉：新会话三个入口共用确认守卫，确认后 newSession 不二次 stop', () => {
    const guarded = fnBody(drawer, 'guardedNewSession');
    expect(guarded).toContain("await interruptGuard.proceed('new')");
    expect(guarded).toContain('newSession({ skipStop: true })');
    expect(fnBody(drawer, 'onFpNewSession')).toContain('guardedNewSession');
    expect(fnBody(drawer, 'startNewSession')).toContain('guardedNewSession');
    const key = fnBody(drawer, 'onKeydown');
    expect(key).toContain('guardedNewSession');
    expect(key).not.toContain('newSession();');
  });

  it('点击当前正在生成的同一个会话：两宿主仍保留提前返回，不进确认也不停流', () => {
    expect(fnBody(ws, 'openConversation')).toMatch(/state\.sending && state\.threadId === c\.threadId[\s\S]*?return;/);
    expect(fnBody(drawer, 'onFpOpen')).toMatch(/state\.sending && state\.threadId === c\.threadId[\s\S]*?return;/);
  });
});
