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
