import { describe, expect, it } from 'vitest';
import { fileErrorMessage } from './fileErrorMessage';
import { BusinessError } from '@/utils/businessError';

/**
 * 写文件拍板板多审 3 席 P2-1（2026-12-04）：文件接口出错时返回真实 HTTP 状态码（404 / 400），
 * 请求走 axios 错误通道 + silent（不弹全局红条）。全局拦截器把后端写的人话只放进自己的局部变量，
 * 没挂到抛出的错误上——调用方读到的是「Request failed with status code 404」。
 * 统一用这个函数取人话；取不到才用调用方给的兜底文案。
 */
describe('文件接口出错：把后端写的那句人话取出来', () => {
  it('JSON 响应：取 msg，不给 axios 那句英文', async () => {
    const e = {
      message: 'Request failed with status code 404',
      response: { status: 404, data: { code: 404, msg: '会话不存在或无权访问' } }
    };
    expect(await fileErrorMessage(e, '读取失败，请稍后再试')).toBe('会话不存在或无权访问');
  });

  it('下载（blob）响应：先把 Blob 读成文字再取 msg', async () => {
    const e = {
      response: {
        status: 404,
        data: new Blob([JSON.stringify({ code: 404, msg: '第 3 版已经被自动清理了' })], { type: 'application/json' })
      }
    };
    expect(await fileErrorMessage(e, '下载失败，请稍后再试')).toBe('第 3 版已经被自动清理了');
  });

  it('blob 里不是 JSON（网关返回的错误页）：用兜底文案', async () => {
    const e = { response: { status: 502, data: new Blob(['<html>bad gateway</html>'], { type: 'text/html' }) } };
    expect(await fileErrorMessage(e, '下载失败，请稍后再试')).toBe('下载失败，请稍后再试');
  });

  it('没有响应体（断网 / 超时 / 传进来别的值）：用兜底文案', async () => {
    expect(await fileErrorMessage(new Error('Network Error'), '读取失败，请稍后再试')).toBe('读取失败，请稍后再试');
    expect(await fileErrorMessage({ response: { status: 500 } }, 'x')).toBe('x');
    expect(await fileErrorMessage(undefined, 'x')).toBe('x');
    expect(await fileErrorMessage('boom', 'x')).toBe('x');
  });

  it('msg 是空白串：用兜底文案（不显示一条空错误）', async () => {
    const e = { response: { status: 400, data: { code: 400, msg: '   ' } } };
    expect(await fileErrorMessage(e, '读取失败，请稍后再试')).toBe('读取失败，请稍后再试');
  });

  it('msg 两头的空白去掉（后端拼消息时带的换行不进界面）', async () => {
    const e = { response: { status: 400, data: { code: 400, msg: '\n只支持 md / csv / json / txt\n' } } };
    expect(await fileErrorMessage(e, 'x')).toBe('只支持 md / csv / json / txt');
  });

  it('业务错误（request.ts 抛的 BusinessError：HTTP 是 200，后端人话已经在 message 上）：直接用它', async () => {
    const e = new BusinessError(500, '只有失败的任务能重试', null);
    expect(await fileErrorMessage(e, '管理数据加载失败'), '第二轮多审 hy4fh P2-2：静默通道的业务错误没有响应体可读').toBe(
      '只有失败的任务能重试'
    );
    // 长得像业务错误、message 却是空白：不拿空白当人话
    expect(await fileErrorMessage({ name: 'BusinessError', code: 500, message: '   ' }, '管理数据加载失败')).toBe(
      '管理数据加载失败'
    );
  });
});
