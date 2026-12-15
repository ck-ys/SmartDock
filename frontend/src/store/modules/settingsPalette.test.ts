import { describe, expect, it } from 'vitest';
import { resolvePalettePreference } from './settings';

/**
 * 服务端色板偏好的口径（平台转向 Q4 回修，2026-12-14）：
 * 用户显式选择 > 单位默认 > 包默认暖纸；空/认不出 = 没选过，跟随单位默认。
 * 设置页的「跟随单位默认」入口要把服务端清空（updateThemePalette('')）后
 * 用这里的解析结果回填本机，所以解析结果必须同时给出「是不是跟随」。
 */
describe('服务端色板偏好解析', () => {
  it('没选过（缺字段 / 空串）就跟随单位默认', () => {
    expect(resolvePalettePreference(undefined, 'cool')).toEqual({ palette: 'cool', tenantPalette: 'cool', followsTenant: true });
    expect(resolvePalettePreference('', 'warm')).toEqual({ palette: 'warm', tenantPalette: 'warm', followsTenant: true });
    expect(resolvePalettePreference(null, 'cool')).toEqual({ palette: 'cool', tenantPalette: 'cool', followsTenant: true });
  });

  it('选过就以用户为准，不再跟随单位默认', () => {
    expect(resolvePalettePreference('warm', 'cool')).toEqual({ palette: 'warm', tenantPalette: 'cool', followsTenant: false });
    expect(resolvePalettePreference('cool', 'warm')).toEqual({ palette: 'cool', tenantPalette: 'warm', followsTenant: false });
  });

  it('单位没配 / 配错时回包默认暖纸', () => {
    expect(resolvePalettePreference(undefined, undefined)).toEqual({ palette: 'warm', tenantPalette: 'warm', followsTenant: true });
    expect(resolvePalettePreference(undefined, 'nope')).toEqual({ palette: 'warm', tenantPalette: 'warm', followsTenant: true });
  });
});
