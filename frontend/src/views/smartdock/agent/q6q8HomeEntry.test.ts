/**
 * Q6-1（D20/D23/D24）+ Q8（首页两个快捷动作点击区）接线守卫。
 * 读源码钉住：全部技能一步直达技能清单、成员首页按数量排布与文案、两个快捷动作点击区高度。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q6-1 D20/D23/D24 入口与成员首页文案', () => {
  const agent = read('index.vue');
  const home = read('../../index.vue');
  const guide = read('startGuide.ts');

  it('工作台「全部技能」一步直达可搜索技能清单，不再先去能力中心概览', () => {
    expect(agent).toContain('@click="go(\'/agent/settings?s=skills\')"');
    expect(agent).not.toContain('@click="go(\'/agent/caps\')"');
    expect(agent).toContain('全部技能 →');
  });

  it('成员首页去掉固定数字，卡片按可见数量挂 class，用量卡文案对齐用量页', () => {
    expect(home).toContain('<h2>从这里开始<span>现在就能做</span></h2>');
    expect(home).not.toContain('三件事，现在就能做');
    expect(home).toContain('class="ov-member-start__grid" :class="\'is-\' + memberCards.length"');
    expect(home).toContain('&.is-2');
    expect(home).toContain('&.is-1');
    expect(guide).toContain("'查今天的用量和本月估算成本，只看自己的。'");
    expect(guide).not.toContain('积分');
  });
});

describe('Q8 首页两个快捷动作点击区', () => {
  const agent = read('index.vue');
  const style = agent.slice(agent.indexOf('<style'));

  it('桌面至少 32、手机至少 36 像素高，字号 12px 与图标 12 不变', () => {
    expect(style).toMatch(/\.ag-cards-shuffle\s*\{[^}]*min-height:\s*32px;/);
    expect(style).toMatch(/\.ag-chips-more\s*\{[^}]*min-height:\s*32px;/);
    expect(style).toMatch(/@media \(max-width: 992px\)\s*\{[\s\S]*?\.ag-cards-shuffle,\s*\.ag-chips-more\s*\{\s*min-height:\s*36px;/);
    expect(style).toMatch(/\.ag-cards-shuffle\s*\{[^}]*font-size:\s*12px;/);
    expect(style).toMatch(/\.ag-chips-more\s*\{[^}]*font-size:\s*12px;/);
    expect(agent).toContain('<IconSpan name="refresh" :size="12" /> 换一批');
    expect(agent).toContain('全部技能 →');
  });

  it('两个动作用 inline-flex 垂直居中，点击区覆盖整块高度', () => {
    expect(style).toMatch(/\.ag-cards-shuffle\s*\{[^}]*display:\s*inline-flex;/);
    expect(style).toMatch(/\.ag-cards-shuffle\s*\{[^}]*align-items:\s*center;/);
    expect(style).toMatch(/\.ag-chips-more\s*\{[^}]*display:\s*inline-flex;/);
    expect(style).toMatch(/\.ag-chips-more\s*\{[^}]*align-items:\s*center;/);
  });
});
