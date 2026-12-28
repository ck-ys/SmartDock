import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, createSSRApp, h, nextTick } from 'vue';
import { renderToString } from 'vue/server-renderer';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import { editDiffLines } from './fileCard';
import type { WorkspaceFileContentVo, WorkspaceFileVersionVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * 写文件拍板板（2026-12-04）STEP 0 ⑥：右侧文件栏的三种样子（Q11-1 / Q13-1 / Q14-1，模拟图 q11-1 / q13-1 / q14-1）。
 *
 * 写之前：「即将写入 · 还没落盘」状态条 ＋ 将要写入的全文，底栏「写入之后才能下载、看历史版本」；
 * 写之后（当前版）：底栏「历史版本 N」「下载」；翻到旧版本：顶部「‹ 第 2 版 / 共 3 版 ›」，
 * 底栏「恢复成这版」「下载这一版」＋「写入 · 不是当前版本」。每一类都能切到「原文」。
 * 藏脚本的说明文档在页面里不出图片元素。
 *
 * @vitest-environment jsdom
 */
const MD = ['# 三张表对比', '', '| 口径 | 华东表 |', '| --- | --- |', '| 销售额 | 1,204 |', '', '## 一、口径说明', '', '- 三张表都按含税销售额统计'].join('\n');

function content(partial: Partial<WorkspaceFileContentVo> = {}): WorkspaceFileContentVo {
  return {
    path: 'compare.md',
    name: 'compare.md',
    ext: 'md',
    content: MD,
    truncated: false,
    totalBytes: 300,
    lines: 10,
    bytes: 300,
    version: 3,
    totalVersions: 3,
    current: true,
    writtenAt: Date.now(),
    ...partial
  };
}

const VERSIONS: WorkspaceFileVersionVo[] = [
  { version: 1, writtenAt: Date.now() - 3_600_000, bytes: 280, lines: 10 },
  { version: 2, writtenAt: Date.now() - 1_800_000, bytes: 290, lines: 10 },
  { version: 3, writtenAt: Date.now(), bytes: 300, lines: 10 }
];

async function html(props: Record<string, unknown> = {}): Promise<string> {
  const app = createSSRApp({ render: () => h(FilePanel, props) });
  // SSR 会把模板注释也吐出来；断言的是「用户看得见的东西」，注释里写个「下载」不算按钮
  return (await renderToString(app)).replace(/<!--[\s\S]*?-->/g, '');
}

async function mount(props: Record<string, unknown> = {}): Promise<{ host: HTMLElement; emitted: Record<string, unknown[][]> }> {
  const emitted: Record<string, unknown[][]> = {};
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({
    render: () =>
      h(FilePanel, {
        ...props,
        onClose: () => (emitted.close ??= []).push([]),
        onRestore: () => (emitted.restore ??= []).push([]),
        onDownload: () => (emitted.download ??= []).push([]),
        onVersion: (v: number) => (emitted.version ??= []).push([v]),
        onPick: (p: string) => (emitted.pick ??= []).push([p]),
        onRetry: () => (emitted.retry ??= []).push([]),
        onUpload: () => (emitted.upload ??= []).push([])
      })
  });
  app.mount(host);
  await Promise.resolve();
  return { host, emitted };
}

function text(host: HTMLElement): string {
  return host.textContent ?? '';
}

describe('文件栏：写之前（确认卡上点「查看全部内容」）', () => {
  it('状态条「即将写入 · 还没落盘」、文件名、排好版的全文；页签已收进「⋯」（Q7=3，2026-12-07）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openPending({ path: 'compare.md', action: 'write', content: MD });
    const out = await html();
    expect(out).toContain('即将写入 · 还没落盘（点「确认写入」才会写）');
    expect(out).toContain('compare.md');
    // Q7=3：常驻「预览 / 原文」页签已删——原来这里断言两个页签都在
    expect(out).not.toContain('role="tab"');
    expect(out).toContain('三张表对比');
    expect(out).toContain('收起');
  });

  it('底栏：写入之后才能下载、看历史版本；没有恢复 / 下载按钮', async () => {
    filePanel.setThread('t-panel');
    filePanel.openPending({ path: 'compare.md', action: 'write', content: MD });
    const out = await html();
    expect(out).toContain('写入之后才能下载、看历史版本');
    expect(out).toContain('本会话文件夹');
    expect(out).not.toContain('恢复成这版');
    expect(out).not.toContain('下载这一版');
    // 提示语本身就含「历史版本」四个字，所以这里断言的是没有「历史版本」按钮（不是没有这四个字）
    expect(out).not.toMatch(/<button[^>]*>历史版本/);
  });

  it('改文件：状态条是「即将修改」，正文是确认卡带来的差异行，原样显示（第二轮多审代 m4 席 P1-1）', async () => {
    filePanel.setThread('t-panel');
    // 确认卡（ConfirmCard.openFullContent）带来的就是差异行「− 原来的 / + 改成的」，不是文件全文——
    // 这条用例原来喂的是「全文 + old/new」并断言「改完以后的样子」，可生产里没有哪个调用方这么传
    filePanel.openPending({
      path: 'compare.md',
      action: 'edit',
      content: editDiffLines('总计: 1', '总计: 2').join('\n')
    });
    const out = await html();
    expect(out).toContain('即将修改 · 还没落盘');
    expect(out, '被删掉的旧行原样在').toContain('- 总计: 1');
    expect(out).toContain('+ 总计: 2');
    expect(out, '在差异行上再做一次替换，会把删掉的旧行显示成新值').not.toContain('- 总计: 2');
    // md 文件也不按排版显示：− / + 是差异记号，排成列表就看不出哪行是删、哪行是加
    expect(out).not.toMatch(/<li[^>]*>总计: 1/);
  });

  it('改文件（多行）：差异行按行原样显示，不退成「旧 → 新」一整串', async () => {
    filePanel.setThread('t-panel');
    filePanel.openPending({
      path: 'compare.md',
      action: 'edit',
      content: editDiffLines('第一行\n第二行', '第一行\n改过的第二行').join('\n')
    });
    const out = await html();
    expect(out).toContain('- 第一行\n- 第二行\n+ 第一行\n+ 改过的第二行');
    expect(out).not.toContain('→');
  });
});

describe('文件栏：写之后', () => {
  it('当前版本：右上「⋯」里有「历史版本 N」「下载」，底栏只报行数，没有状态条', async () => {
    // Q7=3（2026-12-07）：底栏的「历史版本 N」「下载」收进了预览头「⋯」——
    // 原来这条断言的是底栏两件，现在断言菜单里两件 + 底栏只留行数
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const { host } = await mount({ content: content(), versions: VERSIONS });
    const more = host.querySelector('.fp-more') as HTMLElement | null;
    expect(more, '预览头有「⋯」').not.toBeNull();
    more!.click();
    await nextTick();
    const items = Array.from(host.querySelectorAll('.fp-head .fp-menu .fp-mi')).map((e) => e.textContent?.trim() ?? '');
    expect(items).toEqual(['查看原文', '下载', '历史版本 3']);
    expect(text(host)).not.toContain('即将写入');
    expect(text(host)).not.toContain('恢复成这版');
    expect(text(host)).not.toContain('不是当前版本');
    expect(text(host)).toContain('10 行');
  });

  it('翻到旧版本：顶部「‹ 第 2 版 / 共 3 版 ›」，底栏「恢复成这版」，并明说「不是当前版本」', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md', version: 2 });
    const out = await html({
      content: content({ version: 2, current: false, writtenAt: Date.now() - 3_600_000 }),
      versions: VERSIONS
    });
    expect(out).toContain('第 2 版');
    expect(out).toContain('共 3 版');
    expect(out).toContain('恢复成这版');
    expect(out).toMatch(/写入 · 不是当前版本/);
    // Q6-1：「下载这一版」从底栏挪进历史版本弹窗（每行一个「下载」），底栏不再有它
    expect(out).not.toContain('下载这一版');
  });

  it('只有一个版本时不出现版本切换条', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const out = await html({ content: content({ version: 1, totalVersions: 1 }), versions: VERSIONS.slice(0, 1) });
    expect(out).not.toContain('共 1 版');
    expect(out).not.toContain('恢复成这版');
  });

  it('内容被截断时按「实际读到的字节」明说，并提示下载', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'big.txt' });
    const out = await html({
      content: content({
        path: 'big.txt',
        name: 'big.txt',
        ext: 'txt',
        truncated: true,
        bytes: 1024 * 1024,
        totalBytes: 50 * 1024 * 1024
      })
    });
    expect(out).toContain('只显示前 1.0 MB');
    expect(out).toContain('下载');
  });

  it('超大 Markdown 不再整份排版，按纯文本显示并说明', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'huge.md' });
    const huge = '# 标题\n' + '正文一行\n'.repeat(120_000);
    const out = await html({
      content: content({ path: 'huge.md', name: 'huge.md', ext: 'md', content: huge, bytes: huge.length, totalBytes: huge.length })
    });
    expect(out).not.toContain('class="fp-md"');
    expect(out).toContain('先按纯文本显示');
    expect(out).toContain('fp-raw');
  });

  it('超大 JSON 不建整棵树，退回纯文本', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'huge.json' });
    const huge = '{"rows":[' + '{"id":1},'.repeat(80_000) + '{}]}';
    const out = await html({
      content: content({ path: 'huge.json', name: 'huge.json', ext: 'json', content: huge, bytes: huge.length, totalBytes: huge.length })
    });
    expect(out).not.toContain('vue-json-pretty');
    expect(out).toContain('先按纯文本显示');
  });
});

describe('文件栏：藏脚本的说明文档不出图片元素', () => {
  it('正文里的 <img src=x onerror=alert(1)> 只显示成文字', async () => {
    filePanel.setThread('t-panel');
    filePanel.openPending({ path: 'x.md', action: 'write', content: '# 说明\n\n说明 <img src=x onerror=alert(1)> 结束' });
    const { host } = await mount();
    // 图标接线板 Q4（2026-12-18）：顶栏「文件」前现在是真正的文稿图标 img.fp-ic；
    // 这条守的是「正文渲染不出图片元素」——只看正文区（.fp-body），别把顶栏图标算进去
    expect(host.querySelector('.fp-body img'), '正文里没有图片元素').toBeNull();
    expect(host.querySelector('script')).toBeNull();
    expect(text(host)).toContain('说明');
    expect(text(host)).toContain('结束');
  });
});

describe('文件栏：数据表与原文', () => {
  it('csv：表头 ＋ 每页 100 行 ＋ 分页条', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: '对比明细.csv' });
    const rows = Array.from({ length: 250 }, (_, i) => `2026-10-${String((i % 28) + 1).padStart(2, '0')},华东,客户${i},${i}.5`);
    const csv = ['日期,区域,客户,金额(万元)', ...rows].join('\n');
    const { host } = await mount({ content: content({ path: '对比明细.csv', name: '对比明细.csv', ext: 'csv', content: csv }) });
    const heads = Array.from(host.querySelectorAll('th')).map((e) => e.textContent?.trim());
    expect(heads).toEqual(['日期', '区域', '客户', '金额(万元)']);
    expect(host.querySelectorAll('tbody tr')).toHaveLength(100);
    expect(text(host)).toContain('第 1–100 行 · 共 250 行');
  });

  it('引号里的逗号不切列', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'a.csv' });
    const { host } = await mount({
      content: content({ path: 'a.csv', name: 'a.csv', ext: 'csv', content: '日期,备注\n2026-01-01,"含,逗号"' })
    });
    const cells = Array.from(host.querySelectorAll('tbody tr')[0].querySelectorAll('td')).map((e) => e.textContent);
    expect(cells).toEqual(['2026-01-01', '含,逗号']);
  });

  it('json：排好版的树形', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'cfg.json' });
    const { host } = await mount({ content: content({ path: 'cfg.json', name: 'cfg.json', ext: 'json', content: '{"a":1,"b":["x","y"]}' }) });
    expect(host.querySelector('.vjs-tree'), '走 vue-json-pretty 的树').not.toBeNull();
    expect(text(host)).toContain('"a"');
    expect(text(host)).toContain('"x"');
  });

  it('「⋯」→ 查看原文 → 原地切成没有排版的原文（Q7=3：页签已删，走菜单项）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const { host } = await mount({ content: content() });
    // Q7=3（2026-12-07）：常驻「预览 / 原文」页签删掉了，同一条路径改走右上「⋯」→「查看原文」
    expect(host.querySelectorAll('[role="tab"]')).toHaveLength(0);
    (host.querySelector('.fp-more') as HTMLElement).click();
    await nextTick();
    (host.querySelector('.fp-head .fp-mi') as HTMLElement).click();
    await nextTick();
    expect(host.querySelector('pre')?.textContent).toContain('| 口径 | 华东表 |');
  });
});

describe('文件栏：「预览」页签里每一类只显示一种（2026-12-04 活体读图：md 排版结果下面又跟着一份原文）', () => {
  it('md：预览页签只有排版结果，不再跟着一份原文', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const out = await html({ content: content() });
    expect(out).toContain('class="fp-md"');
    expect(out).not.toContain('class="fp-raw"');
  });

  it('md：「查看原文」后只有原文，排版结果收起来', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const { host } = await mount({ content: content() });
    (host.querySelector('.fp-more') as HTMLElement).click();
    await nextTick();
    (host.querySelector('.fp-head .fp-mi') as HTMLElement).click();
    await nextTick();
    expect(host.querySelectorAll('.fp-raw')).toHaveLength(1);
    expect(host.querySelectorAll('.fp-md')).toHaveLength(0);
  });

  it('写之前的「即将写入」也是：预览只有排版结果', async () => {
    filePanel.setThread('t-panel');
    filePanel.openPending({ path: 'compare.md', action: 'write', content: MD });
    const out = await html();
    expect(out).toContain('class="fp-md"');
    expect(out).not.toContain('class="fp-raw"');
  });

  it('txt 与 json：预览页签照旧各只一份（原文 / 树形）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'notes.txt' });
    const txt = await html({ content: content({ path: 'notes.txt', name: 'notes.txt', ext: 'txt', content: 'plain text' }) });
    expect(txt.match(/class="fp-raw"/g)).toHaveLength(1);
    filePanel.openSaved({ path: 'cfg.json' });
    const json = await html({ content: content({ path: 'cfg.json', name: 'cfg.json', ext: 'json', content: '{"a":1}' }) });
    expect(json).not.toContain('class="fp-raw"');
  });

  it('csv：预览页签只有表格和分页条，不跟着一份原文', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'a.csv' });
    const out = await html({ content: content({ path: 'a.csv', name: 'a.csv', ext: 'csv', content: '日期,区域\n2026-01-01,华东' }) });
    expect(out).toContain('class="fp-csv"');
    expect(out).not.toContain('class="fp-raw"');
  });
});

describe('文件栏：按钮点了发生什么', () => {
  /**
   * 回归（2026-12-07 390 活体实测抓到的真缺陷）：行内「⋯ → 历史版本」是「先 emit('pick') 切文件、
   * 紧接着开弹窗」。切文件会让 watch(displayPath) 在同一 tick 跑，早先那条无条件
   * `versionsOpen = false` 把刚开的弹窗抹掉——用户点了「历史版本」只看到切到预览，弹窗不出现。
   * 修法：watch 只在「切到了另一份文件」时才收起（versionsFor 记住弹窗是给哪份文件开的）。
   */
  it('行内「⋯ → 历史版本」：切文件的同时弹窗必须开出来（切文件不许把弹窗抹掉）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openList();
    filePanel.setFiles([
      { path: 'compare.md', name: 'compare.md', ext: 'md', bytes: 300, lines: 10, version: 3, modifiedAt: Date.now() },
      { path: 'a.csv', name: 'a.csv', ext: 'csv', bytes: 10, lines: 2, version: 1, modifiedAt: Date.now() }
    ]);
    const { host } = await mount({ content: content({ path: 'a.csv', name: 'a.csv', ext: 'csv', content: 'a,b\n1,2' }), versions: VERSIONS });
    // 点第二行的行内「⋯」→「历史版本」
    (host.querySelectorAll('.fp-rowbtn')[1] as HTMLElement).click();
    await nextTick();
    const menuItems = Array.from(document.querySelectorAll('.fp-rowmenu .fp-mi'));
    expect(menuItems.map((e) => e.textContent?.trim())).toEqual(['历史版本', '下载', '重命名', '移动', '删除']);
    (menuItems[0] as HTMLElement).click();
    // 宿主会在 pick 里切文件；此处模拟宿主
    filePanel.openSaved({ path: 'a.csv' });
    await nextTick();
    await nextTick();
    const rows = Array.from(document.body.querySelectorAll('.vm-row'));
    expect(rows.length, '切文件后版本弹窗仍开着').toBe(3);
  });

  /**
   * 回归（2026-12-07 活体：Esc / × / 点遮罩三条路都关不掉弹窗）：
   * onVersionsClose 曾被误写成 watch 里那条「切了别的文件才收起」的守卫，于是三条关闭路径全部无效。
   * 这条钉住「弹窗开着时点 × 必须真的关掉」。
   */
  it('历史版本弹窗点「×」必须真的关掉（三条关闭路径都要有效）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const { host } = await mount({ content: content(), versions: VERSIONS });
    (host.querySelector('.fp-more') as HTMLElement).click();
    await nextTick();
    (Array.from(host.querySelectorAll('.fp-head .fp-mi')).find((b) => b.textContent?.includes('历史版本')) as HTMLElement).click();
    await nextTick();
    expect(document.body.querySelectorAll('.vm-scrim'), '弹窗先开着').toHaveLength(1);
    (document.body.querySelector('.vm-x') as HTMLElement).click();
    await nextTick();
    expect(document.body.querySelectorAll('.vm-scrim'), '点 × 之后弹窗必须关掉').toHaveLength(0);
  });

  it('点「收起」→ close', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const { host, emitted } = await mount({ content: content() });
    (host.querySelector('.fp-close') as HTMLElement).click();
    expect(emitted.close).toHaveLength(1);
  });

  it('旧版本上点「恢复成这版」→ restore；历史版本弹窗里点「下载」→ versionDownload', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md', version: 2 });
    const { host, emitted } = await mount({
      content: content({ version: 2, current: false }),
      versions: VERSIONS,
      onVersionDownload: (v: number) => (emitted.versionDownload ??= []).push([v])
    });
    (Array.from(host.querySelectorAll('button')).find((b) => b.textContent?.includes('恢复成这版')) as HTMLElement).click();
    expect(emitted.restore).toHaveLength(1);
    // Q6-1（2026-12-07）：底栏的「下载这一版」已删；下载某一版在历史版本弹窗里，每行一个「下载」
    expect(Array.from(host.querySelectorAll('.fp-foot button')).some((b) => b.textContent?.includes('下载这一版'))).toBe(false);
    (host.querySelector('.fp-more') as HTMLElement).click();
    await nextTick();
    (Array.from(host.querySelectorAll('.fp-head .fp-mi')).find((b) => b.textContent?.includes('历史版本')) as HTMLElement).click();
    await nextTick();
    // 版本弹窗是 Teleport 到 body 的，不在 host 里
    const rows = Array.from(document.body.querySelectorAll('.vm-row'));
    expect(rows.length, '弹窗列出版本').toBe(3);
    // 版本 2 不是当前版：那行有「恢复成这版」+「下载」
    const row2 = rows.find((r) => r.textContent?.includes('第 2 版'))!;
    (Array.from(row2.querySelectorAll('button')).find((b) => b.textContent?.trim() === '下载') as HTMLElement).click();
    expect(emitted.versionDownload).toEqual([[2]]);
  });

  it('版本切换条：‹ 往旧翻 › 往新翻，到头就点不动', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md', version: 2 });
    const { host, emitted } = await mount({ content: content({ version: 2, current: false }), versions: VERSIONS });
    const prev = host.querySelector('.fp-vprev') as HTMLButtonElement;
    const next = host.querySelector('.fp-vnext') as HTMLButtonElement;
    expect(prev.disabled).toBe(false);
    expect(next.disabled).toBe(false);
    prev.click();
    next.click();
    expect(emitted.version).toEqual([[1], [3]]);
    filePanel.openSaved({ path: 'compare.md', version: 1 });
    await Promise.resolve();
    expect((host.querySelector('.fp-vprev') as HTMLButtonElement).disabled).toBe(true);
    filePanel.openSaved({ path: 'compare.md', version: 3 });
    await Promise.resolve();
    expect((host.querySelector('.fp-vnext') as HTMLButtonElement).disabled).toBe(true);
  });

  it('标题栏「▤ 文件」进来是清单，点一个文件才显示内容', async () => {
    filePanel.setThread('t-panel');
    filePanel.openList();
    filePanel.setFiles([
      { path: 'compare.md', name: 'compare.md', ext: 'md', bytes: 300, lines: 10, version: 3, modifiedAt: Date.now() },
      { path: 'a.csv', name: 'a.csv', ext: 'csv', bytes: 10, lines: 2, version: 1, modifiedAt: Date.now() }
    ]);
    const { host, emitted } = await mount();
    const rows = Array.from(host.querySelectorAll('.fp-item'));
    expect(rows.map((r) => r.textContent)).toEqual([expect.stringContaining('compare.md'), expect.stringContaining('a.csv')]);
    (rows[0] as HTMLElement).click();
    expect(emitted.pick).toEqual([['compare.md']]);
  });
});

describe('文件栏：清单在读取 / 没加载出来（多审 3 席 P2-1）', () => {
  // 全局单例会留着上一条用例的清单 / 开合状态，每条用例先清掉
  beforeEach(() => {
    filePanel.setThread('t-panel');
    filePanel.clear();
  });

  it('清单还没回来：显示「正在读取」，不谎称「还没有文件」', async () => {
    filePanel.openList();
    const { host } = await mount();
    expect(text(host)).toContain('正在读取');
    expect(text(host)).not.toContain('本会话还没有文件');
  });

  it('清单没加载出来：显示后端写的原因 ＋「重试」，不谎称「还没有文件」；点重试发 retry', async () => {
    filePanel.openList();
    filePanel.state.listError = '会话不存在或无权访问';
    const { host, emitted } = await mount();
    expect(text(host)).toContain('会话不存在或无权访问');
    expect(text(host)).toContain('重试');
    expect(text(host)).not.toContain('本会话还没有文件');
    (host.querySelector('.fp-retry') as HTMLElement).click();
    expect(emitted.retry).toHaveLength(1);
  });

  it('加载成功且确实没有文件：才说「本会话还没有文件」，并给出「上传附件」主按钮 emit upload', async () => {
    filePanel.setThread('t-panel');
    filePanel.openList();
    filePanel.setFiles([]);
    const { host, emitted } = await mount();
    expect(text(host)).toContain('本会话还没有文件');
    expect(text(host)).toContain('让助手在对话里新建');
    expect(text(host)).not.toContain('正在读取');
    expect(host.querySelector('.fp-retry')).toBeNull();
    const upload = host.querySelector('.fp-upload-btn') as HTMLButtonElement;
    expect(upload).not.toBeNull();
    expect(upload.textContent).toContain('上传附件');
    upload.click();
    expect(emitted.upload).toEqual([[]]);
  });

  it('沙箱状态不再占文件面板整行（收进宿主页签栏）', async () => {
    filePanel.setThread('t-panel');
    filePanel.openList();
    filePanel.setFiles([
      { path: 'compare.md', name: 'compare.md', ext: 'md', bytes: 300, lines: 10, version: 3, modifiedAt: Date.now() }
    ]);
    const { host } = await mount();
    expect(host.querySelector('.fp-sandbox-line')).toBeNull();
  });
});

describe('文件栏：重复点同一个文件只聚焦（多审 4 席 S4-02）', () => {
  it('正文滚到下面时再点同一个文件：滚回顶部、文件名闪一下；面板不重开', async () => {
    filePanel.setThread('t-panel');
    filePanel.openSaved({ path: 'compare.md' });
    const openCount = filePanel.state.openCount;
    const { host } = await mount({ content: content() });
    const body = host.querySelector('.fp-body') as HTMLElement;
    body.scrollTop = 480;

    filePanel.openSaved({ path: 'compare.md' });
    await nextTick();

    expect(body.scrollTop).toBe(0);
    expect(host.querySelector('.fp-name')?.classList.contains('is-flash')).toBe(true);
    expect(filePanel.state.openCount).toBe(openCount);
  });

  it('闪一下会自己灭（不是一直亮着）', async () => {
    vi.useFakeTimers();
    try {
      filePanel.setThread('t-panel');
      filePanel.openSaved({ path: 'compare.md' });
      const { host } = await mount({ content: content() });
      filePanel.openSaved({ path: 'compare.md' });
      await nextTick();
      expect(host.querySelector('.fp-name')?.classList.contains('is-flash')).toBe(true);
      vi.advanceTimersByTime(1200);
      await nextTick();
      expect(host.querySelector('.fp-name')?.classList.contains('is-flash')).toBe(false);
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('文件栏：多审二轮（2026-12-05，第 2 席 S2-2）', () => {
  beforeEach(() => {
    filePanel.setThread('t-panel');
    filePanel.clear();
  });

  it('面板停在「即将写入」上：宿主带来的旧「读取失败」/「正在读取」不显示，正文是将要写入的全文', async () => {
    // 正文区是「错误 > 正在读取 > 内容」，而且「即将写入」和「已落盘」共用它——
    // 宿主没清干净的上一个文件的状态，不许盖住确认卡「查看全部内容」要给人看的全文
    filePanel.openPending({ path: 'compare.md', action: 'write', content: '# 即将写入的草稿\n这一段还没落盘。' });
    const out = await html({ content: null, loading: true, error: '读取失败，请稍后再试' });

    expect(out).toContain('即将写入的草稿');
    expect(out).not.toContain('读取失败');
    expect(out).not.toContain('正在读取');
    expect(out).toContain('写入之后才能下载、看历史版本');
  });

  it('已落盘的文件读失败：显示失败原因，底栏空着（没有上一个文件留下的行数和按钮）', async () => {
    filePanel.openSaved({ path: 'b.md' });
    const out = await html({ content: null, loading: false, error: 'b 读不出来' });

    expect(out).toContain('b 读不出来');
    expect(out).not.toContain('历史版本');
    expect(out).not.toContain('下载');
  });
});
