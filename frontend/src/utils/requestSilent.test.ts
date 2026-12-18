import { describe, expect, it } from 'vitest';
import { isSilentCode } from './requestSilent';

describe('isSilentCode：静默通道只吞指定业务码', () => {
  it('custom.silent=true 时所有业务码静默（后台轮询老口径不变）', () => {
    expect(isSilentCode({ silent: true }, 403)).toBe(true);
    expect(isSilentCode({ silent: true }, 409)).toBe(true);
    expect(isSilentCode({ silent: true }, 500)).toBe(true);
  });

  it('custom.silentCodes=[403] 时只吞 403，401 / 409 / 500 / 网络错误照常提示', () => {
    const c = { silentCodes: [403] };
    expect(isSilentCode(c, 403)).toBe(true);
    expect(isSilentCode(c, 401)).toBe(false);
    expect(isSilentCode(c, 409)).toBe(false);
    expect(isSilentCode(c, 500)).toBe(false);
  });

  it('未配置或空数组不静默', () => {
    expect(isSilentCode(undefined, 403)).toBe(false);
    expect(isSilentCode({}, 403)).toBe(false);
    expect(isSilentCode({ silentCodes: [] }, 403)).toBe(false);
  });

  it('HTTP 层错误状态码复用同一判定：silentCodes=[403] 时 403 静默、500 照常提示', () => {
    const c = { silentCodes: [403] };
    expect(isSilentCode(c, 403)).toBe(true);
    expect(isSilentCode(c, 500)).toBe(false);
    expect(isSilentCode({ silent: true }, 500)).toBe(true);
  });
});
