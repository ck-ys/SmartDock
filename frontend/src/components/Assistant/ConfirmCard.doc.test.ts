import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import ConfirmCard from './ConfirmCard.vue';
import type { HitlAsk } from './useAssistant';

/**
 * 写文件总板 v1.2（2026-12-05）Q6-1 / Q1-2：文档工具箱确认卡的卡面。
 *
 * 板上要求：走的是内置文档工具箱；原件被标成只读；确认卡里能先看新文件的前几行。
 * 预览由后端用同一个 doc_toolbox「只算不落盘」算出来（doc-preview 接口）。
 *
 * @vitest-environment jsdom
 */
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  previewWorkspaceDoc: vi.fn()
}));
import { previewWorkspaceDoc } from '@/api/smartdock/assistant/workspaceFile';

const previewMock = previewWorkspaceDoc as unknown as ReturnType<typeof vi.fn>;

function ask(toolInput: Record<string, unknown>, toolName = 'doc_toolbox'): HitlAsk {
  return {
    interruptId: 't1:call-doc',
    pendingIds: ['t1:call-doc'],
    toolName,
    toolInput,
    cardState: 'pending'
  };
}

async function flush(): Promise<void> {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(a: HitlAsk, threadId?: string): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(ConfirmCard, { ask: a, threadId }) });
  app.mount(host);
  await flush();
  return host;
}

const PLAN = {
  ok: true,
  action: 'set_column',
  source: '费用.xlsx',
  path: '费用-万元.xlsx',
  summary: '把 费用.xlsx 的「金额」一列除以 10000，另存为 费用-万元.xlsx',
  preview: ['姓名 金额', '张三 1.2'],
  changed: 186,
  skipped: 0,
  doc: {
    path: '费用-万元.xlsx',
    format: 'xlsx',
    sheets: [{ name: '费用', rows: 186, cols: 12, header: ['姓名', '金额'] }],
    paragraphs: 0,
    slides: 0,
    pages: 0
  }
};

describe('确认卡：文档工具箱', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
    previewMock.mockReset();
  });

  it('卡面：走的是工具箱、原件只读、会另存成哪个文件、新文件前几行、形状行、按钮人话', async () => {
    previewMock.mockResolvedValue(PLAN);
    const root = await mount(ask({ action: 'set_column', path: '费用.xlsx', column: '金额', column_op: 'divide', factor: 10000 }), 't-doc');

    const text = root.textContent ?? '';
    expect(text).toContain('确认要用文档工具箱处理这份文档吗');
    expect(text).toContain('原件只读');
    expect(text).toContain('费用.xlsx');
    expect(text).toContain('位置：本会话文件夹');
    expect(text).toContain('把 费用.xlsx 的「金额」一列除以 10000，另存为 费用-万元.xlsx');
    expect(text).toContain('另存为');
    expect(text).toContain('费用-万元.xlsx');
    expect(text).toContain('张三 1.2');
    expect(text).toContain('1 张工作表 · 186 行 × 12 列');
    expect(text).toContain('确认处理');
    // 免确认通道对文档工具箱整条关掉（与后端「每次都问」同口径）
    const cbx = root.querySelector('label.cbx input[type=checkbox]') as HTMLInputElement | null;
    expect(cbx, '应该有「本会话内同类操作不再逐次确认」这一行').not.toBeNull();
    expect(cbx!.disabled).toBe(true);

    // 传给后端的入参：threadId + 工具入参（后端只算不落盘）
    expect(previewMock).toHaveBeenCalledTimes(1);
    expect(previewMock.mock.calls[0][0]).toBe('t-doc');
    expect(previewMock.mock.calls[0][1]).toMatchObject({ action: 'set_column', path: '费用.xlsx', column: '金额' });
  });

  it('预览接口失败：明说没取到，不挡确认；文件与动作仍按模型入参说清', async () => {
    previewMock.mockRejectedValue(new Error('boom'));
    const root = await mount(ask({ action: 'replace_text', path: '合同.docx', old_text: '甲方', new_text: '乙方' }), 't-doc');

    const text = root.textContent ?? '';
    expect(text).toContain('合同.docx');
    expect(text).toContain('预览没取到');
    expect(text).toContain('把「甲方」换成「乙方」');
    const go = root.querySelector('.cf-go') as HTMLButtonElement;
    expect(go.disabled).toBe(false);
    expect(go.textContent).toContain('确认处理');
  });

  it('只看不改的动作（读文字）：标只读、没有「另存为」', async () => {
    previewMock.mockResolvedValue({
      ok: true,
      action: 'read_text',
      source: '合同.docx',
      summary: '读出 合同.docx 里的文字',
      preview: ['第一段'],
      changed: 0,
      skipped: 0
    });
    const root = await mount(ask({ action: 'read_text', path: '合同.docx' }), 't-doc');

    const text = root.textContent ?? '';
    expect(text).toContain('只读');
    expect(text).not.toContain('另存为');
    expect(text).toContain('第一段');
  });

  it('没有会话号：不发请求（不拿上一个会话的号乱查），按入参把动作说清', async () => {
    const root = await mount(ask({ action: 'save_as', path: '报表.xlsx', out_label: '副本' }), undefined);

    expect(previewMock).not.toHaveBeenCalled();
    const text = root.textContent ?? '';
    expect(text).toContain('报表.xlsx');
    expect(text).toContain('原样另存');
  });
});
