// @vitest-environment jsdom
/**
 * 「传到会话文件夹」一次选多个文件的回归测试（主审 2026-12-08 在 12 测试栈真上传时抓到）。
 *
 * 现象：一次选 .py / .zip / .md 三个文件，只有第一个传上了，另两个提示「上传失败」——浏览器里根本没有它们的请求。
 * 原因：utils/request.ts 的「防重复提交」闸按「地址 + 请求体字符串 + 500 毫秒」判重复，而 FormData 转成字符串永远是 "{}"，
 *      两个不同的文件在这道闸眼里一模一样；uploadWorkspaceBatch 是排队逐个传的，小文件几十毫秒就传完，第二个起必被拦。
 * 修法：上传这一处声明 repeatSubmit:false（仓里登录、轮询等同款写法）——不同的文件本来就不是重复提交。
 *
 * 这里用的是真的请求封装（真的拦截器、真的缓存），只把「发网络请求」换成计数器——测到的是闸本身，不是它的替身。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';

// 请求封装在模块顶层就拉起路由 / 用户仓库 / 国际化，这里只换掉这三样和弹窗；缓存（sessionStorage）用真的。
// ElMessage 既会被当函数直接调、也会调它的 .error（请求封装两种写法都有），替身得两样都给
vi.mock('@/router', () => ({ default: { currentRoute: { value: { fullPath: '/' } } } }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ logout: async () => undefined, userId: '1' }) }));
vi.mock('@/lang', () => ({ getLanguage: () => 'zh_CN' }));
vi.mock('element-plus/es', () => {
  const ElMessage = Object.assign(vi.fn(), { error: vi.fn(), warning: vi.fn(), success: vi.fn() });
  return {
    ElMessage,
    ElMessageBox: { confirm: vi.fn() },
    ElNotification: { error: vi.fn() },
    ElLoading: { service: () => ({ close: () => undefined }) }
  };
});
vi.mock('file-saver', () => ({ default: { saveAs: () => undefined } }));

import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios';
import request from '@/utils/request';
import { restoreWorkspaceFile, uploadWorkspaceFile } from './workspaceFile';

const UPLOAD_URL = '/assistant/workspace/file/upload';
const REPEAT_MSG = '数据正在处理，请勿重复提交';

const makeFile = (name: string): File => new File(['# ' + name + '\n'], name, { type: 'text/plain' });

let sent: { url?: string; data: unknown }[] = [];

beforeEach(() => {
  sent = [];
  sessionStorage.clear();
  (request.defaults as any).adapter = async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => {
    sent.push({ url: config.url, data: config.data });
    return {
      data: { code: 200, msg: 'ok', data: {} },
      status: 200,
      statusText: 'OK',
      headers: {},
      config,
      request: {} as any,
      code: 200,
      msg: 'ok',
      rows: {},
      total: 0
    };
  };
});

describe('传到会话文件夹：排队逐个传多个文件', () => {
  it('连着传三个不同的文件，三个都要真的发出去（以前第二个起被「请勿重复提交」拦在浏览器里）', async () => {
    for (const name of ['演示脚本.py', '打包.zip', '说明.md']) {
      await uploadWorkspaceFile('t1', makeFile(name));
    }
    expect(sent.map((s) => s.url)).toEqual([UPLOAD_URL, UPLOAD_URL, UPLOAD_URL]);
  });

  it('同一个文件隔一下再传一次（做成第 2 版的合法路径），第二次也要发得出去', async () => {
    const f = makeFile('说明.md');
    await uploadWorkspaceFile('t1', f);
    await uploadWorkspaceFile('t1', f);
    expect(sent).toHaveLength(2);
  });

  it('根因：两个不同的文件，请求体转成字符串一模一样——闸分不出它们', () => {
    const a = new FormData();
    a.append('threadId', 't1');
    a.append('file', makeFile('a.py'));
    const b = new FormData();
    b.append('threadId', 't1');
    b.append('file', makeFile('b.zip'));
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });
});

describe('防重复提交这道闸没被关掉', () => {
  it('同一条「恢复某版本」连发两次，第二次照旧被拦、不出网（只有上传那一处声明了不查重复）', async () => {
    await restoreWorkspaceFile('t1', 'a.md', 1);
    await expect(restoreWorkspaceFile('t1', 'a.md', 1)).rejects.toThrow(REPEAT_MSG);
    expect(sent).toHaveLength(1);
  });
});
