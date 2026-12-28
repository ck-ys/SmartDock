/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import { emptyExpertForm, expertDetailToForm } from '@/api/smartdock/assistant/expert';
import type { ExpertDetailVo } from '@/api/smartdock/assistant/expert';

const api = vi.hoisted(() => ({
  createExpert: vi.fn(),
  updateExpert: vi.fn(),
  submitExpert: vi.fn()
}));
const subagentApi = vi.hoisted(() => ({
  getSubagentOptions: vi.fn()
}));
const kbApi = vi.hoisted(() => ({
  getKbConnection: vi.fn(),
  listKbKnowledgeBases: vi.fn(),
  listKbProviders: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...api };
});
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);
vi.mock('@/api/smartdock/assistant/knowledge', () => kbApi);

import ExpertForm from './ExpertForm.vue';

/** 工单 D：页内表单 ExpertForm（校验 / 请求体形状 / 已共享提示 / lockVersion 过期）。 */

const SHARED_DETAIL: ExpertDetailVo = {
  id: 21,
  slug: 'contract',
  name: '合同审阅',
  color: '#2f5fd0',
  category: '法务合规',
  tags: ['条款'],
  quickPrompts: ['帮我审合同'],
  description: '逐条审合同条款',
  publishStatus: 'shared',
  sourceKind: 'manual',
  builtin: false,
  enabled: true,
  canEdit: true,
  ownerId: 7,
  ownerName: '我',
  lastRejectReason: null,
  lockVersion: 5,
  publishedAt: null,
  toolsMode: 'all',
  toolCount: null,
  systemPrompt: '你是合同审阅专家',
  modelConfigId: null,
  thinkTier: null,
  allowedTools: [],
  injectConventions: false
};

const OPTIONS = {
  models: [{ configId: 9, modelName: 'm1', provider: 'p', label: '模型一' }],
  tools: [
    { name: 'read_file', label: '读文件', group: '查询' },
    { name: 'web_search', label: '联网搜索', group: '查询' }
  ]
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertForm, props) });
  app.mount(host);
  await flush();
  return host;
}

function input(root: HTMLElement, selector: string): HTMLInputElement | HTMLTextAreaElement {
  return root.querySelector(selector) as HTMLInputElement | HTMLTextAreaElement;
}

function setValue(el: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string): void {
  el.value = value;
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

function click(root: HTMLElement, selector: string): void {
  (root.querySelector(selector) as HTMLElement | null)?.click();
}

function errorsText(root: HTMLElement): string {
  return Array.from(root.querySelectorAll('.ef-err')).map((e) => e.textContent ?? '').join(' | ');
}

beforeEach(() => {
  vi.clearAllMocks();
  subagentApi.getSubagentOptions.mockResolvedValue(OPTIONS);
  kbApi.getKbConnection.mockResolvedValue({ id: 123, displayName: '公司制度库', provider: 'WEKNORA', enabled: true, allowedKbIds: ['kb-1', 'kb-2'] });
  kbApi.listKbKnowledgeBases.mockResolvedValue([
    { id: 'kb-1', name: '制度手册', documentCount: 48 },
    { id: 'kb-2', name: '合同模板', documentCount: 23 }
  ]);
  api.createExpert.mockResolvedValue({ ...SHARED_DETAIL, id: 88, publishStatus: 'draft' });
  api.updateExpert.mockResolvedValue({ ...SHARED_DETAIL, publishStatus: 'pending' });
  api.submitExpert.mockResolvedValue({ ...SHARED_DETAIL, id: 88, publishStatus: 'pending' });
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('ExpertForm · 校验', () => {
  it('必填：名称与人设为空时逐字段红字提示，不发请求', async () => {
    const root = await mount();
    click(root, '.ef-save');
    await flush();
    expect(root.querySelector('.ef-err[data-field="name"]')?.textContent ?? '').toContain('请先填写名称，再保存');
    expect(root.querySelector('.ef-err[data-field="systemPrompt"]')?.textContent ?? '').toContain('请填写人设');
    expect(api.createExpert).not.toHaveBeenCalled();
    expect(api.updateExpert).not.toHaveBeenCalled();
  });

  it('长度：名称 / 分类 / 简介 / 示例问法 / 标签超限逐项提示，不发请求', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '一'.repeat(31));
    setValue(input(root, '[data-field="category"]'), '类'.repeat(33));
    setValue(input(root, '[data-field="description"]'), '简'.repeat(121));
    setValue(input(root, '[data-field="quickPrompts"]'), 'a\nb\nc\nd\ne\nf');
    setValue(input(root, '[data-field="systemPrompt"]'), '人设');
    const tagInput = input(root, '[data-field="tagInput"]');
    setValue(tagInput, '这是一个超过十二个字的标签');
    tagInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await flush();
    click(root, '.ef-save');
    await flush();
    expect(root.querySelector('.ef-err[data-field="name"]')?.textContent ?? '').toContain('名称最多 30 个字');
    expect(root.querySelector('.ef-err[data-field="category"]')?.textContent ?? '').toContain('分类最多 32 个字');
    expect(root.querySelector('.ef-err[data-field="description"]')?.textContent ?? '').toContain('简介最多 120 个字');
    expect(root.querySelector('.ef-err[data-field="quickPrompts"]')?.textContent ?? '').toContain('示例问法最多 5 条');
    expect(errorsText(root)).toContain('每个标签最多 12 个字');
    expect(api.createExpert).not.toHaveBeenCalled();
  });

  it('标签：回车添加，最多 6 个', async () => {
    const root = await mount();
    const tagInput = input(root, '[data-field="tagInput"]');
    for (const t of ['一', '二', '三', '四', '五', '六']) {
      setValue(tagInput, t);
      tagInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
      await flush();
    }
    expect(root.querySelectorAll('.ef-tag').length).toBe(6);
    setValue(tagInput, '七');
    tagInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await flush();
    expect(root.querySelectorAll('.ef-tag').length).toBe(6);
    expect(errorsText(root)).toContain('标签最多 6 个');
  });

  it('四段模板：点「填入四段模板」写进四行并显示已填提示；已有原稿时追加在后不覆盖', async () => {
    const root = await mount();
    const ta = input(root, '[data-field="systemPrompt"]') as HTMLTextAreaElement;
    click(root, '.ef-tpl-fill');
    await flush();
    expect(ta.value.split('\n')).toHaveLength(4);
    expect(ta.value).toContain('你是……');
    expect(ta.value).toContain('输出：……');
    expect(root.querySelector('.ef-tpl-note')?.textContent ?? '').toContain('已按四段模板填入');

    setValue(ta, '我的人设原稿');
    await flush();
    click(root, '.ef-tpl-fill');
    await flush();
    expect(ta.value.startsWith('我的人设原稿\n\n')).toBe(true);
    expect(ta.value.split('\n')).toHaveLength(6);
    expect(ta.value.match(/你是……/g)).toHaveLength(1);
  });

  it('校验失败把焦点送回第一个出错输入框：名称为空聚焦名称框；标签超限聚焦标签输入框（data-field=tagInput）', async () => {
    const root = await mount();
    click(root, '.ef-save');
    await flush();
    expect(document.activeElement).toBe(input(root, '[data-field="name"]'));
    app?.unmount();
    host?.remove();

    // 前序字段都合规、只有标签超限：错误提示挂在 data-field=tags，焦点必须落到 tagInput
    // （详情回填会按最多 6 个截断，所以用超长标签触发 errors.tags）
    const tagged = await mount({ detail: { ...SHARED_DETAIL, tags: ['正常标签', '这是一个超过十二个字的标签'] } });
    click(tagged, '.ef-save');
    await flush();
    expect(tagged.querySelector('.ef-err[data-field="tags"]')?.textContent ?? '').toContain('每个标签最多 12 个字');
    expect(document.activeElement).toBe(input(tagged, '[data-field="tagInput"]'));
  });
});

describe('ExpertForm · 请求体形状', () => {
  it('只含契约字段（不含 ownerId / publishStatus / version / lockVersion）；injectConventions 固定带 false（表单已无开关）', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '合同审阅');
    setValue(input(root, '[data-field="category"]'), '法务合规');
    const tagInput = input(root, '[data-field="tagInput"]');
    for (const t of ['条款', '风险']) {
      setValue(tagInput, t);
      tagInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
      await flush();
    }
    setValue(input(root, '[data-field="quickPrompts"]'), '帮我审合同\n列出风险');
    setValue(input(root, '[data-field="description"]'), '逐条审合同');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是合同审阅专家');
    const toolsSelect = root.querySelector('.ef-tools-mode') as HTMLSelectElement;
    setValue(toolsSelect, 'custom');
    await flush();
    expect(root.querySelectorAll('.ef-tool-check').length).toBe(2);
    (root.querySelector('.ef-tool-check input') as HTMLInputElement).click();
    await flush();

    click(root, '.ef-save');
    await flush();

    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    expect(Object.keys(payload).sort()).toEqual(
      [
        'allowedTools',
        'category',
        'color',
        'description',
        'icon',
        'injectConventions',
        'kbBinding',
        'modelConfigId',
        'name',
        'quickPrompts',
        'systemPrompt',
        'tags',
        'thinkTier',
        'toolsMode'
      ].sort()
    );
    for (const forbidden of ['ownerId', 'publishStatus', 'version', 'lockVersion']) {
      expect(payload).not.toHaveProperty(forbidden);
    }
    // 没点过色块 = 默认蓝（#2f5fd0，与后端默认色一致）
    expect(payload.color).toBe('#2f5fd0');
    expect(payload.name).toBe('合同审阅');
    expect(payload.category).toBe('法务合规');
    expect(payload.tags).toEqual(['条款', '风险']);
    expect(payload.quickPrompts).toEqual(['帮我审合同', '列出风险']);
    expect(payload.description).toBe('逐条审合同');
    expect(payload.systemPrompt).toBe('你是合同审阅专家');
    expect(payload.toolsMode).toBe('custom');
    expect(payload.allowedTools).toEqual(['read_file']);
    expect(payload.injectConventions).toBe(false);
    expect(payload.modelConfigId).toBeNull();
    expect(payload.thinkTier).toBeNull();
  });

  it('工具选项优先取 expertTools（含 doc_toolbox）：预置专家带文档工具箱时能显示并原样保存', async () => {
    // 2026-12-22 暗色/工具复核：/defs/options 的 tools 是子体安全带清单（不含 doc_toolbox），
    // 专家根会话工具白名单另有 expertTools（含 doc_toolbox）；表单必须读 expertTools，否则预置专家编辑保存会 400。
    subagentApi.getSubagentOptions.mockResolvedValue({
      ...OPTIONS,
      expertTools: [...OPTIONS.tools, { name: 'doc_toolbox', label: '文档工具箱', group: '写操作' }]
    });
    const root = await mount({
      detail: { ...SHARED_DETAIL, toolsMode: 'custom', allowedTools: ['read_file', 'doc_toolbox'] }
    });
    const boxes = Array.from(root.querySelectorAll<HTMLElement>('.ef-tool-check'));
    expect(boxes.length).toBe(3);
    expect(boxes[2].textContent ?? '').toContain('文档工具箱');
    expect((boxes[2].querySelector('input') as HTMLInputElement).checked).toBe(true);
    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(21);
    expect(payload.allowedTools).toEqual(['read_file', 'doc_toolbox']);
  });

  it('头像颜色：点了哪个色块，请求体就带哪个（2026-12-22 前后端终审 R5：此前点了只变预览、存不下）', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '新专家');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是新专家');
    (root.querySelector('[aria-label="颜色 绿"]') as HTMLButtonElement).click();
    await flush();
    click(root, '.ef-save');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.color).toBe('#1f8a5b');
  });

  it('模型下拉「继承默认」在最上；推理档位沿用现有文案', async () => {
    const root = await mount();
    const modelOpts = Array.from((root.querySelector('.ef-model') as HTMLSelectElement).options).map((o) => o.textContent?.trim());
    expect(modelOpts[0]).toBe('继承默认');
    expect(modelOpts).toContain('模型一');
    const tierOpts = Array.from((root.querySelector('.ef-tier') as HTMLSelectElement).options).map((o) => o.textContent?.trim());
    expect(tierOpts).toEqual(['继承默认', '快速', '平衡', '深入']);
  });

  it('保存并提交审核：先保存再提交，通知父级', async () => {
    const onSaved = vi.fn();
    const root = await mount({ onSaved });
    setValue(input(root, '[data-field="name"]'), '新专家');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是新专家');
    click(root, '.ef-submit');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    expect(api.submitExpert).toHaveBeenCalledWith(88);
    expect(onSaved).toHaveBeenCalled();
  });

  it('新建后提交失败、再点一次：更新这份草稿后重提，不再新建第二份（2026-12-22 宿主自审）', async () => {
    api.createExpert.mockResolvedValue({ ...SHARED_DETAIL, id: 88, publishStatus: 'draft', lockVersion: 0 });
    api.updateExpert.mockResolvedValue({ ...SHARED_DETAIL, id: 88, publishStatus: 'draft', lockVersion: 1 });
    api.submitExpert.mockRejectedValueOnce({ code: 500, msg: '审核服务忙，请稍后重试' });
    api.submitExpert.mockResolvedValueOnce({ ...SHARED_DETAIL, id: 88, publishStatus: 'pending', lockVersion: 1 });
    const onSaved = vi.fn();
    const root = await mount({ onSaved });
    setValue(input(root, '[data-field="name"]'), '新专家');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是新专家');
    click(root, '.ef-submit');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    expect(api.submitExpert).toHaveBeenCalledTimes(1);
    expect(onSaved).not.toHaveBeenCalled();
    expect(root.textContent ?? '').toContain('审核服务忙，请稍后重试');

    // 再点一次：草稿已经建出来了（编号 88），这次只更新它、再提一次
    click(root, '.ef-submit');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(88);
    expect(payload.lockVersion).toBe(0);
    expect(api.submitExpert).toHaveBeenCalledTimes(2);
    expect(api.submitExpert.mock.calls[1][0]).toBe(88);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });
});

describe('ExpertForm · 编辑与冲突', () => {
  it('编辑已共享专家：顶部提示保存后回到待审核；更新带 lockVersion', async () => {
    const root = await mount({ detail: SHARED_DETAIL });
    expect(root.textContent ?? '').toContain('保存后会回到待审核，审核通过前大家暂时用不了这位专家');
    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(21);
    expect(payload.lockVersion).toBe(5);
    expect(api.createExpert).not.toHaveBeenCalled();
  });

  /**
   * 编辑已共享 / 已停用的专家点「保存并提交审核」：保存这一步后端已经把它送回待审核，
   * 不能再调「提交」（状态机只收草稿 / 已驳回，再调必 409）。2026-12-22 前后端终审 R5-P1：
   * 原实现先 update 成功、再 submit 撞 409，表单卡在报错态，重试又撞版本冲突。
   */
  it.each([
    ['已共享', SHARED_DETAIL],
    ['已停用', { ...SHARED_DETAIL, publishStatus: 'disabled' as const, enabled: false }]
  ])('编辑%s专家点「保存并提交审核」：只保存、不再提交、通知父级', async (_label, detail) => {
    // 贴近后端真实行为：编辑这两种状态 → update 回 pending；此时再 submit 会被拒
    api.updateExpert.mockResolvedValue({ ...SHARED_DETAIL, publishStatus: 'pending', lockVersion: 6 });
    api.submitExpert.mockRejectedValue({ code: 409, msg: '当前状态不能提交审核（当前状态：待审核）' });
    const onSaved = vi.fn();
    const root = await mount({ detail, onSaved });
    expect(root.textContent ?? '').toContain('保存后会回到待审核，审核通过前大家暂时用不了这位专家');
    click(root, '.ef-submit');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    expect(api.submitExpert).not.toHaveBeenCalled();
    expect(onSaved).toHaveBeenCalledTimes(1);
    const saved = onSaved.mock.calls[0][0] as ExpertDetailVo;
    expect(saved.publishStatus).toBe('pending');
    expect(saved.lockVersion).toBe(6);
    expect(root.textContent ?? '').not.toContain('当前状态不能提交审核');
  });

  // 草稿和已驳回是状态机收「提交」的两种状态，各走一遍（2026-12-22 引用面扫描 R7：原先只挂了草稿）
  it.each([
    ['草稿', 'draft'],
    ['已驳回', 'rejected']
  ] as const)('编辑%s专家点「保存并提交审核」：保存后仍是原状态，照常再调提交', async (_label, status) => {
    api.updateExpert.mockResolvedValueOnce({ ...SHARED_DETAIL, publishStatus: status });
    const root = await mount({ detail: { ...SHARED_DETAIL, publishStatus: status } });
    click(root, '.ef-submit');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    expect(api.submitExpert).toHaveBeenCalledWith(21);
  });

  it('提交这一步真失败时：显示后端原话，不通知父级', async () => {
    api.updateExpert.mockResolvedValueOnce({ ...SHARED_DETAIL, publishStatus: 'draft' });
    api.submitExpert.mockRejectedValueOnce({ code: 409, msg: '这位专家已经是待审核状态，请刷新列表' });
    const onSaved = vi.fn();
    const root = await mount({ detail: { ...SHARED_DETAIL, publishStatus: 'draft' }, onSaved });
    click(root, '.ef-submit');
    await flush();
    expect(api.submitExpert).toHaveBeenCalledTimes(1);
    expect(onSaved).not.toHaveBeenCalled();
    expect(root.textContent ?? '').toContain('这位专家已经是待审核状态，请刷新列表');
  });

  it('lockVersion 过期：提示「别人刚改过，请刷新后重试」', async () => {
    api.updateExpert.mockRejectedValueOnce({ code: 409, msg: 'lockVersion 已过期' });
    const root = await mount({ detail: SHARED_DETAIL });
    click(root, '.ef-save');
    await flush();
    expect(root.textContent ?? '').toContain('别人刚改过，请刷新后重试');
  });

  it('其他保存失败：显示后端 msg', async () => {
    api.updateExpert.mockRejectedValueOnce({ msg: '名称重复' });
    const root = await mount({ detail: SHARED_DETAIL });
    click(root, '.ef-save');
    await flush();
    expect(root.textContent ?? '').toContain('名称重复');
  });

  it('取消：emit cancel，不发请求', async () => {
    const onCancel = vi.fn();
    const root = await mount({ onCancel });
    click(root, '.ef-cancel');
    await flush();
    expect(onCancel).toHaveBeenCalled();
    expect(api.createExpert).not.toHaveBeenCalled();
  });
});

describe('ExpertForm · 边界与请求体（2026-12-22 加固）', () => {
  it('人设超 4000 字：提示「人设最多 4000 个字」，不发请求', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '合同审阅');
    setValue(input(root, '[data-field="systemPrompt"]'), '人'.repeat(4001));
    click(root, '.ef-save');
    await flush();
    expect(root.querySelector('.ef-err[data-field="systemPrompt"]')?.textContent ?? '').toBe('人设最多 4000 个字');
    expect(api.createExpert).not.toHaveBeenCalled();
  });

  it('边界值（名称 30 / 分类 32 / 简介 120 / 人设 4000 / 示例问法 5 条 / 标签 6 个×12 字）全部可保存', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '名'.repeat(30));
    setValue(input(root, '[data-field="category"]'), '类'.repeat(32));
    setValue(input(root, '[data-field="description"]'), '简'.repeat(120));
    setValue(input(root, '[data-field="quickPrompts"]'), ['一', '二', '三', '四', '五'].join('\n'));
    setValue(input(root, '[data-field="systemPrompt"]'), '人'.repeat(4000));
    const tagInput = input(root, '[data-field="tagInput"]');
    for (let i = 0; i < 6; i++) {
      setValue(tagInput, '标'.repeat(11) + String(i));
      tagInput.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
      await flush();
    }
    expect(root.querySelectorAll('.ef-tag').length).toBe(6);
    expect(errorsText(root)).toBe('');
    click(root, '.ef-save');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    expect((payload.name as string).length).toBe(30);
    expect((payload.category as string).length).toBe(32);
    expect((payload.description as string).length).toBe(120);
    expect((payload.systemPrompt as string).length).toBe(4000);
    expect((payload.quickPrompts as string[]).length).toBe(5);
    expect((payload.tags as string[]).length).toBe(6);
    expect((payload.tags as string[]).every((t) => t.length === 12)).toBe(true);
  });

  it('请求体不带 ownerId / sourceKind / version / publishStatus / builtin / lockVersion（服务端字段不由前端伪造）', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '新专家');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是新专家');
    click(root, '.ef-save');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    for (const key of ['ownerId', 'sourceKind', 'version', 'publishStatus', 'builtin', 'lockVersion']) {
      expect(payload, key).not.toHaveProperty(key);
    }
  });
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FORM_SRC = fs.readFileSync(path.resolve(HERE, 'ExpertForm.vue'), 'utf8');

/** 按花括号配对取块（SCSS 里没有字符串花括号）。 */
function braceBlock(src: string, head: string): string {
  const at = src.indexOf(head);
  if (at < 0) throw new Error(`找不到块：${head}`);
  const open = src.indexOf('{', at);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') {
      depth--;
      if (depth === 0) return src.slice(open + 1, i);
    }
  }
  throw new Error(`括号不配对：${head}`);
}

/** 取包含指定声明的规则块的选择器头（从上一个块边界到 `{`）。 */
function ruleHeadOf(src: string, decl: string): string {
  const at = src.indexOf(decl);
  if (at < 0) throw new Error(`找不到声明：${decl}`);
  const open = src.lastIndexOf('{', at);
  let start = open;
  while (start > 0 && src[start - 1] !== '}' && src[start - 1] !== '{') start--;
  return src.slice(start, open).trim();
}

describe('ExpertForm · 头像图标（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）', () => {
  it('默认：第一行「未选择（默认色块 + 名字首字）」、恢复默认禁用；头部 28px 与头像块 36px 都渲染头像', async () => {
    const root = await mount();
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('未选择（默认色块 + 名字首字）');
    expect(root.textContent ?? '').toContain('不选图标时显示色块 + 名字首字');
    const reset = root.querySelector('.ef-icon-reset') as HTMLButtonElement;
    expect(reset).not.toBeNull();
    expect(reset.disabled).toBe(true);
    const avatars = Array.from(root.querySelectorAll<HTMLElement>('.ea'));
    expect(avatars.length).toBe(2);
    expect(avatars.some((el) => el.style.width === '28px')).toBe(true);
    expect(avatars.some((el) => el.style.width === '36px')).toBe(true);
  });

  it('点「选择图标」打开图标弹框 → 选 lucide:file-text 应用 → 第一行显示「内置图标 · 文本文档」，头像显示图标，保存请求体带 icon', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '合同审阅');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是合同审阅专家');
    (root.querySelector('.ef-icon-pick') as HTMLButtonElement).click();
    await flush();
    const modal = document.querySelector('.pip-modal') as HTMLElement;
    expect(modal).not.toBeNull();
    // 弹框标题沿用 ProjectIconPicker（「项目图标 · 专家名」），不改组件
    expect(modal.textContent ?? '').toContain('合同审阅');
    const lucideTab = Array.from(modal.querySelectorAll<HTMLButtonElement>('.pip-tab')).find(
      (b) => (b.textContent ?? '').trim() === '图标'
    ) as HTMLButtonElement;
    lucideTab.click();
    await flush();
    const cell = modal.querySelector('[data-icon="lucide:file-text"]') as HTMLButtonElement;
    expect(cell).not.toBeNull();
    cell.click();
    await flush();
    (modal.querySelector('.pip-apply') as HTMLButtonElement).click();
    await flush();
    expect(document.querySelector('.pip-modal')).toBeNull();
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('内置图标 · 文本文档');
    expect(root.querySelectorAll('.ea .pico.is-lucide').length).toBe(2);
    expect((root.querySelector('.ef-icon-reset') as HTMLButtonElement).disabled).toBe(false);
    click(root, '.ef-save');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.icon).toBe('lucide:file-text');
  });

  it('编辑带图标的专家：第一行显示图标名；点「恢复默认」清空图标，保存请求体 icon=null', async () => {
    const root = await mount({ detail: { ...SHARED_DETAIL, icon: 'lucide:file-text' } });
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('内置图标 · 文本文档');
    expect(root.querySelectorAll('.ea .pico').length).toBe(2);
    (root.querySelector('.ef-icon-reset') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('未选择（默认色块 + 名字首字）');
    expect(root.querySelectorAll('.ea .pico').length).toBe(0);
    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(Object.prototype.hasOwnProperty.call(payload, 'icon')).toBe(true);
    expect(payload.icon).toBeNull();
  });

  it('编辑带 emoji 图标的专家：第一行显示「表情 · 文档」', async () => {
    const root = await mount({ detail: { ...SHARED_DETAIL, icon: '📄' } });
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('表情 · 文档');
  });

  it('编辑带非法 icon 的详情：按无图标处理（色块 + 首字）', async () => {
    const root = await mount({ detail: { ...SHARED_DETAIL, icon: 'lucide:not-real' } });
    expect(root.querySelector('.ef-avatar-title')?.textContent?.trim()).toBe('未选择（默认色块 + 名字首字）');
    expect(root.querySelectorAll('.ea .pico').length).toBe(0);
  });
});

describe('ExpertForm · 手机档 44px 点按高度（源码守卫）', () => {
  const MOBILE_HEAD = '@media (max-width: 640px)';
  const mobile = braceBlock(FORM_SRC, MOBILE_HEAD);

  it('44px 最小点按高度分组含输入 / 按钮等；标签移除钮单独 44 × 44', () => {
    const groupHead = ruleHeadOf(mobile, 'min-height: 44px');
    expect(groupHead).toContain('.ef-btn');
    const group = braceBlock(mobile, groupHead);
    expect(group).toMatch(/min-height:\s*44px/);
    expect(mobile).toMatch(/\.ef-tag-x\s*\{\s*width:\s*44px;\s*height:\s*44px;/);
  });
});

describe('ExpertForm · 色板与图标按钮（源码守卫，2026-12-22 V1-04 / F3）', () => {
  it('.ef-color 基础规则带 font-size: inherit（UA 默认 13.3333px 落在六档字号外）', () => {
    expect(braceBlock(FORM_SRC, '.ef-color {')).toMatch(/font-size:\s*inherit/);
  });

  it('色板色块用 expertAvatarBg(opt.value) 渲染，与头像实际渲染色一致', () => {
    expect(FORM_SRC).toContain('expertAvatarBg(opt.value)');
    expect(FORM_SRC).not.toContain('background: opt.value }');
  });
});

describe('ExpertForm · 不带「注入工作约定」开关（2026-12-22 字面一致性核对 R3-P2-09）', () => {  // 这个开关对专家会话不起作用：主会话总会自动读 AGENTS.md（总计划「默认注入，不依赖 injectConventions」），
  // injectConventions 只对派活子体有意义，而专家不是派活目标。原开关文案「默认开启」还与后端默认值相反。
  it('表单源码里没有这个开关', () => {
    expect(FORM_SRC).not.toContain('是否注入工作约定');
    expect(FORM_SRC).not.toContain('role="switch"');
    expect(FORM_SRC).not.toContain('ef-switch');
  });

  it('新建默认关（与后端新建默认值、预置专家一致）；编辑时原样带回已存的值', () => {
    expect(emptyExpertForm().injectConventions).toBe(false);
    expect(expertDetailToForm({ ...SHARED_DETAIL, injectConventions: null }).injectConventions).toBe(false);
    expect(expertDetailToForm({ ...SHARED_DETAIL, injectConventions: true }).injectConventions).toBe(true);
  });
});

describe('ExpertForm · 知识来源（2026-12-23 二期之二 Q3-1 / Q6-1）', () => {
  const KB_DETAIL = {
    ...SHARED_DETAIL,
    kbBinding: {
      connectionId: 123,
      kbIds: ['kb-2'],
      topK: 7,
      scoreThreshold: 0.35,
      failurePolicy: 'BLOCK' as const,
      enabled: true
    }
  };

  it('连接读取中：显示加载态，不提前露出开关或选库', async () => {
    kbApi.getKbConnection.mockReturnValue(new Promise(() => {}));
    const root = await mount();
    expect(root.querySelector('[data-kb-state="loading"]')?.textContent ?? '').toContain('正在读取知识库配置');
    expect(root.querySelector('[data-field="kbEnabled"]')).toBeNull();
  });

  it('未配置连接：显示「管理员尚未配置知识库」，不渲染可选的库，也不去拉知识库列表', async () => {
    kbApi.getKbConnection.mockResolvedValue(null);
    const root = await mount();
    expect(root.querySelector('[data-kb-state="unconfigured"]')?.textContent ?? '').toBe('管理员尚未配置知识库');
    expect(root.querySelector('[data-field="kbEnabled"]')).toBeNull();
    expect(root.querySelectorAll('.ef-kb-check').length).toBe(0);
    expect(kbApi.listKbKnowledgeBases).not.toHaveBeenCalled();
  });

  it('连接读取失败：显示失败态与重试；重试成功后出现启用开关', async () => {
    kbApi.getKbConnection.mockRejectedValueOnce({ msg: '网络错误' });
    const root = await mount();
    expect(root.textContent ?? '').toContain('网络错误');
    const retry = root.querySelector('.ef-kb-retry') as HTMLButtonElement;
    expect(retry).not.toBeNull();
    retry.click();
    await flush();
    expect(root.querySelector('[data-field="kbEnabled"]')).not.toBeNull();
  });

  it('编辑已有绑定的专家但连接读取失败：保存仍保留原 kbBinding，不被失败态悄悄清空', async () => {
    kbApi.getKbConnection.mockRejectedValueOnce({ msg: '网络错误' });
    const root = await mount({ detail: KB_DETAIL });
    expect(root.textContent ?? '').toContain('网络错误');

    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(21);
    expect(payload.kbBinding).toEqual(KB_DETAIL.kbBinding);
  });

  it('已配置：启用后展示连接名称、可用知识库（含份数）与三个参数默认值', async () => {
    const root = await mount();
    const toggle = root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement;
    expect(toggle).not.toBeNull();
    expect(toggle.checked).toBe(false);
    expect(root.querySelector('.ef-kb-connection')).toBeNull();
    toggle.click();
    await flush();
    const conn = root.querySelector('.ef-kb-connection') as HTMLSelectElement;
    expect(conn.value).toBe('123');
    expect(Array.from(conn.options).map((o) => o.textContent?.trim())).toEqual(['请选择连接', '公司制度库（WeKnora）']);
    const checks = Array.from(root.querySelectorAll<HTMLElement>('.ef-kb-check'));
    expect(checks.length).toBe(2);
    expect(checks[0].textContent ?? '').toContain('制度手册');
    expect(checks[0].textContent ?? '').toContain('48 份');
    expect(checks[1].textContent ?? '').toContain('合同模板');
    expect(checks[1].textContent ?? '').toContain('23 份');
    expect((root.querySelector('[data-field="kbTopK"]') as HTMLInputElement).value).toBe('5');
    expect((root.querySelector('[data-field="kbScoreThreshold"]') as HTMLInputElement).value).toBe('0.3');
    const policy = root.querySelector('[data-field="kbFailurePolicy"]') as HTMLSelectElement;
    expect(policy.value).toBe('DEGRADE');
    expect(Array.from(policy.options).map((o) => o.textContent?.trim())).toEqual([
      '知识库不可用时继续回答并说明',
      '不回答并提示稍后重试'
    ]);
  });

  it('已配置连接：展示审核与生效说明卡（改知识来源需重新审核，通过后才生效）', async () => {
    const root = await mount();
    const note = root.querySelector('[data-kb-note]');
    expect(note).not.toBeNull();
    expect(note?.textContent ?? '').toContain('审核');
    expect(note?.textContent ?? '').toContain('生效');
    expect(note?.textContent ?? '').toContain('待审核');
  });

  it('知识库列表读取失败 / 空列表：各有状态与重试，不静默当空', async () => {
    kbApi.listKbKnowledgeBases.mockRejectedValueOnce({ msg: '知识库服务不可用' });
    const root = await mount();
    (root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).click();
    await flush();
    expect(root.textContent ?? '').toContain('知识库服务不可用');
    const retry = root.querySelector('.ef-kb-list-retry') as HTMLButtonElement;
    expect(retry).not.toBeNull();
    kbApi.listKbKnowledgeBases.mockResolvedValueOnce([]);
    retry.click();
    await flush();
    expect(root.querySelector('[data-kb-state="list-empty"]')?.textContent ?? '').toContain('暂无可用的知识库');
  });

  it('勾选知识库并调参后保存：请求体组装 kbBinding（启用 + 选库）', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '制度问答');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是制度问答专家');
    (root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).click();
    await flush();
    const boxes = Array.from(root.querySelectorAll<HTMLInputElement>('.ef-kb-check input'));
    boxes[0].click();
    boxes[1].click();
    setValue(input(root, '[data-field="kbTopK"]'), '8');
    setValue(input(root, '[data-field="kbScoreThreshold"]'), '0.55');
    setValue(root.querySelector('[data-field="kbFailurePolicy"]') as HTMLSelectElement, 'BLOCK');
    await flush();
    click(root, '.ef-save');
    await flush();
    expect(api.createExpert).toHaveBeenCalledTimes(1);
    const payload = api.createExpert.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.kbBinding).toEqual({
      connectionId: 123,
      kbIds: ['kb-1', 'kb-2'],
      topK: 8,
      scoreThreshold: 0.55,
      failurePolicy: 'BLOCK',
      enabled: true
    });
  });

  it('启用但未选库 / 参数越界：前端校验逐字段红字提示并把焦点送回第一个知识库复选框，不发请求', async () => {
    const root = await mount();
    setValue(input(root, '[data-field="name"]'), '制度问答');
    setValue(input(root, '[data-field="systemPrompt"]'), '你是制度问答专家');
    (root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).click();
    await flush();
    setValue(input(root, '[data-field="kbTopK"]'), '11');
    setValue(input(root, '[data-field="kbScoreThreshold"]'), '1.5');
    click(root, '.ef-save');
    await flush();
    expect(root.querySelector('.ef-err[data-field="kbIds"]')?.textContent ?? '').toBe('请至少选择一个知识库');
    expect(root.querySelector('.ef-err[data-field="kbTopK"]')?.textContent ?? '').toContain('1–10');
    expect(root.querySelector('.ef-err[data-field="kbScoreThreshold"]')?.textContent ?? '').toContain('0 到 1');
    // 2026-12-26 活体审查 P2：kbIds 校验失败时 focusFirstError 必须找到知识库复选框（此前无 data-field 丢到保存钮）
    expect(document.activeElement).toBe(root.querySelector('.ef-kb-check input'));
    expect(api.createExpert).not.toHaveBeenCalled();

    setValue(input(root, '[data-field="kbTopK"]'), '0');
    setValue(input(root, '[data-field="kbScoreThreshold"]'), '-0.1');
    (root.querySelector('.ef-kb-check input') as HTMLInputElement).click();
    await flush();
    click(root, '.ef-save');
    await flush();
    expect(root.querySelector('.ef-err[data-field="kbTopK"]')?.textContent ?? '').toContain('1–10');
    expect(root.querySelector('.ef-err[data-field="kbScoreThreshold"]')?.textContent ?? '').toContain('0 到 1');
    expect(api.createExpert).not.toHaveBeenCalled();
  });

  it('编辑带知识来源的专家：详情回填连接 / 已选库 / 参数 / 策略，保存原样带出', async () => {
    const root = await mount({ detail: KB_DETAIL });
    expect((root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).checked).toBe(true);
    expect((root.querySelector('.ef-kb-connection') as HTMLSelectElement).value).toBe('123');
    const boxes = Array.from(root.querySelectorAll<HTMLInputElement>('.ef-kb-check input'));
    expect(boxes[0].checked).toBe(false);
    expect(boxes[1].checked).toBe(true);
    expect((root.querySelector('[data-field="kbTopK"]') as HTMLInputElement).value).toBe('7');
    expect((root.querySelector('[data-field="kbScoreThreshold"]') as HTMLInputElement).value).toBe('0.35');
    expect((root.querySelector('[data-field="kbFailurePolicy"]') as HTMLSelectElement).value).toBe('BLOCK');
    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(21);
    expect(payload.kbBinding).toEqual(KB_DETAIL.kbBinding);
  });

  it('编辑时关掉「启用知识来源」：保存请求体 kbBinding=null（清空知识来源）', async () => {
    const root = await mount({ detail: KB_DETAIL });
    (root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).click();
    await flush();
    click(root, '.ef-save');
    await flush();
    expect(api.updateExpert).toHaveBeenCalledTimes(1);
    const [, payload] = api.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(Object.prototype.hasOwnProperty.call(payload, 'kbBinding')).toBe(true);
    expect(payload.kbBinding).toBeNull();
  });

  it('成员只读：只展示知识来源概要，不渲染写控件、不加载知识库配置、不显示保存按钮', async () => {
    const root = await mount({ readonly: true });
    expect(root.querySelector('[data-kb-readonly]')?.textContent ?? '').toBe('未启用知识来源');
    const sec = root.querySelector('.ef-kb-sec') as HTMLElement;
    expect(sec.querySelectorAll('input, select, button, textarea').length).toBe(0);
    expect(root.querySelector('.ef-save')).toBeNull();
    expect(root.querySelector('.ef-submit')).toBeNull();
    expect(kbApi.getKbConnection).not.toHaveBeenCalled();
    expect(kbApi.listKbKnowledgeBases).not.toHaveBeenCalled();
  });

  it('成员只读：已有绑定显示为一行人话概要', async () => {
    const root = await mount({ detail: KB_DETAIL, readonly: true });
    expect(root.querySelector('[data-kb-readonly]')?.textContent ?? '').toBe(
      '已启用 · 1 个知识库 · 不回答并提示稍后重试'
    );
    expect((root.querySelector('.ef-kb-sec') as HTMLElement).querySelectorAll('input, select, button').length).toBe(0);
  });

  it('接线守卫：知识来源块在人设与能力之后，且 ExpertForm 走统一 API 封装', () => {
    expect(FORM_SRC.indexOf('id="ef-sec-kb"')).toBeGreaterThan(FORM_SRC.indexOf('id="ef-sec-persona"'));
    expect(FORM_SRC).toContain("from '@/api/smartdock/assistant/knowledge'");
    expect(FORM_SRC).toContain('getKbConnection');
    expect(FORM_SRC).toContain('listKbKnowledgeBases');
    expect(FORM_SRC).toContain('toggleKb(kb.id)');
    expect(FORM_SRC).toContain('data-field="kbTopK"');
    expect(FORM_SRC).toContain('data-field="kbScoreThreshold"');
    expect(FORM_SRC).toContain('data-field="kbFailurePolicy"');
  });
});

describe('ExpertForm · 知识来源只列管理员允许范围', () => {
  it('连接给了 allowedKbIds：只渲染允许勾选的知识库', async () => {
    kbApi.getKbConnection.mockResolvedValue({
      id: 123,
      displayName: '公司制度库',
      provider: 'WEKNORA',
      enabled: true,
      allowedKbIds: ['kb-2']
    });
    const root = await mount();
    (root.querySelector('[data-field="kbEnabled"]') as HTMLInputElement).click();
    await flush();
    const checks = Array.from(root.querySelectorAll<HTMLElement>('.ef-kb-check'));
    expect(checks.length).toBe(1);
    expect(checks[0].textContent ?? '').toContain('合同模板');
    expect(checks[0].textContent ?? '').not.toContain('制度手册');
  });
});

describe('ExpertForm · 审慎专家知识库提示（W6 F1）', () => {
  function cautiousDetail(extra: Partial<ExpertDetailVo> = {}): ExpertDetailVo {
    return {
      ...SHARED_DETAIL,
      cautious: true,
      kbEnforced: true,
      kbBinding: null,
      ...extra
    } as ExpertDetailVo;
  }

  it('kbEnforced=true 且未满足绑定：显示「需绑定知识库并选择『知识库不可用时拒绝回答』」与未达标状态；表单改达标后实时变通过', async () => {
    const root = await mount({ detail: cautiousDetail() });
    const box = root.querySelector('[data-cautious-kb]') as HTMLElement;
    expect(box).not.toBeNull();
    expect(box.textContent).toContain('需绑定知识库并选择「不回答并提示稍后重试」');
    expect(box.getAttribute('data-cautious-kb-ok')).toBe('false');

    // 勾选启用 + 选 kb-1 + failurePolicy=BLOCK
    const enable = input(root, 'input[data-field="kbEnabled"]') as HTMLInputElement;
    enable.checked = true;
    enable.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(4);
    const kb1 = input(root, 'input[data-kb-id="kb-1"]') as HTMLInputElement;
    kb1.checked = true;
    kb1.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(4);
    expect(root.querySelector('[data-cautious-kb]')?.getAttribute('data-cautious-kb-ok')).toBe('false');

    const policy = root.querySelector('select[data-field="kbFailurePolicy"]') as HTMLSelectElement;
    policy.value = 'BLOCK';
    policy.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(4);
    const okBox = root.querySelector('[data-cautious-kb]') as HTMLElement;
    expect(okBox.getAttribute('data-cautious-kb-ok')).toBe('true');
    expect(okBox.textContent).toContain('已满足');
  });

  it('连接已停用：即使已勾库且选 BLOCK，也不判为已满足', async () => {
    kbApi.getKbConnection.mockResolvedValue({ id: 123, displayName: '公司制度库', provider: 'WEKNORA', enabled: false, allowedKbIds: ['kb-1', 'kb-2'] });
    const root = await mount({
      detail: cautiousDetail({
        kbEnforced: true,
        kbBinding: { enabled: true, connectionId: 123, kbIds: ['kb-1'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'BLOCK' }
      })
    });
    expect(root.querySelector('[data-cautious-kb]')?.getAttribute('data-cautious-kb-ok')).toBe('false');
  });

  it('所选知识库超出管理员允许范围：不判为已满足', async () => {
    kbApi.getKbConnection.mockResolvedValue({ id: 123, displayName: '公司制度库', provider: 'WEKNORA', enabled: true, allowedKbIds: ['kb-1'] });
    const root = await mount({
      detail: cautiousDetail({
        kbEnforced: true,
        kbBinding: { enabled: true, connectionId: 123, kbIds: ['kb-1', 'kb-2'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'BLOCK' }
      })
    });
    expect(root.querySelector('[data-cautious-kb]')?.getAttribute('data-cautious-kb-ok')).toBe('false');
  });

  it('连接未给 allowedKbIds：不判为已满足', async () => {
    kbApi.getKbConnection.mockResolvedValue({ id: 123, displayName: '公司制度库', provider: 'WEKNORA', enabled: true });
    const root = await mount({
      detail: cautiousDetail({
        kbEnforced: true,
        kbBinding: { enabled: true, connectionId: 123, kbIds: ['kb-1'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'BLOCK' }
      })
    });
    expect(root.querySelector('[data-cautious-kb]')?.getAttribute('data-cautious-kb-ok')).toBe('false');
  });

  it('kbEnforced=true 但存量 failurePolicy 为 DEGRADE：判为未达标', async () => {
    const root = await mount({
      detail: cautiousDetail({
        kbEnforced: true,
        kbBinding: { enabled: true, connectionId: 123, kbIds: ['kb-1'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'DEGRADE' }
      })
    });
    const box = root.querySelector('[data-cautious-kb]') as HTMLElement;
    expect(box.getAttribute('data-cautious-kb-ok')).toBe('false');
  });

  it('kbEnforced=false 的存量审慎专家：显示「升级并绑定知识库后强制生效」提示（不显示强制状态块）', async () => {
    const root = await mount({ detail: cautiousDetail({ kbEnforced: false }) });
    const box = root.querySelector('[data-cautious-legacy]') as HTMLElement;
    expect(box).not.toBeNull();
    expect(box.textContent).toContain('升级并绑定知识库后强制生效');
    expect(root.querySelector('[data-cautious-kb]')).toBeNull();
  });

  it('非审慎专家：不显示审慎 KB 提示，保留原有知识库 UI 与文案', async () => {
    const root = await mount({ detail: { ...SHARED_DETAIL, cautious: false, kbEnforced: false } });
    expect(root.querySelector('[data-cautious-kb]')).toBeNull();
    expect(root.querySelector('[data-cautious-legacy]')).toBeNull();
    expect(root.textContent).toContain('启用知识来源');
    expect(root.textContent).toContain('让这位专家在回答前查指定的知识库');
  });
});
