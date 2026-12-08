import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import { BusinessError } from '@/utils/businessError';
import type { ConversionTaskVo } from '@/api/smartdock/assistant/conversion';

/**
 * 文件栏清单里「排队中 / 转换中 / 失败」那几行的轮询（设计页第一期，2026-12-06）。
 * 第二轮多审回修：① 令牌失效（401）就停表——12 机器日志里抓到过：登录过期后右栏还拿死令牌
 * 每 2 秒打一次（hy4fh 日志线索）；② 等回包的时候切了会话，旧会话的任务不许进新会话的清单
 * （hy4fh P2-1）；③ 切会话先把旧行清掉。
 *
 * @vitest-environment jsdom
 */

/** 转换清单接口的替身：每一轮怎么答由测试排进 answers（用完了回空清单） */
let answers: Array<(threadId: string) => Promise<ConversionTaskVo[]>> = [];
const calls: string[] = [];
vi.mock('@/api/smartdock/assistant/conversion', () => ({
  listConversionTasks: (threadId: string) => {
    calls.push(threadId);
    const next = answers.shift();
    return next ? next(threadId) : Promise.resolve([]);
  },
  retryConversion: async () => ({})
}));

function task(name: string, status: ConversionTaskVo['status']): ConversionTaskVo {
  return {
    id: 1,
    userId: 1,
    sourcePath: name,
    sourceName: name,
    sourceBytes: 100,
    targetFormat: 'pdf',
    status,
    statusText: status,
    resultPath: null,
    resultBytes: null,
    durationMs: null,
    errorCode: null,
    errorMessage: null,
    attempts: 0,
    maxAttempts: 3,
    createTime: 1,
    startedAt: status === 'RUNNING' ? 1 : null,
    finishedAt: null
  };
}

let app: App | null = null;

async function mount(): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(FilePanel, {}) });
  app.mount(host);
  await flush();
  return host;
}

/** 让在途的请求回包、让组件把结果画出来 */
async function flush(): Promise<void> {
  for (let i = 0; i < 6; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

describe('文件栏：转换任务的轮询', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    answers = [];
    calls.length = 0;
    document.body.innerHTML = '';
    filePanel.clear();
  });

  afterEach(() => {
    if (app) {
      app.unmount();
      app = null;
    }
    vi.useRealTimers();
  });

  it('令牌失效（401）就停表：不拿死令牌每 2 秒打一次；面板再动一下才重新查', async () => {
    answers = [() => Promise.reject(new BusinessError(401, '登录已过期'))];
    filePanel.setThread('t-conv-a');
    filePanel.openList();
    await mount();
    expect(calls).toEqual(['t-conv-a']);

    await vi.advanceTimersByTimeAsync(20_000);

    expect(calls, '停表：过了 10 轮也不该再发').toEqual(['t-conv-a']);

    // 收起再打开清单（或者切了文件 / 切了会话）：用户还在这页上动，令牌可能已经续上了，再查
    filePanel.close();
    await flush();
    filePanel.openList();
    await flush();
    expect(calls).toEqual(['t-conv-a', 't-conv-a']);

    await vi.advanceTimersByTimeAsync(2000);
    expect(calls).toHaveLength(3);
  });

  it('等回包的时候切了会话：旧会话的回包不进新会话的清单', async () => {
    let answerOld: (rows: ConversionTaskVo[]) => void = () => {};
    answers = [
      () => new Promise<ConversionTaskVo[]>((resolve) => (answerOld = resolve)),
      () => Promise.resolve([task('新会话的任务.pptx', 'RUNNING')])
    ];
    filePanel.setThread('t-conv-a');
    filePanel.openList();
    const root = await mount();

    filePanel.setThread('t-conv-b');
    filePanel.openList(); // 切会话会收起面板（宿主的行为）；用户在新会话里再点开清单
    await flush();
    answerOld([task('旧会话的任务.pptx', 'RUNNING')]);
    await flush();

    expect(root.textContent).toContain('新会话的任务.pptx');
    expect(root.textContent, '旧会话迟到的那份回包不许盖上来').not.toContain('旧会话的任务.pptx');
  });

  it('切会话先把旧行清掉：新会话的回包没回来之前，也不显示上一个会话的任务', async () => {
    answers = [() => Promise.resolve([task('旧会话的任务.pptx', 'RUNNING')]), () => new Promise(() => {})];
    filePanel.setThread('t-conv-a');
    filePanel.openList();
    const root = await mount();
    expect(root.textContent).toContain('旧会话的任务.pptx');

    filePanel.setThread('t-conv-b');
    filePanel.openList();
    await flush();
    expect(root.querySelector('.fp'), '清单页是开着的（不然这条断言什么都没验）').not.toBeNull();

    expect(root.textContent, '换了会话就不该还留着上一个会话的任务').not.toContain('旧会话的任务.pptx');
  });
});
