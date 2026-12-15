import { describe, expect, it } from 'vitest';
import { resolvePalettePreference } from './settings';

/**
 * 2026-12-15 ZCode 配色 Q3-1：工作台固定 ZCode，旧 warm / cool 一律归一化成 zcode；
 * 字段与解析函数保留兼容，followsTenant 仍表示用户没显式选过。
 */
describe('服务端色板偏好解析（固定 ZCode）', () => {
  it('没选过（缺字段 / 空串）→ zcode，算跟随单位', () => {
    expect(resolvePalettePreference(undefined, 'cool')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: true });
    expect(resolvePalettePreference('', 'warm')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: true });
    expect(resolvePalettePreference(null, 'cool')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: true });
  });

  it('选过旧值 warm / cool → 仍渲染 zcode，不再跟随单位', () => {
    expect(resolvePalettePreference('warm', 'cool')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: false });
    expect(resolvePalettePreference('cool', 'warm')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: false });
  });

  it('单位没配 / 配错 → zcode', () => {
    expect(resolvePalettePreference(undefined, undefined)).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: true });
    expect(resolvePalettePreference(undefined, 'nope')).toEqual({ palette: 'zcode', tenantPalette: 'zcode', followsTenant: true });
  });
});
