/**
 * 接线守卫：responseType=blob 且返回 application/json 时，响应拦截器与 download()
 * 都必须调用 downloadGuard 判定，只在业务错误形状时走错误道，成功 JSON 文件流放行。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const request = readFileSync(resolve(__dirname, 'request.ts'), 'utf8');

describe('下载通道 JSON 判定接线', () => {
  it('request.ts 引入 downloadGuard 的判定函数', () => {
    expect(request).toContain("from './downloadGuard'");
    expect(request).toContain('isBusinessErrorBody');
    expect(request).toContain('parseJsonBodyText');
  });

  it('响应拦截器：application/json 的 blob 只在业务错误形状时走统一错误道，成功 JSON 导出原样返回', () => {
    const match = request.match(/if \(ctype\.includes\('application\/json'\)[\s\S]*?return res\.data;/);
    expect(match).not.toBeNull();
    const branch = match![0];
    expect(branch).toContain('parseJsonBodyText(');
    expect(branch).toContain('isBusinessErrorBody(rsp)');
    expect(branch).toContain('return res.data;');
  });

  it('download()：JSON blob 区分业务错误与成功导出文件，成功时用 FileSaver 保存', () => {
    const match = request.match(/export function download\([\s\S]*?\n\}/);
    expect(match).not.toBeNull();
    const fn = match![0];
    expect(fn).toContain('parseJsonBodyText(resText)');
    expect(fn).toContain('isBusinessErrorBody(rspObj)');
    expect(fn).toContain('FileSaver.saveAs(new Blob([resText], { type:');
  });
});
