import { describe, expect, it } from 'vitest';
import {
  defaultOutsideScopeName,
  effortIndexFromPointer,
  filterPickerModels,
  initialOf,
  pickerTriggerLabel,
  visionBadgeOn
} from './modelPicker';

const rows = [
  { provider: 'OPENROUTER', modelName: 'deepseek/flash' },
  { provider: 'OPENROUTER', modelName: 'GLM-5.4' },
  { provider: 'DEEPSEEK', modelName: 'deepseek-chat' },
  { provider: 'DEEPSEEK', modelName: 'glm-5.3-flash' }
];

describe('filterPickerModels（2026-12-09 Q2-1，Q3 改只搜当前厂商）', () => {
  it('空搜索只显示当前厂商', () => {
    expect(filterPickerModels(rows, '', 'DEEPSEEK').map((r) => r.modelName)).toEqual(['deepseek-chat', 'glm-5.3-flash']);
  });

  it('有搜索只在当前厂商内匹配且忽略大小写', () => {
    expect(filterPickerModels(rows, 'GLM', 'DEEPSEEK').map((r) => r.modelName)).toEqual(['glm-5.3-flash']);
    expect(filterPickerModels(rows, 'glm', 'OPENROUTER').map((r) => r.modelName)).toEqual(['GLM-5.4']);
  });

  it('搜索无命中返回空（前端显示「未找到匹配模型」）', () => {
    expect(filterPickerModels(rows, 'zzz', 'OPENROUTER')).toEqual([]);
  });

  it('搜索词去首尾空格', () => {
    expect(filterPickerModels(rows, '  chat  ', 'DEEPSEEK').map((r) => r.modelName)).toEqual(['deepseek-chat']);
  });
});

describe('effortIndexFromPointer（思考强度三档滑杆）', () => {
  it('左端=第一档，右侧留白内=第二档，右端=末档', () => {
    expect(effortIndexFromPointer(100, 100, 260, 3)).toBe(0);
    expect(effortIndexFromPointer(100 + 14 + (260 - 28) / 2, 100, 260, 3)).toBe(1);
    expect(effortIndexFromPointer(360, 100, 260, 3)).toBe(2);
  });

  it('超出两端夹紧，不产生越界下标', () => {
    expect(effortIndexFromPointer(0, 100, 260, 3)).toBe(0);
    expect(effortIndexFromPointer(9999, 100, 260, 3)).toBe(2);
  });

  it('档位数量变化时按比例取整（两档/五档）', () => {
    expect(effortIndexFromPointer(100 + 14, 100, 260, 2)).toBe(0);
    expect(effortIndexFromPointer(360 - 14, 100, 260, 5)).toBe(4);
  });
});

describe('initialOf / pickerTriggerLabel / visionBadgeOn', () => {
  it('厂商首字母标：英文大写、中文首字、空名兜底', () => {
    expect(initialOf('openrouter')).toBe('O');
    expect(initialOf('深度求索')).toBe('深');
    expect(initialOf('   ')).toBe('·');
  });

  it('入口文案：打开=选择模型，关闭=模型名·档位', () => {
    expect(pickerTriggerLabel(true, 'glm-5.4 · 平衡')).toBe('选择模型');
    expect(pickerTriggerLabel(false, 'glm-5.4 · 平衡')).toBe('glm-5.4 · 平衡');
  });

  it('视觉徽标只认明确 true（未知/失败不显示）', () => {
    expect(visionBadgeOn('yes')).toBe(true);
    expect(visionBadgeOn('no')).toBe(false);
    expect(visionBadgeOn(undefined)).toBe(false);
  });
});

describe('defaultOutsideScopeName（默认行被裁出自选白名单时的药丸真名）', () => {
  const base = {
    hasPin: false,
    defId: '900',
    optionIds: ['100', '200'],
    defaultSelectable: true,
    defaultModelName: 'auto/hy4flash-free'
  };

  it('默认行不在选项里但调用链可用 → 返回默认真名（药丸不落到首行）', () => {
    expect(defaultOutsideScopeName(base)).toBe('auto/hy4flash-free');
  });

  it('默认行在选项里 / 有 pin / 真不可用 → null（保持原回退链）', () => {
    expect(defaultOutsideScopeName({ ...base, optionIds: ['100', '900'] })).toBeNull();
    expect(defaultOutsideScopeName({ ...base, hasPin: true })).toBeNull();
    expect(defaultOutsideScopeName({ ...base, defaultSelectable: false })).toBeNull();
  });

  it('没有默认 id 或没有默认真名 → null', () => {
    expect(defaultOutsideScopeName({ ...base, defId: null })).toBeNull();
    expect(defaultOutsideScopeName({ ...base, defaultModelName: '' })).toBeNull();
  });
});
