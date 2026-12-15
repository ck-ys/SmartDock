import { describe, expect, it } from 'vitest';
import { BusinessError } from '@/utils/businessError';
import { isModuleDisabledError } from './isModuleDisabled';

describe('isModuleDisabledError', () => {
  it('403 + data.errorCode=MODULE_DISABLED 时返回 moduleKey', () => {
    const err = new BusinessError(403, '功能未开启', { errorCode: 'MODULE_DISABLED', moduleKey: 'mission' });
    expect(isModuleDisabledError(err)).toEqual({ moduleKey: 'mission' });
  });

  it('403 但不是模块未开启（别的 errorCode）返回 null', () => {
    const err = new BusinessError(403, '没有权限', { errorCode: 'FORBIDDEN' });
    expect(isModuleDisabledError(err)).toBeNull();
  });

  it('普通错误 / 非 403 / 空值一律返回 null', () => {
    expect(isModuleDisabledError(new Error('boom'))).toBeNull();
    expect(isModuleDisabledError(new BusinessError(500, '服务异常'))).toBeNull();
    expect(isModuleDisabledError(null)).toBeNull();
    expect(isModuleDisabledError(undefined)).toBeNull();
  });
});
