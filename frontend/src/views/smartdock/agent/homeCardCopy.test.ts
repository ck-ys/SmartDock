import { describe, expect, it } from 'vitest';
import { homeCardView } from './homeCardCopy';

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
