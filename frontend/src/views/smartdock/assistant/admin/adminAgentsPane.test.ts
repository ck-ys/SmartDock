/**
 * @vitest-environment jsdom
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertDetailVo, ExpertVo } from '@/api/smartdock/assistant/expert';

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
const knowledgeApi = vi.hoisted(() => ({
  getKbConnection: vi.fn(),
  listKbKnowledgeBases: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...expertApi };
});
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);
vi.mock('@/api/smartdock/assistant/knowledge', () => knowledgeApi);
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: vi.fn(() => Promise.resolve()) }) };
});

import { useUserStore } from '@/store/modules/user';
import AdminAgentsPane from './components/AdminAgentsPane.vue';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PANE = fs.readFileSync(path.resolve(HERE, 'components/AdminAgentsPane.vue'), 'utf8');
const NAV = fs.readFileSync(path.resolve(HERE, 'components/AdminNav.vue'), 'utf8');
const FORM = fs.readFileSync(path.resolve(HERE, '../../agent/experts/ExpertForm.vue'), 'utf8');

/**
 * 管理页第 6 个页签「智能体与专家」接线守卫（二期 WP4）。
 * 纯读源码钉结构：真实视觉 / 390 / 双角色由主代理真机验，这里防接线被改回去。
 */
describe('AdminAgentsPane：复用现有接口封装与组件', () => {
  it('走 expert.ts / subagent.ts 现有封装，不新建请求层', () => {
    expect(PANE).toContain("from '@/api/smartdock/assistant/expert'");
    expect(PANE).toContain("from '@/api/smartdock/assistant/subagent'");
    expect(PANE).not.toContain('axios');
    expect(PANE).not.toContain("from '@/utils/request'");
    for (const fn of [
      'listExperts',
      'getExpert',
      'updateExpert',
      'submitExpert',
      'reviewExpert',
      'getExpertReviews',
      'toggleExpert',
      'getSubagentDefs',
      'getSubagentOptions',
      'overrideSubagentDef',
      'toggleSubagentDef'
    ]) {
      expect(PANE).toContain(fn);
    }
  });

  it('复用 ExpertAvatar / ProjectIconPicker / StatusPill / SectionCard', () => {
    expect(PANE).toContain("import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';");
    expect(PANE).toContain("import ProjectIconPicker from '@/components/Assistant/ProjectIconPicker.vue';");
    expect(PANE).toContain("import StatusPill from './StatusPill.vue';");
    expect(PANE).toContain("import SectionCard from './SectionCard.vue';");
    expect(PANE).toContain(':icon="row.icon"');
  });
});

describe('只读态与权限门', () => {
  it('只读态顶部提示条 + 写控件按权限隐藏 + 操作列只留去工作台', () => {
    expect(PANE).toContain('isAgentsReadOnly');
    expect(PANE).toContain('v-if="readOnly"');
    expect(PANE).toContain('ADMIN_AGENTS_COPY.readonlyTip');
    expect(PANE).toContain('ADMIN_AGENTS_COPY.readonlyExpertFooter');
    expect(PANE).toContain('canEditSubagents');
    expect(PANE).toContain("canEditSubagents ? '去工作台改全部字段 →' : '去工作台查看 →'");
    expect(PANE).toContain('pendingQueueActions(');
    expect(PANE).toContain('expertAdminActions(');
    expect(PANE).toContain('canEditExpertRow');
    expect(PANE).toContain('canManageExperts');
    expect(PANE).toContain('canReviewExperts');
  });

  it('不摆新建入口，也没有保存草稿按钮', () => {
    expect(PANE).not.toContain('createExpert');
    expect(PANE).not.toContain('createSubagentDef');
    expect(PANE).not.toContain('保存草稿');
    expect(PANE).not.toContain('新建专家');
    expect(PANE).not.toMatch(/<button[^>]*>\s*(?:＋\s*)?新建/);
  });
});

describe('后台编辑专家弹窗：字段顺序与工作台一致，按钮只有取消 / 保存并提交审核', () => {
  it('字段顺序：名称 → 分类 → 头像 → 头像颜色 → 标签 → 示例问法 → 简介 → 人设 → 模型 → 推理档位 → 工具 → 知识来源', () => {
    const fields = [...PANE.matchAll(/data-field="([^"]+)"/g)].map((m) => m[1]);
    const expected = [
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
      'tools',
      'kbEnabled',
      'kbConnectionId',
      'kbIds',
      'kbTopK',
      'kbScoreThreshold',
      'kbFailurePolicy'
    ];
    const positions = expected.map((f) => fields.indexOf(f));
    expect(positions.every((i) => i >= 0)).toBe(true);
    expect([...positions].sort((a, b) => a - b)).toEqual(positions);
  });

  it('编辑弹窗控件级字段顺序与 ExpertForm 标签顺序逐项一致，且没有多余 / 重复字段', () => {
    const editTpl = PANE.slice(PANE.indexOf('<!-- 编辑专家弹窗 -->'), PANE.indexOf('<script setup'));
    expect(editTpl.length).toBeGreaterThan(100);

    const controlMatches = [...editTpl.matchAll(/<(?:input|textarea|select)\b[^>]*\bdata-field="([^"]+)"/g)].map((m) => ({
      field: m[1],
      index: m.index ?? 0
    }));
    const divMatches = [...editTpl.matchAll(/<div[^>]*\bdata-field="(avatar|color)"/g)].map((m) => ({
      field: m[1],
      index: m.index ?? 0
    }));
    expect(controlMatches.map((m) => m.field)).toEqual([
      'name',
      'category',
      'tagInput',
      'quickPrompts',
      'description',
      'systemPrompt',
      'model',
      'tier',
      'tools',
      'kbEnabled',
      'kbConnectionId',
      'kbIds',
      'kbTopK',
      'kbScoreThreshold',
      'kbFailurePolicy'
    ]);
    expect(divMatches.map((m) => m.field)).toEqual(['avatar', 'color']);
    expect(
      [...controlMatches, ...divMatches]
        .sort((a, b) => a.index - b.index)
        .map((m) => m.field)
    ).toEqual([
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
      'tools',
      'kbEnabled',
      'kbConnectionId',
      'kbIds',
      'kbTopK',
      'kbScoreThreshold',
      'kbFailurePolicy'
    ]);

    const labelsOfTpl = (tpl: string): string[] =>
      [...tpl.matchAll(/<(?:label|span)\b[^>]*class="(?:ag-)?ef-label"[^>]*>\s*([^<]+?)\s*<\/(?:label|span)>/g)].map((m) =>
        m[1].trim()
      );
    const adminLabels = labelsOfTpl(editTpl);
    const formTpl = FORM.slice(FORM.indexOf('<template>'), FORM.lastIndexOf('</template>'));
    const formLabels = labelsOfTpl(formTpl);
    expect(adminLabels).toEqual([
      '名称',
      '分类',
      '头像',
      '头像颜色',
      '标签',
      '示例问法',
      '简介',
      '人设',
      '模型',
      '推理档位',
      '工具',
      '自定义工具白名单',
      '连接',
      '可查询的知识库',
      '每次最多取',
      '相似度门槛',
      '故障策略'
    ]);
    expect(adminLabels).toEqual(formLabels);

    const controlFieldsOfTpl = (tpl: string): string[] =>
      [...tpl.matchAll(/<(?:input|textarea|select)\b[^>]*\bdata-field="([^"]+)"/g)].map((m) => m[1]);
    const adminControlFields = controlFieldsOfTpl(editTpl);
    const formControlFields = controlFieldsOfTpl(formTpl);
    expect(formControlFields.length).toBeGreaterThan(0);
    let cursor = -1;
    for (const field of formControlFields) {
      const idx = adminControlFields.indexOf(field, cursor + 1);
      expect(idx, `ExpertForm 控件字段 ${field} 应按同序出现在编辑弹窗`).toBeGreaterThan(cursor);
      cursor = idx;
    }
  });

  it('编辑弹窗底部按钮集合固定为 取消 / 保存并提交审核（无保存草稿、无新建）', () => {
    const editTpl = PANE.slice(PANE.indexOf('<!-- 编辑专家弹窗 -->'), PANE.indexOf('<script setup'));
    const footerStart = editTpl.indexOf('<footer class="ag-ef-foot">');
    const footerEnd = editTpl.indexOf('</footer>', footerStart);
    expect(footerStart).toBeGreaterThan(-1);
    expect(footerEnd).toBeGreaterThan(footerStart);
    const footer = editTpl.slice(footerStart, footerEnd);
    expect((footer.match(/<button\b/g) ?? []).length).toBe(2);
    expect([...footer.matchAll(/<button\b[^>]*class="([^"]+)"/g)].map((m) => m[1])).toEqual([
      'ag-btn ag-ef-cancel',
      'ag-btn ag-ef-submit'
    ]);
    expect(footer).toContain('取消');
    expect(footer).toContain('保存并提交审核');
    expect(footer).not.toContain('保存草稿');
    expect(footer).not.toContain('新建');
    expect(editTpl).not.toContain('保存草稿');
    expect(editTpl).toContain('选择图标');
    expect(editTpl).toContain('恢复默认');
  });

  it('复用 ExpertForm 同款纯函数与图标选择器；保存走 update → 必要时 submit', () => {
    for (const s of [
      'expertDetailToForm',
      'emptyExpertForm',
      'validateExpertForm',
      'buildExpertBo',
      'addExpertTag',
      'EXPERT_COLOR_OPTIONS',
      'expertIconLabel',
      'expertSaveErrorMessage',
      'shouldSubmitAfterUpdate',
      'updateExpert',
      'submitExpert',
      'ProjectIconPicker',
      ':apply-icon="applyExpertIcon"',
      '选择图标',
      '恢复默认'
    ]) {
      expect(PANE).toContain(s);
    }
    expect(PANE).toContain('保存并提交审核');
    expect(PANE).toContain('取消');
  });

  it('编辑弹窗有顶部回待审核提示，标题带「编辑专家 · 」', () => {
    expect(PANE).toContain('editPendingNotice');
    expect(PANE).toContain('editTitle');
    expect(PANE).toContain('ADMIN_AGENTS_COPY.editDialogPrefix');
  });
});

describe('后台编辑专家弹窗：知识来源分节与 ExpertForm 对齐', () => {
  it('复用 knowledge.ts 连接/知识库接口与 expert.ts 纯函数，不新建请求层', () => {
    expect(PANE).toContain("from '@/api/smartdock/assistant/knowledge'");
    for (const s of [
      'getKbConnection',
      'listKbKnowledgeBases',
      'normalizeKbConnection',
      'normalizeKbKnowledgeBases',
      'kbConnectionLabel',
      'kbBindingSummary',
      'expertDetailToForm',
      'validateExpertForm',
      'buildExpertBo'
    ]) {
      expect(PANE).toContain(s);
    }
    expect(PANE).not.toContain('axios');
    expect(PANE).not.toContain("from '@/utils/request'");
  });

  it('模板含启用 / 连接 / 知识库多选 / 每次最多取 / 门槛 / 故障策略及加载 / 未配置 / 失败 / 只读态', () => {
    const editTpl = PANE.slice(PANE.indexOf('<!-- 编辑专家弹窗 -->'), PANE.indexOf('<script setup'));
    for (const s of [
      'data-field="kbEnabled"',
      'data-field="kbConnectionId"',
      'data-field="kbTopK"',
      'data-field="kbScoreThreshold"',
      'data-field="kbFailurePolicy"',
      'data-kb-state="loading"',
      'data-kb-state="unconfigured"',
      'data-kb-state="list-loading"',
      'data-kb-state="list-empty"',
      'data-kb-readonly',
      'editKbConnectionError',
      'editKbListError',
      'toggleEditKb',
      'loadEditKb',
      'loadEditKbList',
      'editKbReadonlySummary',
      'editReadonly'
    ]) {
      expect(editTpl).toContain(s);
    }
    expect(editTpl).toContain('启用知识来源');
    expect(editTpl).toContain('知识库不可用时继续回答并说明');
    expect(editTpl).toContain('不回答并提示稍后重试');
  });

  it('打开编辑时加载知识库配置，保存仍经 validateExpertForm + buildExpertBo 保留绑定', () => {
    expect(PANE).toContain('void loadEditKb()');
    expect(PANE).toContain('resetEditKbState()');
    expect(PANE).toContain('const bo = buildExpertBo(editForm, detail.lockVersion)');
    expect(PANE).toContain('validateExpertForm(editForm)');
    expect(PANE).toContain('editReadonly = computed(() => readOnly.value || !canEditGlobal.value)');
  });
});

/* ================= 后台编辑弹窗行为：回填 / 保存不丢绑定 ================= */

const KB_EXPERT: ExpertVo = {
  id: 301,
  slug: 'contract-review',
  name: '合同审阅',
  color: '#2f5fd0',
  category: '法务合规',
  tags: [],
  quickPrompts: [],
  description: '逐条审合同条款',
  sourceKind: 'manual',
  builtin: false,
  enabled: true,
  canEdit: true,
  ownerId: 7,
  ownerName: '管理员',
  icon: null,
  publishStatus: 'shared'
};

const KB_DETAIL: ExpertDetailVo = {
  ...KB_EXPERT,
  lastRejectReason: null,
  lockVersion: 5,
  publishedAt: null,
  toolsMode: 'all',
  toolCount: null,
  systemPrompt: '你是合同审阅专家',
  modelConfigId: null,
  thinkTier: null,
  allowedTools: [],
  injectConventions: false,
  kbBinding: {
    connectionId: 'conn-1',
    kbIds: ['kb-1'],
    topK: 4,
    scoreThreshold: 0.4,
    failurePolicy: 'BLOCK',
    enabled: true
  }
};

const KB_CONNECTION = {
  configured: true,
  id: 'conn-1',
  provider: 'dify',
  providerDisplayName: 'Dify',
  displayName: '主知识库',
  allowedKbIds: ['kb-1', 'kb-2']
};
const KB_LIST = [
  { id: 'kb-1', name: '合同库', documentCount: 12 },
  { id: 'kb-2', name: '制度库', documentCount: null }
];
const KB_PERMS = ['smartdock:assistant:config', 'smartdock:assistant:subagent:edit'];

let app: App | null = null;
let host: HTMLElement | null = null;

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
  host = document.createElement('div');
  document.body.appendChild(host);
  const paneRef = ref<{ ensureLoaded: () => void } | null>(null);
  app = createApp({
    setup() {
      return () => h(AdminAgentsPane, { ref: paneRef });
    }
  });
  app.mount(host);
  await flush(4);
  paneRef.value?.ensureLoaded();
  await flush(20);
  return host;
}

function openEditModal(root: HTMLElement): HTMLElement {
  const rows = Array.from(root.querySelectorAll<HTMLElement>('.ag-table-experts tbody tr'));
  const row = rows.find((tr) => (tr.textContent ?? '').includes(KB_EXPERT.name));
  if (!row) throw new Error('找不到专家行');
  const editBtn = Array.from(row.querySelectorAll<HTMLButtonElement>('.ag-cell-actions button')).find((b) => (b.textContent ?? '').trim() === '编辑');
  if (!editBtn) throw new Error('找不到编辑按钮');
  editBtn.click();
  return root;
}

function setInputValue(input: HTMLInputElement, value: string): void {
  input.value = value;
  input.dispatchEvent(new Event('input', { bubbles: true }));
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.clearAllMocks();
  expertApi.listExperts.mockResolvedValue({ code: 200, msg: '操作成功', data: { items: [KB_EXPERT] } });
  expertApi.getExpert.mockResolvedValue(KB_DETAIL);
  expertApi.updateExpert.mockImplementation((_id: number | string, bo: Record<string, unknown>) =>
    Promise.resolve({ ...KB_DETAIL, ...(bo as Partial<ExpertDetailVo>), publishStatus: 'pending' })
  );
  expertApi.submitExpert.mockResolvedValue({ ...KB_DETAIL, publishStatus: 'pending' });
  expertApi.getExpertReviews.mockResolvedValue([]);
  subagentApi.getSubagentDefs.mockResolvedValue({ custom: [], builtin: [] });
  subagentApi.getSubagentOptions.mockResolvedValue({ models: [], tools: [], expertTools: [] });
  knowledgeApi.getKbConnection.mockResolvedValue(KB_CONNECTION);
  knowledgeApi.listKbKnowledgeBases.mockResolvedValue(KB_LIST);
});

afterEach(() => {
  unmount();
  vi.restoreAllMocks();
});

describe('AdminAgentsPane · 后台编辑回填与保存不丢知识绑定', () => {
  it('打开编辑回填 kbBinding：启用、连接、知识库、topK、门槛、故障策略；原样保存保留绑定', async () => {
    const root = await mountPane(KB_PERMS);
    openEditModal(root);
    await flush(24);

    const modal = root.querySelector('.ag-edit-modal') as HTMLElement;
    expect(modal).not.toBeNull();
    expect((modal.querySelector('input[data-field="kbEnabled"]') as HTMLInputElement).checked).toBe(true);
    expect((modal.querySelector('select[data-field="kbConnectionId"]') as HTMLSelectElement).value).toBe('conn-1');
    expect((modal.querySelector('input[data-kb-id="kb-1"]') as HTMLInputElement).checked).toBe(true);
    expect((modal.querySelector('input[data-kb-id="kb-2"]') as HTMLInputElement).checked).toBe(false);
    expect((modal.querySelector('input[data-field="kbTopK"]') as HTMLInputElement).value).toBe('4');
    expect((modal.querySelector('input[data-field="kbScoreThreshold"]') as HTMLInputElement).value).toBe('0.4');
    expect((modal.querySelector('select[data-field="kbFailurePolicy"]') as HTMLSelectElement).value).toBe('BLOCK');
    expect(modal.textContent ?? '').toContain('合同库');
    expect(modal.textContent ?? '').toContain('制度库');
    expect(modal.textContent ?? '').not.toContain('管理员尚未配置知识库');

    expertApi.updateExpert.mockClear();
    (modal.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(24);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    const [id, payload] = expertApi.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(id).toBe(KB_EXPERT.id);
    expect(payload.kbBinding).toEqual({
      connectionId: 'conn-1',
      kbIds: ['kb-1'],
      topK: 4,
      scoreThreshold: 0.4,
      failurePolicy: 'BLOCK',
      enabled: true
    });
  });

  it('修改知识来源后保存提交更新后的 kbBinding', async () => {
    const root = await mountPane(KB_PERMS);
    openEditModal(root);
    await flush(24);

    const modal = root.querySelector('.ag-edit-modal') as HTMLElement;
    (modal.querySelector('input[data-kb-id="kb-1"]') as HTMLInputElement).click();
    (modal.querySelector('input[data-kb-id="kb-2"]') as HTMLInputElement).click();
    setInputValue(modal.querySelector('input[data-field="kbTopK"]') as HTMLInputElement, '6');
    setInputValue(modal.querySelector('input[data-field="kbScoreThreshold"]') as HTMLInputElement, '0.3');
    const policy = modal.querySelector('select[data-field="kbFailurePolicy"]') as HTMLSelectElement;
    policy.value = 'DEGRADE';
    policy.dispatchEvent(new Event('change', { bubbles: true }));
    await flush(4);

    expertApi.updateExpert.mockClear();
    (modal.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(24);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    const [, payload] = expertApi.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(payload.kbBinding).toEqual({
      connectionId: 'conn-1',
      kbIds: ['kb-2'],
      topK: 6,
      scoreThreshold: 0.3,
      failurePolicy: 'DEGRADE',
      enabled: true
    });
  });

  it('知识库配置读取失败时展示失败态与重试，保存仍保留详情里的既有绑定', async () => {
    knowledgeApi.getKbConnection.mockRejectedValueOnce(new Error('network down'));
    const root = await mountPane(KB_PERMS);
    openEditModal(root);
    await flush(24);

    const modal = root.querySelector('.ag-edit-modal') as HTMLElement;
    expect(modal.querySelector('[data-kb-state="loading"]')).toBeNull();
    const alert = modal.querySelector('.ag-ef-kb-error') as HTMLElement;
    expect(alert).not.toBeNull();
    expect(alert.textContent ?? '').toContain('重试');

    expertApi.updateExpert.mockClear();
    (modal.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(24);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    const [, payload] = expertApi.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(payload.kbBinding).toEqual(KB_DETAIL.kbBinding);
  });

  it('关闭启用知识来源后保存：kbBinding=null（清空绑定）', async () => {
    const root = await mountPane(KB_PERMS);
    openEditModal(root);
    await flush(24);

    const modal = root.querySelector('.ag-edit-modal') as HTMLElement;
    const toggle = modal.querySelector('input[data-field="kbEnabled"]') as HTMLInputElement;
    expect(toggle.checked).toBe(true);
    toggle.click();
    await flush(4);
    expect(toggle.checked).toBe(false);

    expertApi.updateExpert.mockClear();
    (modal.querySelector('.ag-ef-submit') as HTMLButtonElement).click();
    await flush(24);
    expect(expertApi.updateExpert).toHaveBeenCalledTimes(1);
    const [, payload] = expertApi.updateExpert.mock.calls[0] as [number, Record<string, unknown>];
    expect(Object.prototype.hasOwnProperty.call(payload, 'kbBinding')).toBe(true);
    expect(payload.kbBinding).toBeNull();
  });
});

describe('四态与并发加载', () => {
  it('空态 / 加载 / 错误 / 只读文案都接到纯函数常量', () => {
    for (const s of [
      'subagentEmptyTitle',
      'subagentEmptyText',
      'expertEmptyTitle',
      'expertEmptyText',
      'loadingText',
      'errorText',
      'readonlyTip',
      'noPending',
      'filterEmpty'
    ]) {
      expect(PANE).toContain(s);
    }
  });

  it('子智能体 / 选项 / 专家并发分开加载，一个失败不拖垮另一块', () => {
    expect(PANE).toContain('Promise.allSettled');
    expect(PANE).toContain('getSubagentDefs');
    expect(PANE).toContain('getSubagentOptions');
    expect(PANE).toContain('listExperts');
    expect(PANE).toContain('hasListError');
    expect(PANE).toContain('@click="retryAll"');
  });

  it('加载骨架 3 条子智能体 + 4 条专家占位', () => {
    expect(PANE).toContain('v-for="i in 3"');
    expect(PANE).toContain('v-for="i in 4"');
  });
});

describe('查看弹窗只读，不出现编辑 / 召唤 / 审核按钮', () => {
  it('查看弹窗段只展示详情与关闭', () => {
    const start = PANE.indexOf('<!-- 查看弹窗');
    const end = PANE.indexOf('<!-- 审核记录弹窗', start);
    expect(start).toBeGreaterThanOrEqual(0);
    expect(end).toBeGreaterThan(start);
    const view = PANE.slice(start, end);
    for (const forbidden of ['编辑', '召唤', '通过', '驳回', '审核记录']) {
      expect(view).not.toContain(forbidden);
    }
    expect(view).toContain('ExpertAvatar');
    expect(view).toContain('viewDetail');
  });
});

describe('角标与响应式', () => {
  it('待审核数回传父级（加载与审核 / 启停 / 编辑后刷新）', () => {
    expect(PANE).toContain("emit('pending-count'");
    expect(PANE).toContain('pendingReviewCount');
    expect(PANE).toContain('refreshExperts');
  });

  it('390 单列卡片、表格转块、触控目标 ≥44px；页签可横滑且触控 ≥44px', () => {
    expect(PANE).toContain('@media (max-width: 760px)');
    expect(PANE).toContain('min-height: 44px');
    expect(PANE).toContain('data-label');
    expect(PANE).toContain('thead');
    expect(NAV).toContain('badge?: number');
    expect(NAV).toContain('sadm-nav-badge');
    expect(NAV).toContain('v-if="it.badge && it.badge > 0"');
    expect(NAV).toMatch(/@media \(max-width: 640px\)[\s\S]*\.sadm-nav-item\s*\{[^}]*min-height:\s*44px;/);
  });

  it('390 卡片不被列宽压扁：名称格带 ag-cell-name 类，列宽只限桌面档', () => {
    // 真机 390 读图抓到的缺陷：模板 td 漏了 ag-cell-name，且桌面列宽（nth-child %）特异性高于移动端 width:100%，
    // 导致每行 td 仍按 28%/15%/… 缩窄，名称与按钮被压成竖排。两条一起守。
    const nameCells = [...PANE.matchAll(/<td[^>]*data-label="名称"[^>]*>/g)].map((m) => m[0]);
    expect(nameCells.length).toBe(2);
    for (const tag of nameCells) expect(tag).toContain('ag-cell-name');
    const style = PANE.slice(PANE.indexOf('<style'));
    const desktopStart = style.indexOf('@media (min-width: 761px)');
    const desktopEnd = style.indexOf('.ag-table td.ag-cell-actions', desktopStart);
    expect(desktopStart).toBeGreaterThan(-1);
    expect(desktopEnd).toBeGreaterThan(desktopStart);
    const desktop = style.slice(desktopStart, desktopEnd);
    expect(desktop).toContain('.ag-table-subagents');
    expect(desktop).toContain('.ag-table-experts');
    const outside = style.slice(0, desktopStart) + style.slice(desktopEnd);
    expect(outside).not.toMatch(/\.ag-table-(?:subagents|experts)\s+(?:th|td):nth-child/);
  });
});
