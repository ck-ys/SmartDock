import { beforeEach, describe, expect, it } from 'vitest';
import { createApp, createSSRApp, h, nextTick, provide, ref } from 'vue';
import { renderToString } from 'vue/server-renderer';
import ConfirmCard from './ConfirmCard.vue';
import { FILE_PANEL_HOST, filePanel } from './filePanel';
import type { HitlAsk } from './useAssistant';

/**
 * 写文件拍板板（2026-12-04）STEP 0 ③：确认卡「文件写入」卡型的渲染断言（Q5-1 / Q7-1）。
 *
 * 卡面按板上的模拟图（q5-1）：标题「确认写入文件？」＋ 标签（新建 / 修改）＋ 文件行（名字、行数、大小、
 * 位置「本会话文件夹」）＋ 内容预览（前 6 行 ＋「查看全部内容」）＋ 留底说明 ＋「取消 / 确认写入」；
 * 「本会话内同类操作不再逐次确认」对写文件关掉（灰掉、点不动）。
 *
 * 用 SSR 出 HTML 断言文案与结构；点按钮的行为用 jsdom 挂载后真点。
 *
 * @vitest-environment jsdom
 */
const LONG = Array.from({ length: 10 }, (_, i) => `第 ${i + 1} 行内容`).join('\n');
const SHORT = ['# 三张表对比', '', '| 口径 | 华东表 |', '| --- | --- |', '| 销售额 | 1,204 |'].join('\n');

function ask(toolName: string, toolInput: Record<string, unknown>): HitlAsk {
  return {
    interruptId: 't1:call-1',
    pendingIds: ['t1:call-1'],
    toolName,
    toolInput,
    cardState: 'pending'
  };
}

async function html(a: HitlAsk): Promise<string> {
  const app = createSSRApp({ render: () => h(ConfirmCard, { ask: a }) });
  return renderToString(app);
}

/** 往「会话文件清单」里放假数据：确认卡据此显示新建 / 修改；并把「文件栏宿主在场」打开
 *  （没有宿主的壳层抽屉里，「查看全部内容」走本地弹层，不是这条路径） */
function seedFiles(paths: string[]) {
  filePanel.setHosted(true);
  filePanel.setThread('t-confirm');
  filePanel.setFiles(
    paths.map((path) => ({ path, name: path, ext: 'md', bytes: 20, lines: 2, version: 1, modifiedAt: Date.now() }))
  );
}

describe('确认卡：写文件', () => {
  it('卡面有标题、新建标签、文件行、预览前 6 行、查看全部内容、留底说明、两个按钮', async () => {
    seedFiles(['other.md']);
    const out = await html(ask('write_file', { path: 'compare.md', content: LONG }));

    expect(out).toContain('确认写入文件？');
    expect(out).toContain('新建');
    expect(out).toContain('compare.md');
    expect(out).toContain('10 行');
    expect(out).toContain('位置：本会话文件夹');
    expect(out).toContain('预览 · 前 6 行（共 10 行）');
    expect(out).toContain('查看全部内容');
    expect(out).toContain('写入前自动留底：如果是覆盖已有文件，可一键恢复上一版');
    expect(out).toContain('取消');
    expect(out).toContain('确认写入');
    expect(out).toContain('第 1 行内容');
    expect(out).toContain('第 6 行内容');
    expect(out).not.toContain('第 7 行内容'); // 预览只给前 6 行，全文点「查看全部内容」
    expect(out).not.toContain('这个操作会修改真实数据'); // 不再是一句兜底话的通用卡
  });

  it('文件已经存在 → 标签是「修改」', async () => {
    seedFiles(['compare.md']);
    const out = await html(ask('write_file', { path: 'compare.md', content: SHORT }));
    expect(out).toContain('修改');
    expect(out).not.toContain('>新建<');
    // 不足 6 行时预览就是全文，行数照实
    expect(out).toContain('预览 · 全文（共 5 行）');
  });

  it('改文件卡：标签「修改」，预览显示改哪里（删掉的 / 加上的）', async () => {
    seedFiles(['compare.md']);
    const out = await html(
      ask('edit_file', { path: 'compare.md', old_text: '销售额下降', new_text: '销售额上升' })
    );
    expect(out).toContain('确认写入文件？');
    expect(out).toContain('修改');
    expect(out).toContain('- 销售额下降');
    expect(out).toContain('+ 销售额上升');
    expect(out).toContain('查看全部内容');
  });

  it('「本会话内同类操作不再逐次确认」对写文件是关掉的（灰掉、点不动）', async () => {
    seedFiles([]);
    const out = await html(ask('write_file', { path: 'a.md', content: 'x' }));
    const remember = out.match(/<label[^>]*>(<input[^>]*>)\s*本会话内同类操作不再逐次确认/);
    expect(remember, '应该有这一行').not.toBeNull();
    expect(remember![1]).toMatch(/\bdisabled\b/);
    // 留底说明那一行只是说明（自动留底），不是可勾选项
    const backup = out.match(/<label[^>]*>(<input[^>]*>)\s*写入前自动留底/);
    expect(backup, '应该有留底说明').not.toBeNull();
    expect(backup![1]).toMatch(/\bdisabled\b/);
  });

  it('列目录走通用卡（只读、不改东西），文案是人话', async () => {
    seedFiles([]);
    const out = await html(ask('list_files', {}));
    expect(out).toContain('确认要列出本会话的文件吗');
    expect(out).not.toContain('确认写入文件？');
    expect(out).toContain('只读');
  });
});

describe('确认卡：标签不猜（写文件落地二轮多审 2026-12-05，第 2 席 S2-3）', () => {
  function tagOf(out: string): string {
    const m = out.match(/<span class="fc-tag[^"]*"[^>]*>([^<]*)<\/span>/);
    expect(m, '卡上应该有标签').not.toBeNull();
    return m![1];
  }

  it('清单没加载出来（加载失败 / 还没回来）：write_file 的标签说「写入」——不说新建也不说修改', async () => {
    filePanel.setHosted(true);
    filePanel.setThread('t-confirm');
    // 盘上其实有这个文件（上一条用例留下的清单）：但清单这一次没加载成功，不许拿旧清单当依据
    filePanel.state.listLoaded = false; // 不知道这个文件在不在

    const out = await html(ask('write_file', { path: 'compare.md', content: SHORT }));

    expect(tagOf(out)).toBe('写入');
  });

  it('清单加载成功：有这个文件说「修改」，没有说「新建」（原有两态不变）', async () => {
    seedFiles(['compare.md']);
    expect(tagOf(await html(ask('write_file', { path: 'compare.md', content: SHORT })))).toBe('修改');
    expect(tagOf(await html(ask('write_file', { path: 'brand-new.md', content: SHORT })))).toBe('新建');
  });

  it('改文件（edit_file）改的就是已有文件：清单没加载出来也说「修改」', async () => {
    filePanel.setHosted(true);
    filePanel.setThread('t-confirm');
    // 清空清单再标成「没加载成功」：这时「文件在不在」不知道——「修改」只能来自「它本来就是改文件」
    filePanel.setFiles([]);
    filePanel.state.listLoaded = false;

    const out = await html(ask('edit_file', { path: 'compare.md', old_text: '销售额下降', new_text: '销售额上升' }));

    expect(filePanel.state.files.some((f) => f.path === 'compare.md'), '前提：清单里没有这个文件').toBe(false);
    expect(tagOf(out)).toBe('修改');
  });
});

describe('确认卡：点按钮时发生什么', () => {
  async function mount(a: HitlAsk): Promise<{ root: HTMLElement; emitted: unknown[][] }> {
    seedFiles([]);
    const emitted: unknown[][] = [];
    const host = document.createElement('div');
    document.body.appendChild(host);
    const app = createApp({
      render: () => h(ConfirmCard, { ask: a, onResolve: (...args: unknown[]) => emitted.push(args) })
    });
    app.mount(host);
    await Promise.resolve();
    return { root: host, emitted };
  }

  it('点「确认写入」→ 同意，且不带「本会话不再确认」', async () => {
    const { root, emitted } = await mount(ask('write_file', { path: 'a.md', content: 'x' }));
    (root.querySelector('.cf-go') as HTMLElement).click();
    expect(emitted).toEqual([[true, false, undefined]]);
  });

  it('点「取消」→ 拒绝', async () => {
    const { root, emitted } = await mount(ask('write_file', { path: 'a.md', content: 'x' }));
    (root.querySelector('.cf-cancel') as HTMLElement).click();
    expect(emitted[0][0]).toBe(false);
  });

  it('点「查看全部内容」→ 文件栏打开，显示将要写入的全文', async () => {
    const { root } = await mount(ask('write_file', { path: 'compare.md', content: LONG }));
    (root.querySelector('.fc-link') as HTMLElement).click();
    expect(filePanel.state.open).toBe(true);
    expect(filePanel.state.mode).toBe('pending');
    expect(filePanel.state.pending).toMatchObject({ path: 'compare.md', action: 'write', content: LONG });
    // 带上卡的编号：卡收尾（取消 / 失败）时文件栏据此知道「这张卡没写成」
    expect(filePanel.state.pending?.interruptId).toBe('t1:call-1');
  });
});

describe('确认卡：多审回修（2026-12-04，第 4 席 S4-05 / S4-10）', () => {
  // 全局单例与 document.body 都会留着上一条用例的东西（开着的右栏、挂着的弹层）
  beforeEach(() => {
    filePanel.close();
    document.body.innerHTML = '';
  });
  /** 挂一个 ask 可换的确认卡（同一个组件实例：上一张卡勾过的勾选不会被重置） */
  async function mountSwappable(first: HitlAsk): Promise<{ root: HTMLElement; emitted: unknown[][]; swap: (next: HitlAsk) => void }> {
    seedFiles([]);
    const emitted: unknown[][] = [];
    const host = document.createElement('div');
    document.body.appendChild(host);
    const current = ref(first);
    const app = createApp({
      render: () => h(ConfirmCard, { ask: current.value, onResolve: (...args: unknown[]) => emitted.push(args) })
    });
    app.mount(host);
    await Promise.resolve();
    return {
      root: host,
      emitted,
      swap: async (next) => {
        current.value = next;
        await nextTick();
      }
    };
  }

  /** 挂一张卡；provide 决定这棵组件树里有没有文件栏宿主（不传=没人 provide，看全局标记） */
  async function mountOne(a: HitlAsk, hostFlag?: boolean): Promise<{ root: HTMLElement; emitted: unknown[][] }> {
    seedFiles([]);
    const emitted: unknown[][] = [];
    const host = document.createElement('div');
    document.body.appendChild(host);
    const app = createApp({
      setup() {
        if (hostFlag !== undefined) {
          provide(FILE_PANEL_HOST, hostFlag);
        }
        return () => h(ConfirmCard, { ask: a, onResolve: (...args: unknown[]) => emitted.push(args) });
      }
    });
    app.mount(host);
    await Promise.resolve();
    return { root: host, emitted };
  }

  it('上一张通用卡勾过「本会话不再确认」，同一个组件实例换成写文件卡：确认仍不带 remember（文件分支真的在起作用）', async () => {
    const generic: HitlAsk = { interruptId: 't1:call-0', pendingIds: ['t1:call-0'], toolName: 'confirm_export', toolInput: {}, cardState: 'pending' };
    const { root, emitted, swap } = await mountSwappable(generic);
    const box = root.querySelector('label.cbx input[type=checkbox]') as HTMLInputElement;
    box.click();
    await Promise.resolve();
    expect(box.checked).toBe(true);

    await swap(ask('write_file', { path: 'a.md', content: 'x' }));
    (root.querySelector('.cf-go') as HTMLElement).click();

    // 通用分支会把勾选状态原样带出去（[true, true, undefined]）；文件分支一律不带
    expect(emitted).toEqual([[true, false, undefined]]);
  });

  it('对照：留在通用卡上确认，勾了就带 remember（上一条不是「勾选根本没生效」）', async () => {
    const generic: HitlAsk = { interruptId: 't1:call-0', pendingIds: ['t1:call-0'], toolName: 'confirm_export', toolInput: {}, cardState: 'pending' };
    const { root, emitted } = await mountSwappable(generic);
    (root.querySelector('label.cbx input[type=checkbox]') as HTMLInputElement).click();
    await Promise.resolve();
    (root.querySelector('.cf-go') as HTMLElement).click();
    expect(emitted).toEqual([[true, true, undefined]]);
  });

  it('没有文件栏宿主（壳层抽屉，没人 provide、全局 hosted=false）：「查看全部内容」开本地弹层显示全文，不开右栏', async () => {
    const { root } = await mountOne(ask('write_file', { path: 'compare.md', content: LONG }));
    filePanel.setHosted(false);
    (root.querySelector('.fc-link') as HTMLElement).click();
    await nextTick();
    await nextTick();

    expect(filePanel.state.open).toBe(false);
    const full = document.body.querySelector('.fc-full');
    expect(full, '弹层里的全文').not.toBeNull();
    expect(full?.textContent).toBe(LONG);
  });

  it('抽屉开在会话页上面（页面底下挂着宿主，全局 hosted=true）：抽屉里的卡仍走本地弹层', async () => {
    const { root } = await mountOne(ask('write_file', { path: 'compare.md', content: LONG }), false); // 壳层抽屉声明：我这棵树里没有文件栏
    expect(filePanel.state.hosted).toBe(true);
    (root.querySelector('.fc-link') as HTMLElement).click();
    await nextTick();
    await nextTick();

    expect(filePanel.state.open).toBe(false);
    expect(document.body.querySelector('.fc-full')?.textContent).toBe(LONG);
  });

  it('工作台里的卡（provide 了宿主）：「查看全部内容」开右栏，不开弹层', async () => {
    const { root } = await mountOne(ask('write_file', { path: 'compare.md', content: LONG }), true);
    (root.querySelector('.fc-link') as HTMLElement).click();
    await nextTick();

    expect(filePanel.state.open).toBe(true);
    expect(filePanel.state.mode).toBe('pending');
    expect(document.body.querySelector('.fc-full')).toBeNull();
  });
});
