/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import BlockedCapabilityCard from './BlockedCapabilityCard.vue';
import type { BlockedCapabilityBlocked } from './blockedCapability';

/**
 * 被挡说明卡（沙箱拍板 Q2 案 2）组件行为测试：
 * 标题 / 原因 / 三条出路原样渲染；点按钮只调 POST /assistant/blocked-capability/need，
 * 参数 {threadId, need}；成功显示「已登记」并禁用、失败显示「重试」可再点；在飞时防重复点击。
 */
vi.mock('@/api/smartdock/assistant/blockedCapability', () => ({
  reportBlockedCapabilityNeed: vi.fn()
}));

import { reportBlockedCapabilityNeed } from '@/api/smartdock/assistant/blockedCapability';

const needMock = reportBlockedCapabilityNeed as unknown as ReturnType<typeof vi.fn>;

const BLOCK_A: BlockedCapabilityBlocked = {
  state: 'A',
  title: '这项需要运行环境',
  reason: '原因：运行环境还没开启（管理员还没打开运行环境）',
  outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
  buttonLabel: '我需要这个能力'
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 6): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(block: BlockedCapabilityBlocked, threadId = 't-blocked', need = '按公式重算销售表'): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(BlockedCapabilityCard, { block, threadId, need })
  });
  app.mount(host);
  await flush();
  return host;
}

function button(root: HTMLElement): HTMLButtonElement {
  return root.querySelector('.bcap-need') as HTMLButtonElement;
}

beforeEach(() => {
  vi.clearAllMocks();
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('BlockedCapabilityCard：渲染与按钮', () => {
  it('渲染标题、原因、三条出路（原样）、按钮文字', async () => {
    const root = await mount(BLOCK_A);
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('这项需要运行环境');
    expect(text).toContain('原因：运行环境还没开启（管理员还没打开运行环境）');
    for (const o of BLOCK_A.outlets) {
      expect(text).toContain(o);
    }
    expect(root.querySelectorAll('.bcap-outlets li').length).toBe(3);
    expect(button(root).textContent).toContain('我需要这个能力');
    expect(button(root).disabled).toBe(false);
  });

  it('点按钮调 API（threadId + need）；在飞时禁用并防重复；成功后显示「已登记」且不能再点', async () => {
    let resolveReq!: (v: { ok: boolean; recorded: boolean }) => void;
    needMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveReq = resolve;
        })
    );
    const root = await mount(BLOCK_A, 't-abc', '按公式重算销售表');
    button(root).click();
    await flush();
    expect(needMock).toHaveBeenCalledTimes(1);
    expect(needMock).toHaveBeenCalledWith('t-abc', '按公式重算销售表');
    expect(button(root).disabled).toBe(true);

    button(root).click();
    await flush();
    expect(needMock).toHaveBeenCalledTimes(1);

    resolveReq({ ok: true, recorded: true });
    await flush();
    expect(button(root).textContent).toContain('已登记');
    expect(button(root).disabled).toBe(true);
    button(root).click();
    await flush();
    expect(needMock).toHaveBeenCalledTimes(1);
  });

  it('失败显示「重试」并可再次点击；重试成功显示「已登记」', async () => {
    needMock.mockRejectedValueOnce(new Error('network'));
    const root = await mount(BLOCK_A);
    button(root).click();
    await flush();
    expect(needMock).toHaveBeenCalledTimes(1);
    expect(button(root).textContent).toContain('重试');
    expect(button(root).disabled).toBe(false);

    needMock.mockResolvedValueOnce({ ok: true, recorded: true });
    button(root).click();
    await flush();
    expect(needMock).toHaveBeenCalledTimes(2);
    expect(button(root).textContent).toContain('已登记');
  });

  it('接口返回 ok=false 按失败处理（显示「重试」，不冒充已登记）', async () => {
    needMock.mockResolvedValueOnce({ ok: false, recorded: false });
    const root = await mount(BLOCK_A);
    button(root).click();
    await flush();
    expect(button(root).textContent).toContain('重试');
  });
});
