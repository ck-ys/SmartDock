import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { homeCardDesc, homeCardView, isOriginalWorkbenchTheme } from './homeCardCopy';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.join(HERE, 'homeCardCopy.ts'), 'utf8');

describe('5 套主题的建议卡分支（原版 vs 方案中文短句）', () => {
  it('原版浅 / 原版深走改版前原样，方案一 / 二 / 三走中文短句', () => {
    expect(isOriginalWorkbenchTheme('orig-light')).toBe(true);
    expect(isOriginalWorkbenchTheme('orig-dark')).toBe(true);
    expect(isOriginalWorkbenchTheme('scheme-1')).toBe(false);
    expect(isOriginalWorkbenchTheme('scheme-2')).toBe(false);
    expect(isOriginalWorkbenchTheme('scheme-3')).toBe(false);
  });

  it('缺失或未知主题按默认「经典浅色」处理', () => {
    expect(isOriginalWorkbenchTheme(undefined)).toBe(true);
    expect(isOriginalWorkbenchTheme(null)).toBe(true);
    expect(isOriginalWorkbenchTheme('')).toBe(true);
    expect(isOriginalWorkbenchTheme('something-else')).toBe(true);
  });
});

describe('首页四张建议卡展示短句（Q4 方案二；2026-12-27 摘要改由后端下发）', () => {
  const xlsxSummary = '读写表格（.xlsx、.csv），公式重算、图表与数据整理';

  it('优先展示后端下发的 summary，标题用后端中文名，不截断摘要', () => {
    expect(
      homeCardView({ id: 'xlsx', name: '表格（Excel）', summary: xlsxSummary, desc: 'English description' })
    ).toEqual({
      icon: 'grid',
      title: '表格（Excel）',
      desc: xlsxSummary
    });
    expect(homeCardView({ id: 'xlsx', name: '表格工具', desc: 'English description' })).toEqual({
      icon: 'grid',
      title: '表格工具',
      desc: 'English description'
    });
  });

  it('没有 summary 时回落到技能自己的说明并截短，图标仍按 id / 中文展示名命中', () => {
    expect(homeCardView({ id: 'writing-plans', name: '写实施计划' })).toMatchObject({
      icon: 'menu',
      title: '写实施计划',
      desc: ''
    });
    const long = homeCardView({ id: 'unknown', name: '临时技能', desc: 'a'.repeat(60) });
    expect(long.icon).toBe('sparkles');
    expect(long.title).toBe('临时技能');
    expect(long.desc.length).toBeLessThanOrEqual(27);
    expect(homeCardView({ id: 'new-id', name: '写周报', desc: 'raw' })).toEqual({
      icon: 'file-text',
      title: '写周报',
      desc: 'raw'
    });
  });

  it('没有名字时给占位标题，空说明不抛错', () => {
    expect(homeCardView({})).toMatchObject({ icon: 'sparkles', title: '未命名技能', desc: '' });
  });

  it('不再按技能 id 写死展示标题与说明', () => {
    expect(SRC).not.toContain('从数据到可下载的表格');
    expect(SRC).not.toContain('把一周进展整理成稿');
    expect(SRC).not.toContain('把目标拆成可执行步骤');
    expect(SRC).toContain('summary');
  });
});

describe('首页原版主题建议卡说明 homeCardDesc（WS-05）', () => {
  it('优先展示后端 summary，空 summary 回落技能自己的说明', () => {
    const summary = '读写表格（.xlsx、.csv），公式重算、图表与数据整理';
    expect(homeCardDesc({ id: 'xlsx', name: '表格工具', summary, desc: 'Create Excel files' })).toBe(summary);
    expect(homeCardDesc({ id: 'xlsx', name: '表格（Excel）', desc: 'Create Excel files' })).toBe('Create Excel files');
    expect(homeCardDesc({ id: 'meeting-minutes', name: '会议纪要', summary: '把会议内容整理成结论与待办' })).toBe(
      '把会议内容整理成结论与待办'
    );
  });

  it('未收录技能保留原说明，空说明返回空串不抛错', () => {
    expect(homeCardDesc({ id: 'custom-skill', name: '临时技能', desc: '自定义说明' })).toBe('自定义说明');
    expect(homeCardDesc({})).toBe('');
  });
});
