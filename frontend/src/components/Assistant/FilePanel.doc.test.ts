import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';

/**
 * 写文件总板 v1.2（2026-12-05）Q6-1 / Q1-2：右栏的两处新样子。
 *
 * ① 文档工具箱确认卡在时：右栏「待生成」——文档没有全文，只显示一句说明 + 新文件前几行；
 * ② 上传的原件在清单里带「原件只读」角标，文档行显示形状（几张表几行几列，来自后端 doc-info）。
 *
 * @vitest-environment jsdom
 */
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceDocInfo: vi.fn()
}));
import { getWorkspaceDocInfo } from '@/api/smartdock/assistant/workspaceFile';

const docInfoMock = getWorkspaceDocInfo as unknown as ReturnType<typeof vi.fn>;

async function mount(): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  createApp({ render: () => h(FilePanel) }).mount(host);
  await nextTick();
  await nextTick();
  return host;
}

describe('文件栏：文档待生成态（Q6-1）', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
    filePanel.close();
    docInfoMock.mockReset();
    filePanel.setThread('t-panel-doc');
  });

  it('待生成：说明 + 前几行 + 原件说明；不出现「原文」页签（文档没有可读全文）', async () => {
    filePanel.openPending({
      kind: 'doc',
      path: '费用-万元.xlsx',
      action: 'write',
      content: '',
      docSummary: '把 费用.xlsx 的「金额」一列除以 10000，另存为 费用-万元.xlsx',
      docPreview: ['姓名 金额', '张三 1.2'],
      docNote: '原件只读：结果另存为新文件',
      docSource: '费用.xlsx',
      interruptId: 't:call-doc'
    });
    const root = await mount();
    const text = root.textContent ?? '';
    expect(text).toContain('待生成');
    expect(text).toContain('把 费用.xlsx 的「金额」一列除以 10000，另存为 费用-万元.xlsx');
    expect(text).toContain('张三 1.2');
    expect(text).toContain('原件只读');
    expect(root.querySelector('.fp-tab'), '文档待生成态不该有 预览 / 原文 页签').toBeNull();
  });

  it('清单：上传的原件带「原件只读」角标；文档行显示形状（后端算，不猜）', async () => {
    docInfoMock.mockResolvedValue({
      path: '费用.xlsx',
      format: 'xlsx',
      sheets: [{ name: '费用', rows: 186, cols: 12, header: ['姓名', '金额'] }],
      paragraphs: 0,
      slides: 0,
      pages: 0
    });
    filePanel.openList();
    filePanel.setFiles([
      { path: '费用.xlsx', name: '费用.xlsx', ext: 'xlsx', bytes: 43008, lines: 0, version: 1, modifiedAt: Date.now(), original: true }
    ]);
    const root = await mount();
    await nextTick();
    await nextTick();
    const text = root.textContent ?? '';
    expect(text).toContain('原件只读');
    expect(text).toContain('1 张工作表 · 186 行 × 12 列');
    expect(text).toContain('42.0 KB');
    expect(docInfoMock).toHaveBeenCalledWith('t-panel-doc', '费用.xlsx');
  });
});
