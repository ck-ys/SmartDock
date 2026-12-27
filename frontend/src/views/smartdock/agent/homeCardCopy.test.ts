import { describe, expect, it } from 'vitest';
import { homeCardDesc, homeCardView, isOriginalWorkbenchTheme } from './homeCardCopy';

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

describe('首页四张建议卡展示短句（Q4 方案二）', () => {
  it('按 skill id 命中中文短句与线性图标', () => {
    expect(homeCardView({ id: 'xlsx', name: '表格工具', desc: 'English description' })).toEqual({
      icon: 'grid',
      title: '表格（Excel）',
      desc: '从数据到可下载的表格'
    });
    expect(homeCardView({ id: 'writing-plans', name: 'writing-plans' })).toMatchObject({
      icon: 'menu',
      title: '写实施计划'
    });
  });

  it('catalog 换 id 时仍按中文展示名命中', () => {
    expect(homeCardView({ id: 'new-id', name: '写周报', desc: 'raw' })).toEqual({
      icon: 'file-text',
      title: '写周报',
      desc: '把一周进展整理成稿'
    });
  });

  it('未收录技能保留原名并截短英文说明，图标兜底 sparkles', () => {
    const out = homeCardView({ id: 'unknown', name: '临时技能', desc: 'a'.repeat(60) });
    expect(out.icon).toBe('sparkles');
    expect(out.title).toBe('临时技能');
    expect(out.desc.length).toBeLessThanOrEqual(27);
  });

  it('没有名字时给占位标题，空说明不抛错', () => {
    expect(homeCardView({})).toMatchObject({ icon: 'sparkles', title: '未命名技能' });
  });
});

describe('首页原版主题建议卡说明 homeCardDesc（WS-05）', () => {
  it('内置技能按 id / 中文展示名命中中文短句，不把英文原文摆上卡', () => {
    expect(homeCardDesc({ id: 'xlsx', name: '表格工具', desc: 'Create Excel files' })).toBe('从数据到可下载的表格');
    expect(homeCardDesc({ id: 'new-id', name: '写周报', desc: 'raw' })).toBe('把一周进展整理成稿');
    expect(homeCardDesc({ id: 'meeting-minutes', name: '会议纪要' })).toBe('把会议内容整理成结论与待办');
  });

  it('未收录技能保留原说明，空说明返回空串不抛错', () => {
    expect(homeCardDesc({ id: 'custom-skill', name: '临时技能', desc: '自定义说明' })).toBe('自定义说明');
    expect(homeCardDesc({})).toBe('');
  });
});
