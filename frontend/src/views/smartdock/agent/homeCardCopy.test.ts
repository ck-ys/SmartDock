import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { homeCardDesc, homeCardView } from './homeCardCopy';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.join(HERE, 'homeCardCopy.ts'), 'utf8');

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
      desc: '让助手按这个技能帮你做'
    });
  });

  it('没有 summary 时回落到技能自己的说明（去触发词前缀 / 英文兜底）并截短，图标仍按 id / 中文展示名命中', () => {
    expect(homeCardView({ id: 'writing-plans', name: '写实施计划' })).toMatchObject({
      icon: 'menu',
      title: '写实施计划',
      desc: ''
    });
    const long = homeCardView({ id: 'unknown', name: '临时技能', desc: 'a'.repeat(60) });
    expect(long.icon).toBe('sparkles');
    expect(long.title).toBe('临时技能');
    expect(long.desc).toBe('让助手按这个技能帮你做');
    expect(homeCardView({ id: 'new-id', name: '写周报', desc: 'raw' })).toEqual({
      icon: 'file-text',
      title: '写周报',
      desc: '让助手按这个技能帮你做'
    });
    expect(
      homeCardView({ id: 'create-mission', name: '创建任务', desc: '用户说「帮我建任务」时，帮我创建任务并拆清责任人' })
    ).toEqual({
      icon: 'square-check',
      title: '创建任务',
      desc: '帮我创建任务并拆清责任人'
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

describe('首页技能入口卡说明 homeCardDesc（WS-05）', () => {
  it('优先展示后端 summary，空 summary 回落技能自己的说明（中文兜底）', () => {
    const summary = '读写表格（.xlsx、.csv），公式重算、图表与数据整理';
    expect(homeCardDesc({ id: 'xlsx', name: '表格工具', summary, desc: 'Create Excel files' })).toBe(summary);
    expect(homeCardDesc({ id: 'xlsx', name: '表格（Excel）', desc: 'Create Excel files' })).toBe('让助手按这个技能帮你做');
    expect(homeCardDesc({ id: 'meeting-minutes', name: '会议纪要', summary: '把会议内容整理成结论与待办' })).toBe(
      '把会议内容整理成结论与待办'
    );
  });

  it('未收录技能保留原说明，空说明返回空串不抛错', () => {
    expect(homeCardDesc({ id: 'custom-skill', name: '临时技能', desc: '自定义说明' })).toBe('自定义说明');
    expect(homeCardDesc({})).toBe('');
  });
});
