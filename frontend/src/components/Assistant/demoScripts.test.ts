import { describe, expect, it } from 'vitest';
// 剧本定义在组件内部（<script setup> 不能导出），这里按源码文本守：步骤文本会被原样发给模型
import source from './HeroWelcome.vue?raw';

/**
 * 演示剧本里每一幕的步骤字面量（单引号串和模板串都算——模板串里带占位符替换的也是要发出去的步骤）。
 */
function stepLiterals(src: string): string[][] {
  // 整词匹配：数组改了名就取不到，交给下面的「取不到即失败」兜住（不做前缀匹配）
  const open = /const DEMO_SCRIPTS\b/.exec(src);
  if (!open) return [];
  const end = src.indexOf('\n];', open.index);
  const body = src.slice(open.index, end < 0 ? undefined : end);
  return [...body.matchAll(/steps:\s*\[([\s\S]*?)\]/g)].map((m) => [...m[1].matchAll(/'((?:[^'\\]|\\.)*)'|`([^`]*)`/g)].map((x) => x[1] ?? x[2]));
}

describe('演示剧本步骤不带给人看的括注（12-02 G9-6 同类：括注会原样发给模型）', () => {
  it('先把每一幕的步骤都取出来——取不到就是守卫失效，不许静默通过', () => {
    const acts = stepLiterals(source);
    // 现有 12 幕、每幕 2 步起；以后只增不减
    expect(acts.length).toBeGreaterThanOrEqual(12);
    const steps = acts.flat();
    expect(steps.length).toBeGreaterThanOrEqual(24);
    expect(steps.filter((s) => s.includes('TASK_SLOT')).length).toBeGreaterThanOrEqual(1); // 模板串那一步也取到了
    expect(acts.every((s) => s.length >= 2 && s.every(Boolean))).toBe(true);
  });

  it('每一步都不含全角括号', () => {
    const bad = stepLiterals(source).flat().filter((s) => /[（）]/.test(s));
    expect(bad).toEqual([]);
  });
});
