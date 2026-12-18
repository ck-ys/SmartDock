import { describe, expect, it } from 'vitest';
import { isBusinessErrorBody, parseJsonBodyText } from './downloadGuard';

/**
 * 下载通道 JSON 判定（导出我的数据 / 成员离场导出返回 application/json 文件流）：
 * 只有「带 code 且 code != 200」的业务错误体才走错误提示；成功导出 JSON 顶层无 code/msg，不是错误。
 */
describe('downloadGuard 业务错误体判定', () => {
  it('带 code 且非 200 的对象是业务错误', () => {
    expect(isBusinessErrorBody({ code: 500, msg: 'x' })).toBe(true);
    expect(isBusinessErrorBody({ code: 401 })).toBe(true);
    expect(isBusinessErrorBody({ code: '403', msg: '无权限' })).toBe(true);
  });

  it('code=200 的对象不是业务错误', () => {
    expect(isBusinessErrorBody({ code: 200 })).toBe(false);
    expect(isBusinessErrorBody({ code: '200', data: {} })).toBe(false);
  });

  it('成功导出的 JSON（无 code/msg）不是业务错误', () => {
    expect(isBusinessErrorBody({ exportedAt: '2026-12-17T00:00:00Z', userId: 'u-1', conversations: [] })).toBe(false);
  });

  it('非对象 / 非法 JSON 文本兜底为非错误', () => {
    expect(isBusinessErrorBody(null)).toBe(false);
    expect(isBusinessErrorBody(undefined)).toBe(false);
    expect(isBusinessErrorBody('error')).toBe(false);
    expect(isBusinessErrorBody([])).toBe(false);
    expect(isBusinessErrorBody(parseJsonBodyText('<html>oops</html>'))).toBe(false);
    expect(isBusinessErrorBody(parseJsonBodyText('[{"code":500}]'))).toBe(false);
  });

  it('parseJsonBodyText 可解析 JSON，非法 JSON 返回 undefined 由调用方兜底', () => {
    expect(parseJsonBodyText('{"code":500,"msg":"x"}')).toEqual({ code: 500, msg: 'x' });
    expect(parseJsonBodyText('{"exportedAt":1,"userId":"u-1"}')).toEqual({ exportedAt: 1, userId: 'u-1' });
    expect(parseJsonBodyText('not json')).toBeUndefined();
    expect(parseJsonBodyText('')).toBeUndefined();
  });
});
