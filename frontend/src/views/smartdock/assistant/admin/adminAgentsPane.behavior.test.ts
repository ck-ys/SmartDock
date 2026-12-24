/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertDetailVo, ExpertVo } from '@/api/smartdock/assistant/expert';
import type { SubagentDefVo, SubagentOptionsVo } from '@/api/smartdock/assistant/subagent';

const expertApi = vi.hoisted(() => ({
  listExperts: vi.fn(),
  getExpert: vi.fn(),
  updateExpert: vi.fn(),
  submitExpert: vi.fn(),
  reviewExpert: vi.fn(),
  getExpertReviews: vi.fn(),
  toggleExpert: vi.fn()
}));
const subagentApi = vi.hoisted(() => ({
  getSubagentDefs: vi.fn(),
  getSubagentOptions: vi.fn(),
  updateSubagentDef: vi.fn(),
  overrideSubagentDef: vi.fn(),
  toggleSubagentDef: vi.fn()
}));
const routerMock = vi.hoisted(() => ({ push: vi.fn(() => Promise.resolve()) }));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...expertApi };
});
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: routerMock.push }) };
});

import { useUserStore } from '@/store/modules/user';
import AdminAgentsPane from './components/AdminAgentsPane.vue';

/**
 * 企业后台「智能体与专家」页签行为测试（二期 WP4 / WP5）。
 * 静态接线守卫在 adminAgentsPane.test.ts；这里真实挂载组件，验证：
 * - 只读 / 仅审核 / 可编辑三种权限下 DOM 里到底有哪些写控件；
 * - 通过 / 驳回先 getExpert 取 lockVersion，再 reviewExpert 的正确顺序与实参；
 * - 停用 / 重新启用与锁冲突提示；
 * - 编辑弹窗字段顺序、按钮集合与保存状态机（pending 不再 submit，非 pending 补 submit）；
 * - 子智能体行内改模型 / 启用走 updateSubagentDef / toggleSubagentDef 且保留其它字段；
 * - 读取失败提示与重试。
 */

const PERM_CONFIG = 'smartdock:assistant:config';
const PERM_EDIT = 'smartdock:assistant:subagent:edit';
const PERM_REVIEW = 'smartdock:assistant:expert:review';

function makeExpert(partial: Partial<ExpertVo> & Pick<ExpertVo, 'id' | 'name' | 'publishStatus'>): ExpertVo {
  return {
    slug: `slug-${partial.id}`,
    color: '#2f5fd0',
    category: '法务合规',
    tags: [],
    quickPrompts: [],
    description: '简介',
    sourceKind: 'manual',
    builtin: false,
    enabled: true,
    canEdit: true,
    ownerId: 7,
    ownerName: '管理员',
    icon: null,
    ...partial
  };
}

const SHARED = makeExpert({ id: 101, name: '合同审阅', publishStatus: 'shared', icon: 'lucide:file-text', tags: ['条款'] });
const DISABLED = makeExpert({
  id: 102,
  name: '竞品信息摘要',
  publishStatus: 'disabled',
  enabled: false,
  icon: '📄',
  ownerName: '管理员'
});
const PENDING = makeExpert({ id: 103, name: '制度问答', publishStatus: 'pending', icon: null, ownerName: '张三' });
const REJECTED = makeExpert({ id: 104, name: '差旅报销顾问', publishStatus: 'rejected', ownerName: '张三' });
const DRAFT = makeExpert({ id: 105, name: '会议纪要助手', publishStatus: 'draft', ownerName: '张三' });
const ALL_EXPERTS = [SHARED, DISABLED, PENDING, REJECTED, DRAFT];

function detailOf(row: ExpertVo, extra: Partial<ExpertDetailVo> = {}): ExpertDetailVo {
  return {
    ...row,
    lastRejectReason: null,
    lockVersion: 5,
    publishedAt: null,
    toolsMode: 'all',
    toolCount: null,
    systemPrompt: '你是专家',
    modelConfigId: null,
    thinkTier: null,
    allowedTools: [],
    injectConventions: false,
    ...extra
  };
}

const SUB_CUSTOM: SubagentDefVo = {
  id: 201,
  slug: 'custom-one',
  name: '自定义子体',
  color: '#1f8a5b',
  modelConfigId: '1',
  modelName: 'deepseek-chat',
  thinkTier: 'balanced',
  description: '自定义描述',
  toolsMode: 'all',
  allowedTools: [],
  systemPrompt: '自定义提示词',
  injectConventions: false,
  enabled: true,
  builtin: false,
  sort: 2,
  canEdit: true
};

const SUB_BUILTIN: SubagentDefVo = {
  id: 202,
  slug: 'general-exec',
  name: '通用执行',
  color: '#2f5fd0',
  modelConfigId: null,
  modelName: null,
  thinkTier: null,
  description: '内置描述',
  toolsMode: 'custom',
  allowedTools: ['read_file'],
  systemPrompt: '内置提示词',
  injectConventions: true,
  enabled: true,
  builtin: true,
  sort: 1,
  canEdit: true
};

const OPTIONS: SubagentOptionsVo = {
  models: [{ configId: '1', modelName: 'deepseek-chat', provider: 'deepseek', label: 'DeepSeek Chat' }],
  tools: [{ name: 'read_file', label: '读文件', group: '查询' }],
  expertTools: [
    { name: 'read_file', label: '读文件', group: '查询' },
    { name: 'doc_toolbox', label: '文档工具箱', group: '写操作' }
  ]
};

function R(items: ExpertVo[]) {
  return { code: 200, msg: '操作成功', data: { items } };
}

let app: App | null = null;
let host: HTMLElement | null = null;
let pendingCounts: Array<number | null> = [];

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function unmount(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
}

async function mountPane(perms: string[]): Promise<HTMLElement> {
  unmount();
  useUserStore().permissions = perms;
  pendingCounts = [];
  host = document.createElement('div');
  document.body.appendChild(host);
  const paneRef = ref<{ ensureLoaded: () => void } | null>(null);
  app = createApp({
    setup() {
      return () =>
        h(AdminAgentsPane, {
          ref: paneRef,
          onPendingCount: (count: number | null) => pendingCounts.push(count)
        });
    }
  });
  app.mount(host);
  await flush(4);
  paneRef.value?.ensureLoaded();
  await flush(20);
  return host;
}

function expertRow(root: HTMLElement, name: string): HTMLElement {
  const rows = Array.from(root.querySelectorAll<HTMLElement>('.ag-table-experts tbody tr'));
  const row = rows.find((tr) => (tr.textContent ?? '').includes(name));
  if (!row) throw new Error(`找不到专家行：${name}`);
  return row;
}

function actionTexts(row: HTMLElement): string[] {
  return Array.from(row.querySelectorAll<HTMLButtonElement>('.ag-cell-actions button')).map((b) => (b.textContent ?? '').trim());
}

function clickAction(root: HTMLElement, name: string, label: string): void {
  const row = expertRow(root, name);
  const btn = Array.from(row.querySelectorAll<HTMLButtonElement>('.ag-cell-actions button')).find(
    (b) => (b.textContent ?? '').trim() === label
  );
  if (!btn) throw new Error(`找不到操作按钮「${label}」（${name}）`);
  btn.click();
}

function pendingRow(root: HTMLElement, name: string): HTMLElement {
  const rows = Array.from(root.querySelectorAll<HTMLElement>('.ag-pending-row'));
  const row = rows.find((li) => (li.textContent ?? '').includes(name));
  if (!row) throw new Error(`找不到待审核行：${name}`);
  return row;
}

function pendingButtons(root: HTMLElement, name: string): string[] {
  return Array.from(pendingRow(root, name).querySelectorAll<HTMLButtonElement>('.ag-actions button')).map((b) =>
    (b.textContent ?? '').trim()
  );
}

function subagentRow(root: HTMLElement, name: string): HTMLElement {
  const rows = Array.from(root.querySelectorAll<HTMLElement>('.ag-table-subagents tbody tr'));
  const row = rows.find((tr) => (tr.textContent ?? '').includes(name));
  if (!row) throw new Error(`找不到子智能体行：${name}`);
  return row;
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.clearAllMocks();
  expertApi.listExperts.mockResolvedValue(R(ALL_EXPERTS));
  expertApi.getExpert.mockImplementation((id: number | string) =>
    Promise.resolve(detailOf(ALL_EXPERTS.find((e) => String(e.id) === String(id)) ?? SHARED))
  );
  expertApi.updateExpert.mockImplementation((_id: number | string, bo: Record<string, unknown>) =>
    Promise.resolve(detailOf({ ...SHARED, ...(bo as Partial<ExpertVo>) }, { publishStatus: 'pending' }))
  );
  expertApi.submitExpert.mockImplementation((id: number | string) =>
    Promise.resolve(detailOf(ALL_EXPERTS.find((e) => String(e.id) === String(id)) ?? SHARED, { publishStatus: 'pending' }))
  );
  expertApi.reviewExpert.mockImplementation((id: number | string) =>
    Promise.resolve(detailOf(ALL_EXPERTS.find((e) => String(e.id) === String(id)) ?? PENDING, { publishStatus: 'shared' }))
  );
  expertApi.getExpertReviews.mockResolvedValue([]);
  expertApi.toggleExpert.mockImplementation((id: number | string, enabled: boolean) =>
    Promise.resolve(
      detailOf(ALL_EXPERTS.find((e) => String(e.id) === String(id)) ?? SHARED, {
        enabled,
        publishStatus: enabled ? 'shared' : 'disabled'
      })
    )
  );
  subagentApi.getSubagentDefs.mockResolvedValue({ custom: [SUB_CUSTOM], builtin: [SUB_BUILTIN] });
  subagentApi.getSubagentOptions.mockResolvedValue(OPTIONS);
  subagentApi.updateSubagentDef.mockImplementation((_id: number | string, bo: Record<string, unknown>) =>
    Promise.resolve({ ...SUB_CUSTOM, ...(bo as Partial<SubagentDefVo>) })
  );
  subagentApi.overrideSubagentDef.mockImplementation((_id: number | string, bo: Record<string, unknown>) =>
    Promise.resolve({ ...SUB_CUSTOM, ...(bo as Partial<SubagentDefVo>) })
  );
  subagentApi.toggleSubagentDef.mockImplementation((_id: number | string, enabled: boolean) =>
    Promise.resolve({ ...SUB_CUSTOM, enabled })
  );
});

afterEach(() => {
  unmount();
  vi.restoreAllMocks();
});

describe('AdminAgentsPane · 只读态不渲染写控件', () => {
  it('只有 config：无模型/推理档下拉、无启用开关；专家操作只留去工作台；待审核队列只留查看/去工作台', async () => {
    const root = await mountPane([PERM_CONFIG]);

    expect(root.querySelector('.ag-tip-warn')?.textContent ?? '').toContain('当前账号只读');
    expect(root.querySelectorAll('select').length).toBe(0);
    expect(root.querySelectorAll('.ag-model-select').length).toBe(0);
    expect(root.querySelectorAll('.ag-tier-select').length).toBe(0);
    expect(root.querySelectorAll('.ag-switch').length).toBe(0);

    const subTable = root.querySelector('.ag-table-subagents') as HTMLElement;
    expect(subTable).not.toBeNull();
    expect(subTable.textContent ?? '').toContain('DeepSeek Chat');
    expect(subTable.textContent ?? '').toContain('已启用');
    expect(subTable.textContent ?? '').toContain('去工作台查看 →');

    expect(actionTexts(expertRow(root, SHARED.name))).toEqual(['去工作台处理 →']);
    expect(actionTexts(expertRow(root, PENDING.name))).toEqual(['去工作台处理 →']);
    expect(pendingButtons(root, PENDING.name)).toEqual(['查看', '去工作台处理 →']);
    expect(root.textContent ?? '').toContain('当前账号只读：只展示清单与状态');
    expect(root.querySelector('.ag-edit-modal')).toBeNull();
    expect(root.querySelector('.ag-ef-submit')).toBeNull();
    expect(root.querySelector('.ag-reject-reason')).toBeNull();
  });

  it('只有 expert:review（无 subagent:edit）：子智能体仍只读；待审核行有通过/驳回/审核记录，共享行回落去工作台', async () => {
    const root = await mountPane([PERM_CONFIG, PERM_REVIEW]);

    expect(root.querySelectorAll('.ag-model-select').length).toBe(0);
    expect(root.querySelectorAll('.ag-tier-select').length).toBe(0);
    expect(root.querySelectorAll('.ag-switch').length).toBe(0);
    expect(root.querySelector('.ag-tip-warn')).toBeNull();

    expect(actionTexts(expertRow(root, PENDING.name))).toEqual(['通过', '驳回', '审核记录']);
    expect(actionTexts(expertRow(root, SHARED.name))).toEqual(['去工作台处理 →']);
    expect(pendingButtons(root, PENDING.name)).toEqual(['查看', '审核记录', '驳回', '通过']);
  });

  it('只有编辑权（无审核权）：待审核队列不出现审核专属按钮，与行内「编辑」口径一致', async () => {
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);

    expect(actionTexts(expertRow(root, PENDING.name))).toEqual(['编辑']);
    expect(pendingButtons(root, PENDING.name)).toEqual(['查看', '去工作台处理 →']);
    expect(pendingRow(root, PENDING.name).textContent ?? '').not.toContain('审核记录');
    expect(expertApi.reviewExpert).not.toHaveBeenCalled();
  });

  it('同时有 subagent:edit 与 expert:review：子智能体出下拉与开关；专家行按状态出操作按钮与头像图标', async () => {
    const root = await mountPane([PERM_CONFIG, PERM_EDIT, PERM_REVIEW]);

    expect(root.querySelectorAll('.ag-model-select').length).toBe(2);
    expect(root.querySelectorAll('.ag-tier-select').length).toBe(2);
    expect(root.querySelectorAll('.ag-switch').length).toBe(2);

    expect(actionTexts(expertRow(root, SHARED.name))).toEqual(['编辑', '停用']);
    expect(actionTexts(expertRow(root, DISABLED.name))).toEqual(['编辑', '重新启用']);
    expect(actionTexts(expertRow(root, PENDING.name))).toEqual(['通过', '驳回', '审核记录', '编辑']);
    expect(actionTexts(expertRow(root, REJECTED.name))).toEqual(['编辑']);
    expect(actionTexts(expertRow(root, DRAFT.name))).toEqual(['查看']);

    expect(expertRow(root, SHARED.name).querySelector('.ea .pico.is-lucide')).not.toBeNull();
    expect(expertRow(root, DISABLED.name).querySelector('.ea .pico.is-emoji')?.textContent).toBe('📄');
    expect(expertRow(root, PENDING.name).querySelector('.ea .pico')).toBeNull();
  });
});

describe('AdminAgentsPane · 通过 / 驳回 / 启停', () => {
  it('通过：先 getExpert 取 lockVersion 再 reviewExpert(approve, reason 空, lockVersion)；成功后刷新并回传待审核数', async () => {
    expertApi.getExpert.mockResolvedValue(detailOf(PENDING, { lockVersion: 7 }));
    expertApi.reviewExpert.mockResolvedValue(detailOf(PENDING, { publishStatus: 'shared' }));
    const root = await mountPane([PERM_CONFIG, PERM_REVIEW]);
    expect(pendingCounts[pendingCounts.length - 1]).toBe(1);

    expertApi.getExpert.mockClear();
    expertApi.reviewExpert.mockClear();
    const listBefore = expertApi.listExperts.mock.calls.length;
    expertApi.listExperts.mockResolvedValueOnce(R([SHARED, DISABLED, REJECTED, DRAFT]));

    clickAction(root, PENDING.name, '通过');
    await flush(20);

    expect(expertApi.getExpert).toHaveBeenCalledWith(PENDING.id);
    expect(expertApi.reviewExpert).toHaveBeenCalledWith(PENDING.id, { decision: 'approve', reason: '', lockVersion: 7 });
    expect(expertApi.getExpert.mock.invocationCallOrder[0]).toBeLessThan(expertApi.reviewExpert.mock.invocationCallOrder[0]);
    expect(expertApi.listExperts.mock.calls.length).toBe(listBefore + 1);
    expect(pendingCounts[pendingCounts.length - 1]).toBe(0);
    expect(root.querySelector('.ag-pending-row')).toBeNull();
  });

  it('通过：getExpert 返回 null 时不调 reviewExpert，显示读取失败', async () => {
    expertApi.getExpert.mockResolvedValueOnce(null);
    const root = await mountPane([PERM_CONFIG, PERM_REVIEW]);
    expertApi.reviewExpert.mockClear();

    clickAction(root, PENDING.name, '通过');
    await flush(20);

    expect(expertApi.reviewExpert).not.toHaveBeenCalled();
    expect(root.querySelector('.ag-row-error')?.textContent ?? '').toContain('专家详情读取失败');
  });

  it('驳回：空原因不发请求；填原因后先 getExpert 再 reviewExpert(reject, 去空白原因, lockVersion)，成功关闭并刷新', async () => {
    expertApi.getExpert.mockResolvedValue(detailOf(PENDING, { lockVersion: 9 }));
    expertApi.reviewExpert.mockResolvedValue(detailOf(PENDING, { publishStatus: 'rejected' }));
    const root = await mountPane([PERM_CONFIG, PERM_REVIEW]);
    expertApi.getExpert.mockClear();
    expertApi.reviewExpert.mockClear();

    clickAction(root, PENDING.name, '驳回');
    await flush(8);
    const reason = root.querySelector('.ag-reject-reason') as HTMLTextAreaElement;
    expect(reason).not.toBeNull();
    const submit = root.querySelector('.ag-modal-foot .is-danger') as HTMLButtonElement;
    expect(submit).not.toBeNull();

    submit.click();
    await flush(8);
    expect(root.querySelector('.ag-form-error')?.textContent ?? '').toContain('请填写驳回原因');
    expect(expertApi.getExpert).not.toHaveBeenCalled();
    expect(expertApi.reviewExpert).not.toHaveBeenCalled();

    reason.value = ' 缺少风险条款 ';
    reason.dispatchEvent(new Event('input', { bubbles: true }));
    await flush(4);
    const listBefore = expertApi.listExperts.mock.calls.length;
    expertApi.listExperts.mockResolvedValueOnce(R([SHARED, DISABLED, REJECTED, DRAFT]));

    submit.click();
    await flush(20);
    expect(expertApi.getExpert).toHaveBeenCalledWith(PENDING.id);
    expect(expertApi.reviewExpert).toHaveBeenCalledWith(PENDING.id, {
      decision: 'reject',
      reason: '缺少风险条款',
      lockVersion: 9
    });
    expect(expertApi.getExpert.mock.invocationCallOrder[0]).toBeLessThan(expertApi.reviewExpert.mock.invocationCallOrder[0]);
    expect(expertApi.listExperts.mock.calls.length).toBe(listBefore + 1);
    expect(root.querySelector('.ag-reject-reason')).toBeNull();
  });

  it('停用 / 重新启用：分别调 toggleExpert(id,false/true) 并刷新；锁冲突提示「别人刚改过」并刷新', async () => {
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);

    clickAction(root, SHARED.name, '停用');
    await flush(20);
    expect(expertApi.toggleExpert).toHaveBeenCalledWith(SHARED.id, false);

    expertApi.toggleExpert.mockClear();
    clickAction(root, DISABLED.name, '重新启用');
    await flush(20);
    expect(expertApi.toggleExpert).toHaveBeenCalledWith(DISABLED.id, true);

    expertApi.toggleExpert.mockClear();
    expertApi.toggleExpert.mockRejectedValueOnce({ code: 409, msg: '专家已被其他人修改，请刷新后重试' });
    const listBefore = expertApi.listExperts.mock.calls.length;
    clickAction(root, SHARED.name, '停用');
    await flush(20);
    expect(root.textContent ?? '').toContain('别人刚改过，请刷新后重试');
    expect(expertApi.listExperts.mock.calls.length).toBe(listBefore + 1);
  });
});

describe('AdminAgentsPane · 后台编辑专家弹窗', () => {
  it('弹窗：标题 / 回待审核提示 / 字段顺序 / 按钮集合；恢复默认图标后保存请求体 icon=null', async () => {
    expertApi.getExpert.mockResolvedValueOnce(
      detailOf(SHARED, {
        lockVersion: 5,
        icon: 'lucide:file-text',
        tags: ['条款'],
        quickPrompts: ['帮我审合同'],
        description: '逐条审合同条款',
        systemPrompt: '你是合同审阅专家'
      })
    );
    expertApi.updateExpert.mockResolvedValueOnce(detailOf(SHARED, { publishStatus: 'pending', lockVersion: 6 }));
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);
    expertApi.updateExpert.mockClear();
    expertApi.submitExpert.mockClear();

    clickAction(root, SHARED.name, '编辑');
    await flush(16);
    const modal = root.querySelector('.ag-edit-modal') as HTMLElement;
    expect(modal).not.toBeNull();
    expect(modal.querySelector('.ag-modal-title')?.textContent?.trim()).toBe('编辑专家 · 合同审阅');
    expect(modal.querySelector('.ag-ef-notice')?.textContent ?? '').toContain(
      '保存后会回到待审核，审核通过前大家暂时用不了这位专家'
    );
    expect(modal.querySelector('.ag-ef-avatar-title')?.textContent?.trim()).toBe('内置图标 · 文本文档');

    const ordered: string[] = [];
    for (const el of Array.from(modal.querySelectorAll<HTMLElement>('[data-field]'))) {
      const field = el.getAttribute('data-field') ?? '';
      const isFieldBox = el.matches('input,textarea,select') || el.matches('div.ag-ef-field');
      if (isFieldBox && !ordered.includes(field)) ordered.push(field);
    }
    expect(ordered).toEqual([
      'name',
      'category',
      'avatar',
      'color',
      'tagInput',
      'quickPrompts',
      'description',
      'systemPrompt',
      'model',
      'tier',
      'tools'
    ]);

    const footButtons = Array.from(modal.querySelectorAll<HTMLButtonElement>('.ag-ef-foot button')).map((b) =>
      (b.textContent ?? '').trim()
    );
    expect(footButtons).toEqual(['取消', '保存并提交审核']);
    expect(modal.textContent ?? '').not.toContain('保存草稿');

    const resetBtn = Array.from(modal.querySelectorAll<HTMLButtonElement>('.ag-ef-avatar-btn')).find((b) =>
      (b.textContent ?? '').includes('恢复默认')
    ) as HTMLButtonElement;
    expect(resetBtn).not.toBeUndefined();
    expect(resetBtn.disabled).toBe(false);
    resetBtn.click();
    await flush(4);
    expect(modal.querySelector('.ag-ef-avatar-title')?.textContent?.trim()).toBe('未选择（默认色块 + 名字首字）');

    (modal.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(20);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = expertApi.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(SHARED.id);
    expect(payload.lockVersion).toBe(5);
    expect(Object.prototype.hasOwnProperty.call(payload, 'icon')).toBe(true);
    expect(payload.icon).toBeNull();
    expect(expertApi.submitExpert).not.toHaveBeenCalled();
    expect(root.querySelector('.ag-edit-modal')).toBeNull();
  });

  it('保存状态机：update 返回非 pending 时补调 submitExpert；update 返回 null 报保存失败且不提交', async () => {
    expertApi.getExpert.mockResolvedValueOnce(detailOf(REJECTED, { lockVersion: 3 }));
    expertApi.updateExpert.mockResolvedValueOnce(detailOf(REJECTED, { publishStatus: 'rejected' }));
    expertApi.submitExpert.mockResolvedValueOnce(detailOf(REJECTED, { publishStatus: 'pending' }));
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);
    expertApi.updateExpert.mockClear();
    expertApi.submitExpert.mockClear();

    clickAction(root, REJECTED.name, '编辑');
    await flush(16);
    (root.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(20);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    expect(expertApi.submitExpert).toHaveBeenCalledWith(REJECTED.id);
    expect(root.querySelector('.ag-edit-modal')).toBeNull();

    unmount();
    expertApi.getExpert.mockResolvedValue(detailOf(SHARED));
    expertApi.updateExpert.mockReset();
    expertApi.updateExpert.mockResolvedValue(null);
    expertApi.submitExpert.mockClear();
    const root2 = await mountPane([PERM_CONFIG, PERM_EDIT]);
    clickAction(root2, SHARED.name, '编辑');
    await flush(16);
    (root2.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(20);
    expect(root2.querySelector('.ag-ef-error')?.textContent ?? '').toContain('保存失败，请稍后重试');
    expect(expertApi.submitExpert).not.toHaveBeenCalled();
    expect(root2.querySelector('.ag-edit-modal')).not.toBeNull();
  });

  it('保存遇乐观锁冲突：提示「别人刚改过，请刷新后重试」', async () => {
    expertApi.getExpert.mockResolvedValueOnce(detailOf(SHARED, { lockVersion: 5 }));
    expertApi.updateExpert.mockRejectedValueOnce({ code: 409, msg: '专家已被其他人修改，请刷新后重试' });
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);
    expertApi.submitExpert.mockClear();

    clickAction(root, SHARED.name, '编辑');
    await flush(16);
    (root.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(20);
    expect(root.querySelector('.ag-ef-error')?.textContent ?? '').toContain('别人刚改过，请刷新后重试');
    expect(expertApi.submitExpert).not.toHaveBeenCalled();
  });
});

describe('AdminAgentsPane · 子智能体轻治理与读取失败', () => {
  it('行内改模型 / 推理档走窄接口 overrideSubagentDef（只传两项）；启用走 toggleSubagentDef', async () => {
    const root = await mountPane([PERM_CONFIG, PERM_EDIT]);
    const row = subagentRow(root, SUB_CUSTOM.name);
    const select = row.querySelector('.ag-model-select') as HTMLSelectElement;
    expect(select.value).toBe('1');

    select.value = '';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(20);
    expect(subagentApi.updateSubagentDef).not.toHaveBeenCalled();
    expect(subagentApi.overrideSubagentDef).toHaveBeenCalledTimes(1);
    expect(subagentApi.overrideSubagentDef).toHaveBeenNthCalledWith(1, SUB_CUSTOM.id, {
      modelConfigId: null,
      thinkTier: 'balanced'
    });

    const tier = row.querySelector('.ag-tier-select') as HTMLSelectElement;
    tier.value = 'deep';
    tier.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(20);
    expect(subagentApi.updateSubagentDef).not.toHaveBeenCalled();
    expect(subagentApi.overrideSubagentDef).toHaveBeenLastCalledWith(SUB_CUSTOM.id, {
      modelConfigId: null,
      thinkTier: 'deep'
    });

    subagentApi.toggleSubagentDef.mockClear();
    const sw = row.querySelector('.ag-switch') as HTMLButtonElement;
    expect(sw.getAttribute('aria-checked')).toBe('true');
    sw.click();
    await flush(20);
    expect(subagentApi.toggleSubagentDef).toHaveBeenCalledWith(SUB_CUSTOM.id, false);
    expect(sw.getAttribute('aria-checked')).toBe('false');
  });

  it('读取失败：红提示条出现且已加载的子智能体保留；点重试重新拉取专家列表', async () => {
    expertApi.listExperts.mockRejectedValueOnce({ msg: '服务不可用' });
    const root = await mountPane([PERM_CONFIG]);

    expect(root.querySelector('.ag-tip-error')?.textContent ?? '').toContain('智能体与专家清单没读出来');
    expect(root.querySelector('.ag-table-subagents')).not.toBeNull();
    const retry = root.querySelector<HTMLButtonElement>('.ag-tip-retry') as HTMLButtonElement;
    expect(retry).not.toBeNull();

    expertApi.listExperts.mockResolvedValueOnce(R([SHARED, PENDING]));
    retry.click();
    await flush(20);
    expect(expertApi.listExperts.mock.calls.length).toBe(2);
    expect(root.querySelector('.ag-tip-error')).toBeNull();
    expect(root.querySelector('.ag-table-experts')).not.toBeNull();
  });
});
