// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, type App } from 'vue';

const subagentApi = vi.hoisted(() => ({
  getSubagentDefs: vi.fn(),
  getSubagentOptions: vi.fn(),
  createSubagentDef: vi.fn(),
  updateSubagentDef: vi.fn(),
  toggleSubagentDef: vi.fn(),
  deleteSubagentDef: vi.fn(),
  overrideSubagentDef: vi.fn(),
  getSubagentBehavior: vi.fn(),
  saveSubagentBehavior: vi.fn(),
  getSubagentRuns: vi.fn(),
  getSubagentRunEvents: vi.fn(),
  stopSubagentRun: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);

const ep = vi.hoisted(() => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  ElMessageBox: { confirm: vi.fn() }
}));
vi.mock('element-plus', () => ep);

import SettingsSubagentList from './SettingsSubagentList.vue';

const DEF_DOC = {
  id: 101,
  slug: 'doc-reader',
  name: '读文档',
  color: '#2f5fd0',
  modelConfigId: 9,
  modelName: 'deepseek/v4.1-flash',
  thinkTier: 'balanced',
  description: '读上传的文档，提炼字段与口径',
  toolsMode: 'custom',
  allowedTools: ['read_file', 'grep_files', 'glob_files'],
  systemPrompt: '你是文档提取助手',
  injectConventions: false,
  enabled: true,
  builtin: false,
  sort: 1,
  canEdit: true
};

const DEF_WEEKLY = {
  ...DEF_DOC,
  id: 102,
  slug: 'weekly',
  name: '周报写手',
  color: '#0891b2',
  modelConfigId: null,
  modelName: null,
  thinkTier: null,
  description: '按模板写周报',
  allowedTools: ['read_file', 'write_file'],
  enabled: false
};

const DEF_BUILTIN = {
  ...DEF_DOC,
  id: 201,
  slug: 'general-purpose',
  name: '通用执行',
  color: '#2f5fd0',
  modelConfigId: null,
  modelName: null,
  thinkTier: null,
  description: '多步研究与执行；可使用全部可用工具',
  toolsMode: 'all',
  allowedTools: [],
  systemPrompt: '你是子智能体，只完成交给你的任务',
  builtin: true,
  sort: 0
};

const OPTIONS = {
  models: [{ configId: 9, modelName: 'deepseek/v4.1-flash', provider: 'deepseek', label: 'deepseek/v4.1-flash' }],
  tools: [
    { name: 'read_file', label: '读文件', group: 'read' },
    { name: 'grep_files', label: '按内容搜', group: 'read' },
    { name: 'glob_files', label: '按名字找', group: 'read' },
    { name: 'list_files', label: '列目录', group: 'read' },
    { name: 'read_attachment', label: '读附件', group: 'read' },
    { name: 'write_file', label: '写文件', group: 'write' },
    { name: 'edit_file', label: '改文件', group: 'write' },
    { name: 'web_search', label: '联网搜索', group: 'web' }
  ]
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(SettingsSubagentList, { scope: 'personal', scopeEpoch: 1, canEdit: true, ...props })
  });
  app.mount(host);
  await flush();
  return host;
}

function row(root: HTMLElement, slug: string): HTMLElement {
  return root.querySelector(`.sa-row[data-slug="${slug}"]`) as HTMLElement;
}

function setInput(el: HTMLInputElement | HTMLTextAreaElement, value: string): void {
  el.value = value;
  el.dispatchEvent(new Event('input', { bubbles: true }));
}

function setSelect(el: HTMLSelectElement, value: string): void {
  el.value = value;
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

beforeEach(() => {
  vi.clearAllMocks();
  subagentApi.getSubagentDefs.mockResolvedValue({ custom: [{ ...DEF_DOC }, { ...DEF_WEEKLY }], builtin: [{ ...DEF_BUILTIN }] });
  subagentApi.getSubagentOptions.mockResolvedValue(OPTIONS);
  subagentApi.toggleSubagentDef.mockResolvedValue(null);
  subagentApi.overrideSubagentDef.mockResolvedValue(null);
  subagentApi.createSubagentDef.mockImplementation(async (bo: Record<string, unknown>) => ({
    ...DEF_DOC,
    ...bo,
    id: 999,
    builtin: false
  }));
  subagentApi.updateSubagentDef.mockImplementation(async (id: number | string, bo: Record<string, unknown>) => ({
    ...DEF_DOC,
    ...bo,
    id
  }));
  subagentApi.deleteSubagentDef.mockResolvedValue(undefined);
  ep.ElMessageBox.confirm.mockResolvedValue('confirm');
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('SettingsSubagentList：列表、只读与编辑表单', () => {
  it('管理员：并行加载 defs + options，按本租户自定义 / 内置分组展示，行内模型/档/开关/删除齐备', async () => {
    const root = await mount();
    expect(subagentApi.getSubagentDefs).toHaveBeenCalledTimes(1);
    expect(subagentApi.getSubagentOptions).toHaveBeenCalledTimes(1);
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('本租户自定义 · 2');
    expect(text).toContain('内置子智能体 · 1');
    expect(text).toContain('读文档');
    expect(text).toContain('3 个工具');
    expect(text).toContain('通用执行');
    expect(text).toContain('全部工具');
    expect(root.querySelector('.sa-badge')).toBeNull();
    expect(root.querySelector('.sa-group-note')).toBeNull();
    expect(text).not.toContain('ZCode');
    expect(text).not.toContain('本仓');
    expect(text).not.toContain('管理员可编辑');
    expect(text).not.toContain('只读，仅可覆盖');
    const builtinTop = (row(root, 'general-purpose').querySelector('.sa-top')?.textContent ?? '').replace(/\s+/g, ' ').trim();
    expect(builtinTop).not.toMatch(/(^|\s)内置(\s|$)/);
    expect(root.querySelector('.sa-new-btn')).not.toBeNull();
    expect(root.querySelectorAll('.sa-row-del')).toHaveLength(2);
    expect(row(root, 'general-purpose').querySelector('.sa-row-del')).toBeNull();
    expect(row(root, 'doc-reader').querySelector('.sa-switch')?.getAttribute('aria-checked')).toBe('true');
    expect(row(root, 'weekly').querySelector('.sa-switch')?.getAttribute('aria-checked')).toBe('false');
  });

  it('成员只读：不显示顶部作用域/角色徽标，隐藏新建/删除/保存，输入与开关禁用', async () => {
    const root = await mount({ canEdit: false });
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('只读');
    expect(root.querySelector('.sa-badge')).toBeNull();
    expect(root.querySelector('.sa-group-note')).toBeNull();
    expect(text).not.toContain('只读，仅可覆盖');
    expect(text).not.toContain('需要调整请联系管理员');
    expect(root.querySelector('.sa-new-btn')).toBeNull();
    expect(root.querySelector('.sa-row-del')).toBeNull();
    const switches = Array.from(root.querySelectorAll<HTMLButtonElement>('.sa-switch'));
    expect(switches.length).toBe(3);
    expect(switches.every((b) => b.disabled)).toBe(true);
    const selects = Array.from(root.querySelectorAll<HTMLSelectElement>('.sa-controls select'));
    expect(selects.length).toBeGreaterThan(0);
    expect(selects.every((s) => s.disabled)).toBe(true);

    (row(root, 'doc-reader').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    const nameInput = root.querySelector('.sa-name-input') as HTMLInputElement;
    expect(nameInput).not.toBeNull();
    expect(nameInput.disabled).toBe(true);
    expect((root.querySelector('.sa-prompt-input') as HTMLTextAreaElement).disabled).toBe(true);
    expect(root.querySelector('.sa-save')).toBeNull();
    expect(root.querySelector('.sa-form-del')).toBeNull();
  });

  it('搜索框按名称过滤两个分组', async () => {
    const root = await mount();
    const search = root.querySelector('.sa-search-input') as HTMLInputElement;
    setInput(search, '周报');
    await flush();
    expect(root.querySelectorAll('.sa-row')).toHaveLength(1);
    expect(root.textContent).toContain('周报写手');
    expect(root.textContent).not.toContain('通用执行');
    setInput(search, '不存在');
    await flush();
    expect(root.textContent).toContain('没有匹配');
  });

  it('新建：空名称校验拦截，不发请求；填全后 POST，不带 slug，成功提示「已保存，下一次派活生效」', async () => {
    const root = await mount();
    (root.querySelector('.sa-new-btn') as HTMLButtonElement).click();
    await flush();
    (root.querySelector('.sa-save') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.sa-form-error')?.textContent).toContain('请填写名称');
    expect(subagentApi.createSubagentDef).not.toHaveBeenCalled();

    setInput(root.querySelector('.sa-name-input') as HTMLInputElement, '翻译助手');
    const colorGreen = Array.from(root.querySelectorAll<HTMLButtonElement>('.sa-color-opt')).find((b) =>
      (b.getAttribute('aria-label') ?? '').includes('绿')
    );
    colorGreen!.click();
    setInput(root.querySelector('.sa-desc-input') as HTMLInputElement, '中英互译');
    setSelect(root.querySelector('.sa-tools-mode') as HTMLSelectElement, 'custom');
    await flush();
    const checks = Array.from(root.querySelectorAll<HTMLInputElement>('.sa-tool-check input[type="checkbox"]'));
    expect(checks).toHaveLength(8);
    checks[0].click();
    await flush();
    setInput(root.querySelector('.sa-prompt-input') as HTMLTextAreaElement, '你是翻译助手');
    (root.querySelector('.sa-save') as HTMLButtonElement).click();
    await flush();

    expect(subagentApi.createSubagentDef).toHaveBeenCalledTimes(1);
    const bo = subagentApi.createSubagentDef.mock.calls[0][0];
    expect(bo).toMatchObject({
      name: '翻译助手',
      color: '#1f8a5b',
      description: '中英互译',
      toolsMode: 'custom',
      allowedTools: ['read_file'],
      systemPrompt: '你是翻译助手',
      injectConventions: false,
      enabled: true,
      modelConfigId: null,
      thinkTier: null
    });
    expect('slug' in bo).toBe(false);
    expect(ep.ElMessage.success).toHaveBeenCalledWith('已保存，下一次派活生效');
  });

  it('编辑自定义：PUT 带 id + slug；失败显示人话错误，成功后提示保存', async () => {
    const root = await mount();
    (row(root, 'doc-reader').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    setInput(root.querySelector('.sa-name-input') as HTMLInputElement, '读文档2');
    subagentApi.updateSubagentDef.mockRejectedValueOnce(new Error('名称撞车了'));
    (root.querySelector('.sa-save') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.sa-form-error')?.textContent).toContain('名称撞车了');
    expect(ep.ElMessage.success).not.toHaveBeenCalled();

    subagentApi.updateSubagentDef.mockResolvedValueOnce({ ...DEF_DOC, name: '读文档2' });
    (root.querySelector('.sa-save') as HTMLButtonElement).click();
    await flush();
    expect(subagentApi.updateSubagentDef).toHaveBeenCalledWith(101, expect.objectContaining({ slug: 'doc-reader', name: '读文档2' }));
    expect(ep.ElMessage.success).toHaveBeenCalledWith('已保存，下一次派活生效');
  });

  it('内置行：仅模型/推理档/启用可改，其余禁用并给出说明；表单无删除按钮', async () => {
    const root = await mount();
    (row(root, 'general-purpose').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.sa-builtin-note')?.textContent).toContain('内置子智能体只能修改模型、推理档和启用状态');
    expect((root.querySelector('.sa-name-input') as HTMLInputElement).disabled).toBe(true);
    expect((root.querySelector('.sa-prompt-input') as HTMLTextAreaElement).disabled).toBe(true);
    expect((root.querySelector('.sa-color-opt') as HTMLButtonElement).disabled).toBe(true);
    expect((root.querySelector('.sa-form-model') as HTMLSelectElement).disabled).toBe(false);
    expect((root.querySelector('.sa-form-tier') as HTMLSelectElement).disabled).toBe(false);
    expect((root.querySelector('.sa-enabled-switch') as HTMLButtonElement).disabled).toBe(false);
    expect(root.querySelector('.sa-form-del')).toBeNull();

    setSelect(root.querySelector('.sa-form-tier') as HTMLSelectElement, 'deep');
    setInput(root.querySelector('.sa-name-input') as HTMLInputElement, '改不动的名字');
    subagentApi.updateSubagentDef.mockResolvedValueOnce({ ...DEF_BUILTIN, thinkTier: 'deep' });
    (root.querySelector('.sa-save') as HTMLButtonElement).click();
    await flush();
    expect(subagentApi.updateSubagentDef).toHaveBeenCalledWith(201, expect.objectContaining({ name: '通用执行', thinkTier: 'deep' }));
  });

  it('行内开关：先切再 POST toggle，失败回滚并显示行内错误', async () => {
    const root = await mount();
    const sw = row(root, 'doc-reader').querySelector('.sa-switch') as HTMLButtonElement;
    subagentApi.toggleSubagentDef.mockRejectedValueOnce(new Error('开关保存失败'));
    sw.click();
    await flush();
    expect(subagentApi.toggleSubagentDef).toHaveBeenCalledWith(101, false);
    expect(sw.getAttribute('aria-checked')).toBe('true');
    expect(row(root, 'doc-reader').querySelector('.sa-row-error')?.textContent).toContain('开关保存失败');

    subagentApi.toggleSubagentDef.mockResolvedValueOnce(null);
    sw.click();
    await flush();
    expect(subagentApi.toggleSubagentDef).toHaveBeenLastCalledWith(101, false);
    expect(sw.getAttribute('aria-checked')).toBe('false');
  });

  it('行内模型/推理档：走 PUT override；失败回滚并显示行内错误', async () => {
    const root = await mount();
    const tier = row(root, 'doc-reader').querySelector('.sa-tier-select') as HTMLSelectElement;
    subagentApi.overrideSubagentDef.mockRejectedValueOnce(new Error('推理档不可用'));
    setSelect(tier, 'deep');
    await flush();
    expect(subagentApi.overrideSubagentDef).toHaveBeenCalledWith(101, { modelConfigId: '9', thinkTier: 'deep' });
    expect(tier.value).toBe('balanced');
    expect(row(root, 'doc-reader').querySelector('.sa-row-error')?.textContent).toContain('推理档不可用');

    subagentApi.overrideSubagentDef.mockResolvedValueOnce(null);
    setSelect(tier, 'fast');
    await flush();
    expect(subagentApi.overrideSubagentDef).toHaveBeenLastCalledWith(101, { modelConfigId: '9', thinkTier: 'fast' });
    expect(tier.value).toBe('fast');

    const model = row(root, 'weekly').querySelector('.sa-model-select') as HTMLSelectElement;
    subagentApi.overrideSubagentDef.mockResolvedValueOnce(null);
    setSelect(model, '9');
    await flush();
    expect(subagentApi.overrideSubagentDef).toHaveBeenLastCalledWith(102, { modelConfigId: '9', thinkTier: null });
  });

  it('删除：二次确认取消不发请求；确认后 DELETE；失败给行内/表单人话提示', async () => {
    const root = await mount();
    ep.ElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'));
    (row(root, 'weekly').querySelector('.sa-row-del') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(subagentApi.deleteSubagentDef).not.toHaveBeenCalled();

    ep.ElMessageBox.confirm.mockResolvedValueOnce('confirm');
    subagentApi.deleteSubagentDef.mockRejectedValueOnce(new Error('删除接口出错'));
    (row(root, 'weekly').querySelector('.sa-row-del') as HTMLButtonElement).click();
    await flush();
    expect(subagentApi.deleteSubagentDef).toHaveBeenCalledWith(102);
    expect(row(root, 'weekly').querySelector('.sa-row-error')?.textContent).toContain('删除接口出错');

    ep.ElMessageBox.confirm.mockResolvedValueOnce('confirm');
    subagentApi.deleteSubagentDef.mockResolvedValueOnce(undefined);
    (row(root, 'weekly').querySelector('.sa-row-del') as HTMLButtonElement).click();
    await flush();
    expect(subagentApi.deleteSubagentDef).toHaveBeenCalledTimes(2);
    expect(ep.ElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已删除'));
  });

  it('加载失败显示错误与重试；重试成功后出列表', async () => {
    subagentApi.getSubagentDefs.mockReset();
    subagentApi.getSubagentDefs.mockRejectedValueOnce(new Error('清单接口挂了'));
    const root = await mount();
    expect(root.querySelector('.sa-error')?.textContent).toContain('清单接口挂了');
    subagentApi.getSubagentDefs.mockResolvedValueOnce({ custom: [{ ...DEF_DOC }], builtin: [] });
    (root.querySelector('.sa-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.sa-row[data-slug="doc-reader"]')).not.toBeNull();
  });

  it('手机档字段行：带字段名的「模型 / 推理档」次要文字，不再并排两枚「继承默认」标签；搜索框带图标外壳', async () => {
    const root = await mount();
    const metas = Array.from(root.querySelectorAll('.sa-mobile-meta'));
    expect(metas.length).toBe(3);
    for (const meta of metas) {
      const text = (meta.textContent ?? '').replace(/\s+/g, ' ').trim();
      expect(text).toMatch(/模型 /);
      expect(text).toMatch(/推理档 /);
      expect(text).toContain('·');
      expect(meta.querySelectorAll('.sa-tag')).toHaveLength(0);
    }
    const builtinMeta = (row(root, 'general-purpose').querySelector('.sa-mobile-meta')?.textContent ?? '')
      .replace(/\s+/g, ' ')
      .trim();
    expect(builtinMeta).toContain('模型 继承默认');
    expect(builtinMeta).toContain('推理档 继承默认');
    expect(builtinMeta).toMatch(/^模型 继承默认 · 推理档 继承默认$/);
    const field = root.querySelector('.sa-search-field');
    expect(field).not.toBeNull();
    expect(field!.querySelector('.sa-search-ico')).not.toBeNull();
    expect(field!.querySelector('.sa-search-input')).not.toBeNull();
  });
});

describe('SettingsSubagentList：列头与「继承默认」说明（Q2-1）', () => {
  const HERE = path.dirname(fileURLToPath(import.meta.url));
  const SFC = fs.readFileSync(path.join(HERE, 'SettingsSubagentList.vue'), 'utf8');

  function norm(text: string | null | undefined): string {
    return (text ?? '').replace(/\s+/g, ' ').trim();
  }

  it('两个分组各有一行列头（子智能体 / 模型 / 推理档 / 启用），位于组标题下、列表上方', async () => {
    const root = await mount();
    const groups = Array.from(root.querySelectorAll<HTMLElement>('.sa-group'));
    expect(groups).toHaveLength(2);
    for (const group of groups) {
      const heads = group.querySelectorAll<HTMLElement>('.sa-col-head');
      expect(heads).toHaveLength(1);
      const labels = Array.from(heads[0].querySelectorAll('span')).map((s) => norm(s.textContent));
      expect(labels).toEqual(['子智能体', '模型', '推理档', '启用']);
      const title = group.querySelector<HTMLElement>('.sa-group-title')!;
      const list = group.querySelector<HTMLElement>('.sa-list')!;
      expect(title.compareDocumentPosition(heads[0]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(heads[0].compareDocumentPosition(list) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    }
  });

  it('列表下方有一句「继承默认」说明；成员只读也能看到列头与说明', async () => {
    const root = await mount();
    const note = root.querySelector<HTMLElement>('.sa-inherit-note');
    expect(note).not.toBeNull();
    expect(norm(note!.textContent)).toBe('『继承默认』= 跟随全局模型与推理档设置；要单独指定，直接在下拉里选。');
    const lists = root.querySelectorAll<HTMLElement>('.sa-list');
    expect(lists).toHaveLength(2);
    expect(lists[1].compareDocumentPosition(note!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    const memberRoot = await mount({ canEdit: false });
    expect(memberRoot.querySelectorAll('.sa-col-head')).toHaveLength(2);
    expect(memberRoot.querySelector('.sa-inherit-note')).not.toBeNull();
    expect(memberRoot.querySelector('.sa-new-btn')).toBeNull();
  });

  it('列头与行共用同一套网格列宽；手机档隐藏列头、保留 .sa-mobile-meta 标签与说明', () => {
    const style = (SFC.match(/<style[^>]*>([\s\S]*?)<\/style>\s*$/) ?? [])[1] ?? '';
    const mobileAt = style.lastIndexOf('@media (max-width: 640px)');
    expect(mobileAt).toBeGreaterThan(0);
    const desktopStyle = style.slice(0, mobileAt);
    const mobileStyle = style.slice(mobileAt);
    const gridCols = (css: string, sel: string): string => {
      const re = new RegExp(`\\.${sel}\\s*\\{[^}]*grid-template-columns:\\s*([^;]+);`);
      return norm(re.exec(css)?.[1] ?? '');
    };
    const rowCols = gridCols(desktopStyle, 'sa-row');
    expect(rowCols).toContain('minmax(0, 1fr)');
    expect(gridCols(desktopStyle, 'sa-col-head')).toBe(rowCols);
    expect(desktopStyle).toMatch(/\.sa-col-head\s*\{[^}]*display:\s*grid/);
    // 行内控件经 display:contents 直接落入同一网格列，select 填满列宽才能与列头对齐
    expect(desktopStyle).toMatch(/\.sa-controls\s*\{[^}]*display:\s*contents/);
    expect(desktopStyle).toMatch(/\.sa-controls\s+\.sa-select\s*\{[^}]*width:\s*100%/);
    // 手机档隐藏列头，保留现有标签；说明不隐藏
    expect(mobileStyle).toMatch(/\.sa-col-head\s*\{[^}]*display:\s*none/);
    expect(desktopStyle).toMatch(/\.sa-mobile-meta\s*\{[^}]*display:\s*none/);
    expect(mobileStyle).toMatch(/\.sa-mobile-meta\s*\{[^}]*display:\s*flex/);
    expect(mobileStyle).not.toMatch(/\.sa-inherit-note\s*\{[^}]*display:\s*none/);
    // 两个分组各渲染一次列头（模板里恰好两处，防只改一个分组）
    expect(SFC.match(/class="sa-col-head"/g)).toHaveLength(2);
    expect(SFC.match(/class="sa-inherit-note"/g)).toHaveLength(1);
  });
});

function normText(text: string | null | undefined): string {
  return (text ?? '').replace(/\s+/g, ' ').trim();
}

describe('SettingsSubagentList：Q1 五句说明按身份显示', () => {
  async function openRow(root: HTMLElement, slug: string): Promise<void> {
    (row(root, slug).querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
  }

  it('① 只读说明：管理员不显示；成员看到「当前为只读：可以查看清单与说明，不能新建或修改。」', async () => {
    const adminRoot = await mount();
    expect(adminRoot.querySelector('.sa-readonly-note')).toBeNull();
    expect(adminRoot.textContent).not.toContain('当前为只读');

    const memberRoot = await mount({ canEdit: false });
    const note = memberRoot.querySelector<HTMLElement>('.sa-readonly-note');
    expect(note).not.toBeNull();
    expect(normText(note!.textContent)).toBe('当前为只读：可以查看清单与说明，不能新建或修改。');
  });

  it('② 「继承默认」说明：后半句只对管理员显示（桌面档）；成员只看到前半句', async () => {
    const adminRoot = await mount();
    const adminNote = adminRoot.querySelector<HTMLElement>('.sa-inherit-note')!;
    expect(normText(adminNote.textContent)).toBe('『继承默认』= 跟随全局模型与推理档设置；要单独指定，直接在下拉里选。');
    const adminTail = adminNote.querySelector<HTMLElement>('.sa-inherit-admin');
    expect(adminTail).not.toBeNull();
    expect(normText(adminTail!.textContent)).toBe('；要单独指定，直接在下拉里选');

    const memberRoot = await mount({ canEdit: false });
    const memberNote = memberRoot.querySelector<HTMLElement>('.sa-inherit-note')!;
    expect(normText(memberNote.textContent)).toBe('『继承默认』= 跟随全局模型与推理档设置。');
    expect(memberNote.querySelector('.sa-inherit-admin')).toBeNull();

    // 桌面档显示、手机档（<=640px）用样式隐藏后半句
    const SFC = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), 'SettingsSubagentList.vue'), 'utf8');
    const style = (SFC.match(/<style[^>]*>([\s\S]*?)<\/style>\s*$/) ?? [])[1] ?? '';
    const mobileAt = style.lastIndexOf('@media (max-width: 640px)');
    expect(mobileAt).toBeGreaterThan(0);
    expect(style.slice(0, mobileAt)).not.toMatch(/\.sa-inherit-admin\s*\{[^}]*display:\s*none/);
    expect(style.slice(mobileAt)).toMatch(/\.sa-inherit-admin\s*\{[^}]*display:\s*none/);
  });

  it('③ 内置说明：管理员看原句；成员看「内置子智能体由管理员维护，这里只能查看。」', async () => {
    const adminRoot = await mount();
    await openRow(adminRoot, 'general-purpose');
    expect(normText(adminRoot.querySelector('.sa-builtin-note')?.textContent)).toBe(
      '内置子智能体只能修改模型、推理档和启用状态；名称、颜色、描述、工具、系统提示词与注入项目约定不可改。'
    );

    const memberRoot = await mount({ canEdit: false });
    await openRow(memberRoot, 'general-purpose');
    expect(normText(memberRoot.querySelector('.sa-builtin-note')?.textContent)).toBe('内置子智能体由管理员维护，这里只能查看。');
  });

  it('④ 面包屑：成员看「查看：通用执行」，管理员看「编辑：通用执行」', async () => {
    const adminRoot = await mount();
    await openRow(adminRoot, 'general-purpose');
    expect(normText(adminRoot.querySelector('.sa-form-crumb')?.textContent)).toContain('编辑：通用执行');

    const memberRoot = await mount({ canEdit: false });
    await openRow(memberRoot, 'general-purpose');
    const crumb = normText(memberRoot.querySelector('.sa-form-crumb')?.textContent);
    expect(crumb).toContain('查看：通用执行');
    expect(crumb).not.toContain('编辑：');
  });

  it('⑤ 系统提示词：成员看不到占位提示语，小字按成员身份显示（与提示词是否为空无关）；管理员相反', async () => {
    const adminRoot = await mount();
    await openRow(adminRoot, 'general-purpose');
    const adminPrompt = adminRoot.querySelector<HTMLTextAreaElement>('.sa-prompt-input')!;
    expect(adminPrompt.getAttribute('placeholder')).toBe('写清角色、边界与输出要求（≤ 8000 字）');
    const adminHints = Array.from(adminRoot.querySelectorAll<HTMLElement>('.sa-hint')).map((el) => normText(el.textContent));
    expect(adminHints).not.toContain('系统提示词正文仅管理员可见。');

    // 成员编辑页：mock 里 systemPrompt 非空，也要显示小字（旧条件看 systemPrompt == null）
    const memberRoot = await mount({ canEdit: false });
    await openRow(memberRoot, 'doc-reader');
    const memberPrompt = memberRoot.querySelector<HTMLTextAreaElement>('.sa-prompt-input')!;
    expect(memberPrompt.getAttribute('placeholder')).toBeNull();
    const memberHints = Array.from(memberRoot.querySelectorAll<HTMLElement>('.sa-hint')).map((el) => normText(el.textContent));
    expect(memberHints).toContain('系统提示词正文仅管理员可见。');
  });
});

describe('SettingsSubagentList：Q2 锁定观感', () => {
  const HERE = path.dirname(fileURLToPath(import.meta.url));
  const SFC = fs.readFileSync(path.join(HERE, 'SettingsSubagentList.vue'), 'utf8');
  const style = (SFC.match(/<style[^>]*>([\s\S]*?)<\/style>\s*$/) ?? [])[1] ?? '';
  const mobileAt = style.lastIndexOf('@media (max-width: 640px)');
  const desktopStyle = style.slice(0, mobileAt);
  const mobileStyle = style.slice(mobileAt);

  it('描述框：锁定时换成多行只读显示（完整文本），可编辑时仍是单行输入框', async () => {
    const memberRoot = await mount({ canEdit: false });
    (row(memberRoot, 'doc-reader').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    expect(memberRoot.querySelector('.sa-desc-input')).toBeNull();
    const memberDesc = memberRoot.querySelector<HTMLElement>('.sa-desc-readonly');
    expect(memberDesc).not.toBeNull();
    expect(memberDesc!.tagName).not.toBe('INPUT');
    expect(normText(memberDesc!.textContent)).toBe('读上传的文档，提炼字段与口径');

    const builtinRoot = await mount();
    (row(builtinRoot, 'general-purpose').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    expect(builtinRoot.querySelector('.sa-desc-input')).toBeNull();
    expect(builtinRoot.querySelector('.sa-desc-readonly')).not.toBeNull();

    const adminRoot = await mount();
    (row(adminRoot, 'doc-reader').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    const input = adminRoot.querySelector<HTMLInputElement>('.sa-desc-input');
    expect(input).not.toBeNull();
    expect(input!.tagName).toBe('INPUT');
    expect(input!.disabled).toBe(false);
    expect(adminRoot.querySelector('.sa-desc-readonly')).toBeNull();
  });

  it('样式：输入框 / 文本域 / 下拉禁用时统一为同一套灰（底 var(--app-ground) + opacity 0.7），这几条规则里不新增颜色值', () => {
    expect(desktopStyle).toMatch(/^\.sa-input,\s*\.sa-textarea\s*\{[\s\S]{0,800}?&:disabled\s*\{\s*background:\s*var\(--app-ground\);\s*opacity:\s*0\.7;/m);
    expect(desktopStyle).toMatch(/^\.sa-select\s*\{[\s\S]{0,800}?&:disabled\s*\{\s*background:\s*var\(--app-ground\);\s*opacity:\s*0\.7;/m);
    const selectRule = desktopStyle.match(/^\.sa-select\s*\{[\s\S]*?\n\}/m)?.[0] ?? '';
    const inputRule = desktopStyle.match(/^\.sa-input,\s*\.sa-textarea\s*\{[\s\S]*?\n\}/m)?.[0] ?? '';
    expect(selectRule).not.toBe('');
    expect(inputRule).not.toBe('');
    expect(selectRule).not.toMatch(/opacity:\s*0\.6/);
    expect(inputRule).not.toMatch(/opacity:\s*0\.6/);
    // 「不新增颜色值」：这两条规则里只许引用已有变量，不许出现色值字面量
    const colorLiteral = /#[0-9a-fA-F]{3,8}\b|rgba?\(/;
    expect(selectRule).not.toMatch(colorLiteral);
    expect(inputRule).not.toMatch(colorLiteral);
  });

  it('样式：禁用的开关淡化（opacity 0.75），开关本身仍是 disabled；只读描述自动换行', () => {
    expect(desktopStyle).toMatch(/^\.sa-switch\s*\{[\s\S]{0,1600}?&:disabled\s*\{\s*opacity:\s*0\.75;/m);
    expect(mobileStyle).toMatch(/\.sa-switch:disabled\s*\{\s*opacity:\s*0\.75;/);
    // 「仍是 disabled」：淡化靠的是 :disabled 伪类，模板里开关按钮照旧按权限 / 忙碌状态禁用
    expect((SFC.match(/class="sa-switch"[\s\S]{0,260}?:disabled="[^"]*"/g) ?? []).length).toBeGreaterThanOrEqual(2);
    expect(desktopStyle).toMatch(/^\.sa-desc-readonly\s*\{[^}]*white-space:\s*pre-wrap;/m);
    expect(desktopStyle).toMatch(/^\.sa-desc-readonly\s*\{[^}]*overflow-wrap:\s*anywhere;/m);
    // 「不留孤行」：手机档默认描述 26 个字，第一行排得下 25 个，最后一个字会单独掉到第二行；各行排匀。
    // 去掉注释再比（注释里提到 text-wrap 不算数）；每条 .sa-desc-readonly 规则里最后一条 text-wrap 必须是 balance
    // （删掉要红，后面再补一条 wrap / pretty 覆盖回去也要红——含手机档媒体查询里的）；也不许出现长写 text-wrap-style / text-wrap-mode
    // （长写会覆盖简写，Chromium 实测补一条 text-wrap-style: auto 就退回孤行）；Chromium 实测（手机档 324px 宽、13px 字）6 行及以内排匀、7 行起按普通排法
    const noComment = style.replace(/\/\*[\s\S]*?\*\//g, '');
    const descRules = noComment.match(/\.sa-desc-readonly\s*\{[^}]*\}/g) ?? [];
    expect(descRules.length).toBeGreaterThan(0);
    for (const rule of descRules) {
      const wraps = [...rule.matchAll(/text-wrap\s*:\s*([\w-]+)\s*;/g)].map((m) => m[1]);
      expect(wraps.length).toBeGreaterThan(0);
      expect(wraps[wraps.length - 1]).toBe('balance');
      expect(rule).not.toMatch(/text-wrap-style\s*:/);
      expect(rule).not.toMatch(/text-wrap-mode\s*:/);
    }
  });
});

describe('SettingsSubagentList：Q4 页面文案', () => {
  it('编辑表单字段名「推理档」不再叫「推理档位」', async () => {
    const root = await mount();
    (row(root, 'doc-reader').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    const labels = Array.from(root.querySelectorAll<HTMLElement>('.sa-label')).map((el) => normText(el.textContent));
    expect(labels).toContain('推理档');
    expect(labels).not.toContain('推理档位');
  });

  it('「全部工具」说明换成主助手 / 子智能体的人话说法', async () => {
    const root = await mount();
    (row(root, 'general-purpose').querySelector('.sa-row-hit') as HTMLButtonElement).click();
    await flush();
    const hint = Array.from(root.querySelectorAll<HTMLElement>('.sa-hint')).find((el) => normText(el.textContent).startsWith('全部工具'));
    expect(normText(hint?.textContent)).toBe(
      '全部工具 = 主助手能用的工具里，允许子智能体用的那些（只减不增；execute 等脚本工具不会给子智能体用）。'
    );
  });
});

describe('SettingsSubagentList：Q6 键盘焦点框（源码守卫）', () => {
  const HERE = path.dirname(fileURLToPath(import.meta.url));
  const SFC = fs.readFileSync(path.join(HERE, 'SettingsSubagentList.vue'), 'utf8');
  const style = (SFC.match(/<style[^>]*>([\s\S]*?)<\/style>\s*$/) ?? [])[1] ?? '';
  const template = SFC.slice(0, SFC.indexOf('<script'));
  // 判定用「去掉注释的样式」：注释里提到的选择器不算规则，花括号配对也不会被注释里的括号带偏（R5 测试席 P2-8）
  const styleCode = style.replace(/\/\*[\s\S]*?\*\//g, '');
  const indexPath = path.resolve(HERE, '../../../../assets/styles/index.scss');
  const INDEX = fs.readFileSync(indexPath, 'utf8');
  /** 按条件取媒体查询块（花括号配对到块尾）；同一个条件在文件里必须恰好出现一次，多了就是有人另起了一块、守卫会看漏 */
  const mediaBlock = (cond: string): string => {
    const needle = `@media ${cond}`;
    const hits = styleCode.split(needle).length - 1;
    expect(hits, `@media ${cond} 只能有一块`).toBe(1);
    const open = styleCode.indexOf('{', styleCode.indexOf(needle));
    let depth = 0;
    for (let i = open; i < styleCode.length; i += 1) {
      if (styleCode[i] === '{') depth += 1;
      else if (styleCode[i] === '}' && (depth -= 1) === 0) return styleCode.slice(open + 1, i);
    }
    throw new Error(`@media ${cond} 块没有配对收尾`);
  };

  it('输入框 / 文本域 / 下拉 / 搜索框键盘聚焦时显示 2px 正文色焦点框，用 !important 覆盖全局规则', () => {
    expect(style).toMatch(
      /\.sa-search-input,\s*\.sa-input,\s*\.sa-textarea,\s*\.sa-select\s*\{\s*&:focus-visible\s*\{[^}]*outline:\s*2px solid var\(--app-text\)\s*!important;[^}]*outline-offset:\s*2px;/m
    );
  });

  it('只挂 :focus-visible（唯一例外见下一条：手机档搜索框外层容器），不写裸 :focus 规则', () => {
    // 整份样式里任何位置的裸 :focus 都算（含 SCSS 嵌套写的「&:focus {」）——只许 :focus-visible / :focus-within
    expect(styleCode.match(/:focus(?![-\w])/g) ?? []).toEqual([]);
    const withinRules = styleCode.match(/\.sa-[^{}]*:focus-within[^{}]*\{[^}]*\}/g) ?? [];
    expect(withinRules).toHaveLength(1);
    expect(withinRules[0]).toMatch(/^\.sa-search-field:focus-within\s*\{/);
  });

  it('手机档（≤640px）搜索框的焦点框套在外层带边框的容器上（容器里有放大镜图标和输入框），不再画在里层无边框的输入框上（审查回修 P2-4）', () => {
    // 「含放大镜图标」不是嘴上说的：模板里放大镜和输入框都在 .sa-search-field 这一层的里面
    const fieldOpen = template.indexOf('<div class="sa-search-field">');
    expect(fieldOpen, '模板里有搜索框外层容器').toBeGreaterThan(-1);
    const fieldHtml = template.slice(fieldOpen, template.indexOf('</div>', fieldOpen));
    expect(fieldHtml).toMatch(/<IconSpan[^>]*class="sa-search-ico"/);
    expect(fieldHtml).toMatch(/<input[^>]*class="sa-search-input"/);
    const mobile = mediaBlock('(max-width: 640px)');
    expect(mobile).toMatch(/\.sa-search-field:focus-within\s*\{[^}]*outline:\s*2px solid var\(--app-text\);[^}]*outline-offset:\s*2px;/);
    expect(mobile).toMatch(/\.sa-search-field \.sa-search-input:focus-visible\s*\{[^}]*outline:\s*none\s*!important;/);
  });

  it('全局 index.scss 未为本批改动：输入框 / 文本域 outline:none !important 仍在，且没有新增 .sa- 选择器', () => {
    expect(INDEX).toMatch(/input:focus,\s*input:focus-visible,\s*textarea:focus,\s*textarea:focus-visible,[\s\S]{0,500}outline:\s*none\s*!important;/);
    expect(INDEX).not.toContain('.sa-');
  });

  it('手机档搜索框不再写 outline: 0 压掉焦点框', () => {
    expect(mediaBlock('(max-width: 640px)')).not.toMatch(/\.sa-search-input\s*\{[^}]*outline:\s*0/);
  });
});
