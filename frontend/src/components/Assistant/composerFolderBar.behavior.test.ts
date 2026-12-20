/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type { AssistantFolderVo } from '@/api/smartdock/assistant/folder';
import { folderWorkspace } from './folderWorkspaceStore';
import ComposerFolderBar from './ComposerFolderBar.vue';

/**
 * 输入卡顶行项目栏真挂载行为测试（主代理 FE-2 质检补，2026-12-20）。
 *
 * 读源码的接线守卫只能证明「写了 currentTrigger 这几个字」，证明不了它交出来的是不是屏上现在那个按钮：
 * 空白 / 已选项目是两段模板，选完项目按钮元素会被换掉。这里真挂起来，换状态后对屏上元素逐个核对。
 * 接口换成假的，不碰网络；共享状态用真的（只改当前上下文）。
 */

vi.mock('@/api/smartdock/assistant/folder', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/folder')>();
  return {
    ...actual,
    getFolderInfo: vi.fn(() => Promise.resolve(null)),
    listFolders: vi.fn(() => Promise.resolve([]))
  };
});

const F1_ID = '9200000000000002001';
const F1 = { id: F1_ID, name: '周会材料', icon: null, pinned: false, archived: false } as AssistantFolderVo;

interface BarExposed {
  currentTrigger: HTMLButtonElement | null;
}

let app: App | null = null;
let host: HTMLDivElement | null = null;
let exposed: BarExposed | null = null;

async function flush(times = 5): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function mountBar(): void {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    setup() {
      return () =>
        h(ComposerFolderBar, {
          pickerOpen: false,
          ref: (el: unknown) => {
            exposed = el as BarExposed | null;
          }
        });
    }
  });
  app.mount(host);
}

/** 屏上现在渲染着的选择按钮（已打开项目任务时顶行没有它） */
const triggerInDom = (): HTMLButtonElement | null => document.querySelector<HTMLButtonElement>('.cfb-trigger');

const current = (): HTMLButtonElement | null => exposed?.currentTrigger ?? null;

beforeEach(() => {
  folderWorkspace.reset();
  folderWorkspace.folders = [F1];
  folderWorkspace.startDraft(null);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  exposed = null;
  folderWorkspace.reset();
});

describe('顶行选择按钮：currentTrigger 交出来的必须是屏上现在这个按钮', () => {
  it('空白草稿：就是「选择项目」按钮', async () => {
    mountBar();
    await flush();
    const onScreen = triggerInDom();
    expect(onScreen, '空白草稿顶行应有选择按钮').not.toBeNull();
    expect(current()).toBe(onScreen);
    expect(onScreen?.getAttribute('aria-label')).toBe('选择项目');
  });

  it('选了项目：顶行换了一段模板、按钮元素被换掉 → currentTrigger 跟着换成现在屏上这个', async () => {
    mountBar();
    await flush();
    const before = current();
    expect(before).toBe(triggerInDom());

    folderWorkspace.setDraftFolder(F1_ID);
    await flush();

    const now = triggerInDom();
    expect(now, '已选项目顶行仍有选择按钮').not.toBeNull();
    expect(now).not.toBe(before);
    expect(before?.isConnected, '打开菜单时记下的旧按钮已不在页面上').toBe(false);
    expect(current(), 'currentTrigger 必须指向现在的按钮，不能是卸载的旧按钮').toBe(now);
    expect(now?.getAttribute('aria-label')).toBe('选择项目（当前：周会材料）');
  });

  it('已打开项目任务：顶行没有选择按钮 → currentTrigger 为 null（父组件据此退回输入框）', async () => {
    mountBar();
    await flush();
    expect(current()).toBe(triggerInDom());

    folderWorkspace.enterConversation('9200000000000003001', F1_ID);
    await flush();

    expect(triggerInDom()).toBeNull();
    expect(current()).toBeNull();
  });

  it('回到空白草稿：重新指向屏上的按钮', async () => {
    mountBar();
    await flush();
    folderWorkspace.enterConversation('9200000000000003001', F1_ID);
    await flush();
    expect(current()).toBeNull();

    folderWorkspace.startDraft(null);
    await flush();

    const onScreen = triggerInDom();
    expect(onScreen).not.toBeNull();
    expect(current()).toBe(onScreen);
  });
});
