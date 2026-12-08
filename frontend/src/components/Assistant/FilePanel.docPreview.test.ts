import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import type { WorkspaceFileContentVo } from '@/api/smartdock/assistant/workspaceFile';
/**
 * 写文件总板 v1.2 Q9-1（2026-12-06）：右栏点开四类文档时，正文交给 DocPreview，
 * 不再按「文本」显示（二进制文档当文本显示是一屏乱码），也没有「原文」页签（文档没有可读全文）。
 *
 * DocPreview 本身（PDF 翻页 / Word / Excel / PPT 转 PDF）由 pdfjs 与 vue-office 承担，
 * 这里只钉「文件栏有没有把它接上、参数对不对」——用替身代替真查看器。
 *
 * @vitest-environment jsdom
 */
vi.mock('./DocPreview.vue', async () => {
  const { h } = await import('vue');
  return {
    __esModule: true,
    default: {
      name: 'DocPreview',
      props: ['threadId', 'path', 'ext', 'version', 'bytes'],
      setup(props: any) {
        return () => h('div', { class: 'dp-stub' }, `${props.path}|${props.ext}|${props.version ?? 'cur'}|${props.bytes}`);
      }
    }
  };
});

function content(partial: Partial<WorkspaceFileContentVo> = {}): WorkspaceFileContentVo {
  return {
    path: 'Q4-业务汇报.pptx',
    name: 'Q4-业务汇报.pptx',
    ext: 'pptx',
    content: '',
    truncated: false,
    totalBytes: 35167,
    lines: 0,
    bytes: 35167,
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

/** DocPreview 是异步组件（要等动态 import 回来）：最多等 2 秒让它出现 */
async function waitFor(host: HTMLElement, selector: string): Promise<Element | null> {
  for (let i = 0; i < 40; i++) {
    const el = host.querySelector(selector);
    if (el) {
      return el;
    }
    await new Promise((r) => setTimeout(r, 50));
    await nextTick();
  }
  return null;
}

describe('文件栏：四类文档交给 DocPreview（Q9-1）', () => {
  beforeEach(() => {
    if (app) {
      app.unmount();
      app = null;
    }
    document.body.innerHTML = '';
    filePanel.close();
    filePanel.setThread('t-doc-preview');
  });

  it('点开 PPT：出现文档查看器，参数带会话 / 路径 / 后缀 / 版本 / 字节；不出现「原文」页签', async () => {
    filePanel.openSaved({ path: 'Q4-业务汇报.pptx' });
    const root = await mount({ content: content() });
    const stub = await waitFor(root, '.dp-stub');
    expect(stub, '文档正文应交给 DocPreview').not.toBeNull();
    expect(stub!.textContent).toBe('Q4-业务汇报.pptx|pptx|cur|35167');
    expect(root.querySelector('.fp-tab'), '文档不该有 预览 / 原文 页签').toBeNull();
    // 底栏只报大小，不写「0 行」（文档没有行数）
    expect(root.textContent).toContain('34.3 KB');
    expect(root.textContent).not.toContain('0 行');
  });

  it('点开 PDF：同样走文档查看器（历史版本也要传下去）', async () => {
    filePanel.openSaved({ path: 'Q4-业务汇报-转PDF.pdf', version: 2 });
    const root = await mount({ content: content({ path: 'Q4-业务汇报-转PDF.pdf', ext: 'pdf', version: 2, bytes: 89786 }) });
    const stub = await waitFor(root, '.dp-stub');
    expect(stub?.textContent).toBe('Q4-业务汇报-转PDF.pdf|pdf|2|89786');
  });

  it('文本文件仍按老样子预览（Markdown 渲染；「原文」入口在右上「⋯」里，Q7=3）', async () => {
    filePanel.openSaved({ path: 'compare.md' });
    const root = await mount({
      content: content({ path: 'compare.md', name: 'compare.md', ext: 'md', content: '# 标题\n正文', bytes: 12, totalBytes: 12, lines: 2 })
    });
    expect(root.querySelector('.dp-stub'), '文本文件不该进文档查看器').toBeNull();
    // Q7=3（2026-12-07）：常驻页签删了，改由右上「⋯」→「查看原文」；这里钉「文本文件不走文档查看器 + 有原文入口」
    expect(root.querySelector('.fp-tab'), '页签已删').toBeNull();
    expect(root.querySelector('.fp-more'), '文本文件要有右上「⋯」').not.toBeNull();
    expect(root.querySelector('.fp-md'), 'md 照排版显示').not.toBeNull();
  });
});

describe('文件栏：拖宽把手（Q9-1）', () => {
  beforeEach(() => {
    if (app) {
      app.unmount();
      app = null;
    }
    document.body.innerHTML = '';
    filePanel.close();
  });

  // 2026-12-06 12 机器实测抓到的真缺陷：布尔 prop 缺省会被 Vue 当成 false，
  // 宽屏右栏（父组件不传 resizable）于是没有把手，拖宽整条路走不通。
  it('宽屏右栏不传 resizable 时把手要在', async () => {
    filePanel.openList();
    const root = await mount({});
    expect(root.querySelector('.fp-grip'), '右栏应该有拖宽把手').not.toBeNull();
  });

  it('手机抽屉传 resizable=false 时不出把手（宽度由抽屉定）', async () => {
    filePanel.openList();
    const root = await mount({ resizable: false });
    expect(root.querySelector('.fp-grip'), '抽屉里不该有拖宽把手').toBeNull();
  });
});
