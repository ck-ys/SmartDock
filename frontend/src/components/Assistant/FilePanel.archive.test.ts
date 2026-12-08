import { beforeEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import { ARCHIVE_PREVIEW_HINT } from './fileCard';
import type { WorkspaceFileContentVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * W3c（运行环境板裁定 10，2026-12-08）：压缩包进了会话文件夹——右栏不预览它的字节，
 * 只给一句人话＋下载。「放大」「查看原文」只对「有东西可看」的文件才有意义：压缩包点「放大」
 * 进去是一张空白纸（放大层把它当文本、正文却是空的），所以入口不给。
 *
 * @vitest-environment jsdom
 */

function content(partial: Partial<WorkspaceFileContentVo> = {}): WorkspaceFileContentVo {
  return {
    path: '打包.zip',
    name: '打包.zip',
    ext: 'zip',
    content: '',
    truncated: false,
    totalBytes: 2048,
    lines: 0,
    bytes: 2048,
    version: 1,
    totalVersions: 1,
    current: true,
    writtenAt: Date.now(),
    ...partial
  };
}

let app: App | null = null;

async function mount(props: Record<string, unknown>): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(FilePanel, props) });
  app.mount(host);
  await nextTick();
  await nextTick();
  await nextTick();
  return host;
}

/** 打开右上「⋯」，找到某个菜单项 */
async function menuItem(root: HTMLElement, label: string): Promise<HTMLButtonElement | undefined> {
  (root.querySelector('.fp-more') as HTMLElement | null)?.click();
  await nextTick();
  return Array.from(root.querySelectorAll<HTMLButtonElement>('.fp-mi')).find((b) => b.textContent?.includes(label));
}

describe('文件栏：压缩包不预览、脚本按纯文本（W3c）', () => {
  beforeEach(() => {
    if (app) {
      app.unmount();
      app = null;
    }
    document.body.innerHTML = '';
    filePanel.close();
    filePanel.setThread('t-archive');
  });

  it('点开 zip：一句人话＋下载；不出正文、不出「放大」；「查看原文」置灰', async () => {
    filePanel.openSaved({ path: '打包.zip' });
    const root = await mount({ content: content() });
    expect(root.querySelector('.fp-zipnote-text')?.textContent).toBe(ARCHIVE_PREVIEW_HINT);
    const noteButtons = Array.from(root.querySelectorAll('.fp-zipnote button')).map((b) => b.textContent?.trim());
    expect(noteButtons, '预览区里要能直接下载').toContain('下载');
    expect(root.querySelector('.fp-raw'), '压缩包的字节不许当正文显示').toBeNull();
    expect(root.querySelector('.fp-zoom'), '没有东西可看，就不该有「放大」').toBeNull();
    expect(root.textContent).toContain('压缩包 · 字节原样下载');
    const source = await menuItem(root, '查看原文');
    expect(source, '右上「⋯」里要有「查看原文」这一项').toBeTruthy();
    expect(source!.disabled, '压缩包没有原文可看：置灰').toBe(true);
  });

  it('点开 py：按纯文本显示正文；「放大」和「查看原文」照常可用', async () => {
    filePanel.openSaved({ path: 'script.py' });
    const root = await mount({
      content: content({ path: 'script.py', name: 'script.py', ext: 'py', content: "print('你好')", bytes: 14, totalBytes: 14, lines: 1 })
    });
    expect(root.querySelector('.fp-zipnote'), '脚本是纯文本，不走压缩包那一句').toBeNull();
    expect(root.querySelector('.fp-raw')?.textContent).toContain("print('你好')");
    expect(root.querySelector('.fp-zoom'), '纯文本可以放大').not.toBeNull();
    const source = await menuItem(root, '查看原文');
    expect(source).toBeTruthy();
    expect(source!.disabled).toBe(false);
  });

  it('清单里：压缩包标「压缩包 · 大小」，不写「0 行」；脚本照常报行数', async () => {
    // 先把清单摆进状态（listLoaded 置真，openList 就不会去发请求）
    filePanel.setFiles([
      { path: '打包.zip', name: '打包.zip', ext: 'zip', bytes: 2048, lines: 0, version: 1, modifiedAt: Date.now() },
      { path: 'script.py', name: 'script.py', ext: 'py', bytes: 14, lines: 1, version: 1, modifiedAt: Date.now() }
    ]);
    filePanel.openList();
    const root = await mount({});
    const rows = Array.from(root.querySelectorAll('.fp-item-sub')).map((el) => el.textContent ?? '');
    expect(rows.some((t) => t.startsWith('压缩包 · ') && t.endsWith('第 1 版'))).toBe(true);
    expect(rows.some((t) => t === '1 行 · 第 1 版')).toBe(true);
    expect(rows.some((t) => t.startsWith('0 行')), '压缩包不写「0 行」').toBe(false);
  });
});
