/**
 * @vitest-environment jsdom
 */
import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { MEMORY_CHANGED_EVENT, broadcastMemoryChanged, subscribeMemoryChanged } from './memoryChangedSync';

const here = __dirname;
const memorySrc = fs.readFileSync(path.join(here, 'index.vue'), 'utf8');
const settingsSrc = fs.readFileSync(path.join(here, '../../agent/settings.vue'), 'utf8');

function sliceBody(src: string, start: string, end: string): string {
  const a = src.indexOf(start);
  const b = src.indexOf(end, a + start.length);
  if (a < 0 || b < 0) throw new Error(`sliceBody miss: ${start} -> ${end} (a=${a}, b=${b})`);
  return src.slice(a, b);
}

describe('记忆数据变更广播（2026-12-21）：记忆页里改完 → 设置页上方「长期记忆」概览条跟着刷新', () => {
  it('广播 / 订阅 / 退订：一边广播另一方收到，退订后不再收到', () => {
    const bus = new EventTarget();
    let hits = 0;
    const off = subscribeMemoryChanged(() => { hits += 1; }, bus);
    broadcastMemoryChanged(bus);
    broadcastMemoryChanged(bus);
    expect(hits).toBe(2);
    off();
    broadcastMemoryChanged(bus);
    expect(hits).toBe(2);
  });

  it('事件名固定，不夹带数据（只是「变了，自己去拉」）', () => {
    expect(MEMORY_CHANGED_EVENT).toBe('assistant:memory-changed');
    const bus = new EventTarget();
    let got: Event | null = null;
    const off = subscribeMemoryChanged(() => {}, bus);
    bus.addEventListener(MEMORY_CHANGED_EVENT, (e) => { got = e; });
    broadcastMemoryChanged(bus);
    expect(got).toBeInstanceOf(CustomEvent);
    off();
  });

  it('记忆页五个成功出口都会广播：编辑保存 / 删除 / 撤销自动记下 / 清空全部 / 整理应用·丢弃·还原', () => {
    const bodies: Array<[string, string, string]> = [
      ['saveEdit', 'async function saveEdit()', 'async function onRemove('],
      ['onRemove', 'async function onRemove(', 'async function onRevokeAuto('],
      ['onRevokeAuto', 'async function onRevokeAuto(', 'async function onExport('],
      ['onClearAll', 'async function onClearAll(', 'function goChat('],
      ['refreshAfterConsolidation', 'async function refreshAfterConsolidation(', 'onMounted(load);'],
    ];
    for (const [name, start, end] of bodies) {
      const body = sliceBody(memorySrc, start, end);
      expect(body, `${name} 成功后应广播一次记忆变更`).toContain('broadcastMemoryChanged()');
    }
  });

  it('设置页订阅变更并重新拉概览，离开页面退订', () => {
    expect(settingsSrc).toMatch(/const offMemChangedSync = subscribeMemoryChanged\(\(\) => \{[\s\S]*?loadMemoryPanel\(\)/);
    expect(settingsSrc).toMatch(/onBeforeUnmount\(\(\) => \{[\s\S]*?offMemChangedSync\(\)/);
    // 原有内嵌写法不变（既有守卫 memoryCardWiring / settingsShellWiring 钉住）
    expect(settingsSrc).toContain('<MemoryPage />');
  });
});
