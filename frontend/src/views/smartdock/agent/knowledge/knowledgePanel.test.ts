// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive, type App } from 'vue';

const kbApi = vi.hoisted(() => ({
  listKbProviders: vi.fn(),
  getKbConnection: vi.fn(),
  saveKbConnection: vi.fn(),
  testKbConnection: vi.fn(),
  listKbKnowledgeBases: vi.fn(),
  listKbDocuments: vi.fn(),
  uploadKbDocument: vi.fn(),
  retryKbDocument: vi.fn(),
  deleteKbDocument: vi.fn(),
  listKbCallLogs: vi.fn()
}));

vi.mock('@/utils/request', () => ({ default: vi.fn() }));
vi.mock('@/api/smartdock/assistant/knowledge', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/knowledge')>();
  return { ...actual, ...kbApi };
});

const ep = vi.hoisted(() => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  ElMessageBox: { confirm: vi.fn() }
}));
vi.mock('element-plus', () => ep);

import KnowledgePanel from './KnowledgePanel.vue';

const PROVIDERS = [
  {
    type: 'WEKNORA',
    displayName: 'WeKnora',
    available: true,
    availabilityText: '已适配',
    capabilities: { available: true, search: true, upload: true, delete: true, autoSync: false, write: false }
  },
  {
    type: 'RAGFLOW',
    displayName: 'RAGFlow',
    available: false,
    availabilityText: '即将支持',
    capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false }
  },
  {
    type: 'MAXKB',
    displayName: 'MaxKB',
    available: false,
    availabilityText: '即将支持',
    capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false }
  },
  {
    type: 'LANGCHAIN_CHATCHAT',
    displayName: 'Langchain-Chatchat',
    available: false,
    availabilityText: '即将支持',
    capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false }
  },
  {
    type: 'QANYTHING',
    displayName: 'QAnything',
    available: false,
    availabilityText: '即将支持',
    capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false }
  }
];

const CONN = {
  configured: true,
  id: 100,
  provider: 'WEKNORA',
  providerDisplayName: 'WeKnora',
  displayName: '公司制度库',
  baseUrl: 'http://8.8.8.8:18080',
  workspaceRef: 'ws-demo-01',
  authType: 'API_KEY',
  credentialMask: 'sk-****1234',
  allowedKbIds: ['kb-1', 'kb-2'],
  kbNames: { 'kb-1': '制度手册', 'kb-2': '合同模板' },
  timeoutMs: 3000,
  enabled: true,
  allowPrivateNetwork: false,
  lastTestStatus: 'CONNECTED',
  lastTestAt: '2026-12-23 14:20:00',
  lastTestMessage: '连接成功'
};

const KBS = [
  { id: 'kb-1', name: '制度手册', documentCount: 48 },
  { id: 'kb-2', name: '合同模板', documentCount: 23 },
  { id: 'kb-3', name: '产品说明', documentCount: 16 }
];

function makeDoc(over: Record<string, unknown> = {}) {
  return {
    id: 1,
    kbId: 'kb-1',
    externalDocId: 'doc-1',
    fileName: '员工手册2026.pdf',
    mimeType: 'application/pdf',
    sizeBytes: 1024,
    connectionId: 100,
    uploadStatus: 'READY',
    errorMessage: null,
    createTime: '2026-12-23 14:00:00',
    updateTime: '2026-12-23 14:00:00',
    origin: 'LOCAL',
    readOnly: false,
    ...over
  };
}

function makeExternalDoc(over: Record<string, unknown> = {}) {
  return makeDoc({
    id: null,
    connectionId: null,
    kbId: 'kb-1',
    externalDocId: 'ext-1',
    fileName: '外部文档.pdf',
    uploadStatus: 'READY',
    errorMessage: null,
    origin: 'EXTERNAL',
    readOnly: true,
    ...over
  });
}

function listVo(items: unknown[], over: Record<string, unknown> = {}) {
  return { items, externalUnavailable: false, externalMessage: null, ...over };
}

const DOCS_KB1 = [
  makeDoc(),
  makeDoc({ id: 2, externalDocId: 'doc-2', fileName: '考勤与休假制度.docx', uploadStatus: 'PARSING' })
];
const DOCS_KB2 = [makeDoc({ id: 3, kbId: 'kb-2', externalDocId: 'doc-3', fileName: '合同模板2026.docx' })];

function EMPTY_CALL_LOG_SUMMARY() {
  return {
    totalCalls: 0,
    citationHitCount: 0,
    citationHitRate: null,
    acceptancePassed: null,
    acceptanceTotal: null,
    acceptanceCheckedAt: null,
    acceptanceMethod: null
  };
}

function makeCallLog(over: Record<string, unknown> = {}) {
  return {
    id: 'log-1',
    connectionId: 100,
    connectionName: '公司制度库',
    expertId: 'expert-1',
    queryText: '请假流程是什么',
    queryHash: 'hash-abc',
    hitCount: 2,
    durationMs: 120,
    status: 'OK',
    errorType: null,
    createTime: '2026-12-23 14:20:00',
    ...over
  };
}

function makeCallLogPage(over: Record<string, unknown> = {}) {
  return {
    total: 1,
    pageNum: 1,
    pageSize: 20,
    retentionDays: 90,
    items: [makeCallLog()],
    summary: {
      totalCalls: 12,
      citationHitCount: 8,
      citationHitRate: 66.7,
      acceptancePassed: 10,
      acceptanceTotal: 10,
      acceptanceCheckedAt: '2026-12-28',
      acceptanceMethod: '本地模拟连接自动验收（固定 10 题要点命中）；真实 WeKnora 内容待部署环境复测'
    },
    ...over
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function textOf(root: HTMLElement): string {
  return (root.textContent ?? '').replace(/\s+/g, ' ');
}

function buttonByText(root: HTMLElement, label: string): HTMLButtonElement | null {
  const all = Array.from(root.querySelectorAll('button'));
  return (all.find((b) => (b.textContent ?? '').replace(/\s+/g, ' ').trim().includes(label)) as HTMLButtonElement) ?? null;
}

function setValue(el: HTMLInputElement | HTMLSelectElement, value: string, eventName = 'input'): void {
  el.value = value;
  el.dispatchEvent(new Event(eventName, { bubbles: true }));
}

function pickFile(root: HTMLElement, file: File): void {
  const input = root.querySelector('input.kp-file-input') as HTMLInputElement;
  Object.defineProperty(input, 'files', { configurable: true, value: [file] });
  input.dispatchEvent(new Event('change', { bubbles: true }));
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(KnowledgePanel, { scope: 'personal', scopeEpoch: 1, canManage: true, ...props })
  });
  app.mount(host);
  await flush();
  return host;
}

function deferred<T>(): {
  promise: Promise<T>;
  resolve: (value: T) => void;
  reject: (reason?: unknown) => void;
} {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

async function mountReactive(initial: Record<string, unknown> = {}): Promise<{ root: HTMLElement; state: Record<string, unknown> }> {
  const state = reactive<Record<string, unknown>>({
    scope: 'personal',
    scopeEpoch: 1,
    canManage: true,
    ...initial
  });
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(KnowledgePanel, state) });
  app.mount(host);
  await flush();
  return { root: host, state };
}

function unmount(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
}

function openConnectionForm(root: HTMLElement): void {
  const fold = root.querySelector('.kp-fold') as HTMLElement;
  fold.click();
}

function openAdvanced(root: HTMLElement): void {
  (root.querySelector('.kp-adv-toggle') as HTMLButtonElement).click();
}

beforeEach(() => {
  vi.resetAllMocks();
  kbApi.listKbProviders.mockResolvedValue(PROVIDERS.map((p) => ({ ...p, capabilities: { ...p.capabilities } })));
  kbApi.getKbConnection.mockResolvedValue({ ...CONN, allowedKbIds: [...CONN.allowedKbIds], kbNames: { ...CONN.kbNames } });
  kbApi.listKbKnowledgeBases.mockResolvedValue(KBS.map((k) => ({ ...k })));
  kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => {
    if (kbId === 'kb-2') return listVo(DOCS_KB2.map((d) => ({ ...d })));
    if (kbId === 'kb-3') return listVo([]);
    return listVo(DOCS_KB1.map((d) => ({ ...d })));
  });
  kbApi.testKbConnection.mockResolvedValue({
    status: 'CONNECTED',
    message: '连接成功',
    durationMs: 412,
    testTicket: 'ticket-1'
  });
  kbApi.saveKbConnection.mockImplementation(async (payload: Record<string, unknown>) => ({
    ...CONN,
    displayName: (payload.displayName as string) ?? CONN.displayName,
    baseUrl: (payload.baseUrl as string) ?? CONN.baseUrl,
    workspaceRef: (payload.workspaceRef as string) ?? '',
    allowedKbIds: (payload.allowedKbIds as string[]) ?? CONN.allowedKbIds,
    kbNames: (payload.kbNames as Record<string, string>) ?? CONN.kbNames,
    allowPrivateNetwork: payload.allowPrivateNetwork === true,
    lastTestStatus: 'CONNECTED',
    lastTestAt: '2026-12-23 15:00:00',
    lastTestMessage: '连接成功'
  }));
  kbApi.uploadKbDocument.mockResolvedValue(makeDoc({ id: 10, externalDocId: 'doc-10', fileName: '员工手册.pdf', uploadStatus: 'PARSING' }));
  kbApi.retryKbDocument.mockResolvedValue(makeDoc({ id: 2, uploadStatus: 'PARSING', errorMessage: null }));
  kbApi.deleteKbDocument.mockResolvedValue(undefined);
  kbApi.listKbCallLogs.mockResolvedValue(makeCallLogPage({ total: 0, items: [], summary: EMPTY_CALL_LOG_SUMMARY() }));
  ep.ElMessageBox.confirm.mockResolvedValue('confirm');
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
});

afterEach(() => {
  unmount();
  vi.useRealTimers();
});

describe('KnowledgePanel：加载态与工作台（Q1-1 / Q2-1 / Q3-1）', () => {
  it('先显示灰色骨架，再按板面渲染状态条、知识库列表、当前库文档与折叠连接条', async () => {
    let resolveConn: (v: unknown) => void = () => {};
    kbApi.getKbConnection.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveConn = resolve;
      })
    );
    const root = await mount();
    expect(textOf(root)).toContain('正在读取知识库 · 请稍候');
    expect(root.querySelectorAll('.kp-skel').length).toBeGreaterThan(0);

    resolveConn({ ...CONN, allowedKbIds: [...CONN.allowedKbIds], kbNames: { ...CONN.kbNames } });
    await flush();

    const text = textOf(root);
    expect(text).toContain('按知识库整理文档；专家只能使用你勾选允许的知识库。');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('WeKnora · 连接正常 · 已允许 2 个知识库');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('最后检查');

    const checks = Array.from(root.querySelectorAll('input.kp-kb-check')) as HTMLInputElement[];
    expect(checks.map((c) => c.checked)).toEqual([true, true, false]);
    expect(text).toContain('制度手册');
    expect(text).toContain('48 份文档');
    expect(text).toContain('合同模板');
    expect(text).toContain('23 份文档');
    expect(text).toContain('产品说明');

    // 当前库默认第一个允许库；文档只拉这个库
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-1');
    expect(root.querySelector('.kp-doc-title h2')?.textContent).toBe('文档 · 制度手册');
    expect(buttonByText(root, '上传到「制度手册」')).not.toBeNull();
    expect(textOf(root.querySelector('.kp-drop') as HTMLElement)).toContain('上传到「制度手册」');
    expect(text).toContain('上传后自动解析、切块并建立索引；单个文件 ≤ 50 MB');

    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row'));
    expect(rows).toHaveLength(2);
    expect(rows[0].textContent).toContain('员工手册2026.pdf');
    expect(rows[0].textContent).toContain('已就绪');
    expect(rows[0].textContent).toContain('删除');
    expect(rows[1].textContent).toContain('考勤与休假制度.docx');
    expect(rows[1].textContent).toContain('解析中');

    // 连接设置默认折叠在底部，不占主区
    expect(root.querySelector('input.kp-input-base')).toBeNull();
    const fold = root.querySelector('.kp-fold') as HTMLElement;
    expect(fold).not.toBeNull();
    expect(textOf(fold)).toContain('连接设置');
    expect(textOf(fold)).toContain('WeKnora · HTTP API · 连接正常');

    for (const banned of ['自动同步', '租户级', '平台级', '作用域', 'smartdock:', 'kb_connection', 'RAGFlow 表单']) {
      expect(text).not.toContain(banned);
    }
  });

  it('展开连接设置：只露服务地址 + API Key；连接名称 / 工作空间进高级设置；密钥显示已保存掩码', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    const text = textOf(root);
    expect(text).toContain('连接设置');
    expect(text).toContain('WeKnora');
    expect(text).toContain('HTTP API');
    expect(root.querySelector('.kp-prov-row')?.textContent).toContain('知识库类型');
    expect(root.querySelector('input.kp-input-base')).not.toBeNull();
    expect((root.querySelector('input.kp-input-base') as HTMLInputElement).value).toBe('http://8.8.8.8:18080');
    const keyInput = root.querySelector('input.kp-input-key') as HTMLInputElement;
    expect(keyInput.value).toBe('');
    expect(keyInput.placeholder).toBe('留空表示不改密钥');
    expect(text).toContain('已保存：sk-****1234；留空表示不改密钥');
    expect(text).toContain('保存前先测试；密钥保存后只回显掩码');
    expect(root.querySelector('input.kp-input-name')).toBeNull();
    expect(root.querySelector('input.kp-input-ws')).toBeNull();
    expect(textOf(root.querySelector('.kp-adv-toggle') as HTMLElement)).toContain('高级设置');

    openAdvanced(root);
    await flush();
    expect((root.querySelector('input.kp-input-name') as HTMLInputElement).value).toBe('公司制度库');
    expect((root.querySelector('input.kp-input-ws') as HTMLInputElement).value).toBe('ws-demo-01');
    expect(textOf(root)).toContain('工作空间（可选）');
  });

  it('知识库类型默认只显示一行，点「切换」才出现下拉；不可用类型禁用', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    expect(root.querySelector('select.kp-select')).toBeNull();
    (root.querySelector('.kp-provider-toggle') as HTMLButtonElement).click();
    await flush();
    const select = root.querySelector('select.kp-select') as HTMLSelectElement;
    expect(select).not.toBeNull();
    const options = Array.from(select.options).map((o) => ({ text: o.textContent?.trim(), disabled: o.disabled }));
    expect(options).toEqual([
      { text: 'WeKnora', disabled: false },
      { text: 'RAGFlow（即将支持）', disabled: true },
      { text: 'MaxKB（即将支持）', disabled: true },
      { text: 'Langchain-Chatchat（即将支持）', disabled: true },
      { text: 'QAnything（即将支持）', disabled: true }
    ]);
    setValue(select, 'RAGFLOW', 'change');
    await flush();
    expect(select.value).toBe('WEKNORA');
  });
});

describe('KnowledgePanel：多库切换、允许范围与上传目标（Q2-1）', () => {
  it('点另一行切换当前库并按 kbId 拉文档；上传按钮 / 拖拽区同步目标库', async () => {
    const root = await mount();
    const rows = Array.from(root.querySelectorAll('li.kp-kb-row'));
    (rows[1] as HTMLElement).click();
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenLastCalledWith('kb-2');
    expect(root.querySelector('.kp-doc-title h2')?.textContent).toBe('文档 · 合同模板');
    expect(buttonByText(root, '上传到「合同模板」')).not.toBeNull();
    expect(textOf(root.querySelector('.kp-drop') as HTMLElement)).toContain('上传到「合同模板」');
    const docRows = Array.from(root.querySelectorAll('tr.kp-doc-row'));
    expect(docRows).toHaveLength(1);
    expect(docRows[0].textContent).toContain('合同模板2026.docx');
    expect(root.querySelector('li.kp-kb-row.on .kp-kb-name')?.textContent).toBe('合同模板');
  });

  it('勾选只改允许范围、不切换当前库；出现未保存提示与保存按钮，保存后状态条恢复已允许数量', async () => {
    const root = await mount();
    const checks = Array.from(root.querySelectorAll('input.kp-kb-check')) as HTMLInputElement[];
    // 取消勾选 kb-2（不切换当前库）
    checks[1].click();
    checks[1].dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(root.querySelector('li.kp-kb-row.on .kp-kb-name')?.textContent).toBe('制度手册');
    expect(root.querySelector('.kp-kb-dirty')?.textContent).toContain('允许范围有未保存修改');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('有未保存修改 · 允许专家使用的知识库尚未保存');
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-1');
    expect(kbApi.listKbDocuments).not.toHaveBeenCalledWith('kb-3');

    (root.querySelector('.kp-save-allowed') as HTMLButtonElement).click();
    await flush();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    const payload = kbApi.saveKbConnection.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.allowedKbIds).toEqual(['kb-1']);
    expect(kbApi.saveKbConnection.mock.calls[0][0].testTicket).toBeUndefined();
    expect(ep.ElMessageBox.confirm).not.toHaveBeenCalled();
    expect(root.querySelector('.kp-kb-dirty')).toBeNull();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('已允许 1 个知识库');
    // 只改允许范围保存不应把底部折叠的连接表单顶开
    expect(root.querySelector('.kp-conn-card')).toBeNull();
    expect(root.querySelector('.kp-fold')).not.toBeNull();
  });

  it('上传使用当前库的 kbId，不再猜第一个勾选库；上传中禁用防重复', async () => {
    let resolveUpload: (v: unknown) => void = () => {};
    kbApi.uploadKbDocument.mockImplementationOnce((_kbId: string, _file: File, onProgress?: (p: number) => void) => {
      onProgress?.(45);
      return new Promise((resolve) => {
        resolveUpload = resolve;
      });
    });
    const root = await mount();
    const rows = Array.from(root.querySelectorAll('li.kp-kb-row'));
    (rows[1] as HTMLElement).click();
    await flush();
    const file = new File(['%PDF-1.7 hello'], '员工手册.pdf', { type: 'application/pdf' });
    pickFile(root, file);
    await flush();
    expect(kbApi.uploadKbDocument).toHaveBeenCalledTimes(1);
    expect(kbApi.uploadKbDocument.mock.calls[0][0]).toBe('kb-2');
    expect((kbApi.uploadKbDocument.mock.calls[0][1] as File).name).toBe('员工手册.pdf');
    expect(textOf(root)).toContain('上传中 45%');
    const uploadBtn = buttonByText(root, '上传到「合同模板」')!;
    expect(uploadBtn.disabled).toBe(true);
    pickFile(root, new File(['x'], '另一份.pdf', { type: 'application/pdf' }));
    await flush();
    expect(kbApi.uploadKbDocument).toHaveBeenCalledTimes(1);

    resolveUpload(makeDoc({ id: 10, kbId: 'kb-2', externalDocId: 'doc-10', fileName: '员工手册.pdf', uploadStatus: 'PARSING' }));
    await flush();
    expect(uploadBtn.disabled).toBe(false);
    const docRows = Array.from(root.querySelectorAll('tr.kp-doc-row'));
    expect(docRows).toHaveLength(2);
    expect(docRows[0].textContent).toContain('员工手册.pdf');
    expect(docRows[0].textContent).toContain('解析中');

    ep.ElMessage.error.mockClear();
    pickFile(root, new File(['MZ'], '工具.exe', { type: 'application/octet-stream' }));
    await flush();
    expect(ep.ElMessage.error).toHaveBeenCalledWith('仅支持 PDF / Word / Markdown 文件');
    const big = new File(['x'], '大文件.pdf', { type: 'application/pdf' });
    Object.defineProperty(big, 'size', { value: 50 * 1024 * 1024 + 1 });
    pickFile(root, big);
    await flush();
    expect(ep.ElMessage.error).toHaveBeenCalledWith('单个文件不能超过 50 MB');
  });

  it('知识库列表为空：左栏提示去 WeKnora 建库、上传按钮置灰、不请求文档', async () => {
    kbApi.listKbKnowledgeBases.mockResolvedValueOnce([]);
    const root = await mount();
    const text = textOf(root);
    expect(text).toContain('还没有知识库');
    expect(text).toContain('WeKnora');
    expect(buttonByText(root, '上传文档')?.disabled).toBe(true);
    expect(kbApi.listKbDocuments).not.toHaveBeenCalled();
  });
});

describe('KnowledgePanel：Q4 状态规则与保存二次确认', () => {
  it('改服务地址立即失效旧结果：状态条显示「连接信息已改动，请重新测试。」', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://1.1.1.1:18080');
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.className).toContain('kp-statusbar--warning');
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(bar.textContent).not.toContain('上次测试结果已失效');
    expect(bar.textContent).not.toContain('连接正常');
  });

  it('测试通过后保存：带 testTicket；保存后状态保持「连接正常」且不弹二次确认', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://1.1.1.1:18080');
    setValue(root.querySelector('input.kp-input-key') as HTMLInputElement, 'sk-new-key');
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    expect(kbApi.testKbConnection).toHaveBeenCalledWith({
      provider: 'WEKNORA',
      baseUrl: 'http://1.1.1.1:18080',
      workspaceRef: 'ws-demo-01',
      apiKey: 'sk-new-key',
      allowPrivateNetwork: false
    });
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('检索延迟 412 ms');

    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).not.toHaveBeenCalled();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    const payload = kbApi.saveKbConnection.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.baseUrl).toBe('http://1.1.1.1:18080');
    expect(payload.apiKey).toBe('sk-new-key');
    expect(payload.testTicket).toBe('ticket-1');
    expect(ep.ElMessage.success).toHaveBeenCalledWith('已保存');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
    expect((root.querySelector('input.kp-input-key') as HTMLInputElement).value).toBe('');
  });

  it('改了没重测直接保存：弹二次确认；取消不保存；确认后保存且不带 testTicket', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://1.1.1.1:18080');
    await flush();
    ep.ElMessageBox.confirm.mockRejectedValueOnce('cancel');
    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(String(ep.ElMessageBox.confirm.mock.calls[0][1])).toContain('还没测试通过');
    expect(kbApi.saveKbConnection).not.toHaveBeenCalled();

    kbApi.saveKbConnection.mockResolvedValueOnce({ ...CONN, baseUrl: 'http://1.1.1.1:18080', lastTestStatus: null, lastTestAt: null, lastTestMessage: null });
    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(2);
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    expect(kbApi.saveKbConnection.mock.calls[0][0].testTicket).toBeUndefined();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('未测试 · 上次保存后还没测试');
  });

  it('测试失败：红条 + 重试；测试中禁用防重复', async () => {
    let resolveTest: (v: unknown) => void = () => {};
    kbApi.testKbConnection.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveTest = resolve;
      })
    );
    const root = await mount();
    openConnectionForm(root);
    await flush();
    const testBtn = root.querySelector('.kp-btn-test') as HTMLButtonElement;
    testBtn.click();
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('正在测试连接…（最多等 3 秒）');
    expect(testBtn.disabled).toBe(true);
    testBtn.click();
    await flush();
    expect(kbApi.testKbConnection).toHaveBeenCalledTimes(1);

    resolveTest({ status: 'FAILED', message: '无法访问服务地址（超时 3.0 秒）', durationMs: null });
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接失败 · 无法访问服务地址（超时 3.0 秒）');
    const retryBtn = buttonByText(root, '重试');
    expect(retryBtn).not.toBeNull();
    kbApi.testKbConnection.mockResolvedValueOnce({ status: 'CONNECTED', message: '连接成功', durationMs: 300, testTicket: 'ticket-2' });
    retryBtn!.click();
    await flush();
    expect(kbApi.testKbConnection).toHaveBeenCalledTimes(2);
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
  });

  it('保存失败：状态条红条「保存失败 · 原因」，不弹成功提示', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://1.1.1.1:18080');
    await flush();
    kbApi.saveKbConnection.mockRejectedValueOnce(new Error('工作空间不存在'));
    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    // 未重测保存先过二次确认
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('保存失败 · 工作空间不存在');
    expect(ep.ElMessage.error).toHaveBeenCalledWith('工作空间不存在');
    expect(ep.ElMessage.success).not.toHaveBeenCalled();
    // 改了输入后旧失败提示清掉，回到未保存修改
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://2.2.2.2:18080');
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(bar.textContent).not.toContain('保存失败');
  });

  it('PRIVATE_NETWORK_CONFIRM_REQUIRED：确认后带 allowPrivateNetwork=true 重试测试', async () => {
    kbApi.testKbConnection
      .mockRejectedValueOnce({ message: 'PRIVATE_NETWORK_CONFIRM_REQUIRED' })
      .mockResolvedValueOnce({ status: 'CONNECTED', message: '连接成功', durationMs: 88, testTicket: 'ticket-private' });
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(kbApi.testKbConnection).toHaveBeenCalledTimes(2);
    expect(kbApi.testKbConnection.mock.calls[0][0].allowPrivateNetwork).toBe(false);
    expect(kbApi.testKbConnection.mock.calls[1][0].allowPrivateNetwork).toBe(true);
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
  });
});

describe('KnowledgePanel：连接设置底部「取消」按钮（WS-08）', () => {
  it('已配置：展开连接设置后出现「取消」，点击关闭连接设置并恢复折叠条', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    const cancel = root.querySelector('.kp-cancel') as HTMLButtonElement | null;
    expect(cancel).not.toBeNull();
    expect((cancel!.textContent ?? '').trim()).toBe('取消');
    cancel!.click();
    await flush();
    expect(root.querySelector('.kp-conn-card')).toBeNull();
    expect(root.querySelector('.kp-fold')).not.toBeNull();
  });

  it('已配置：改了表单点「取消」后重新展开，恢复已保存值、不留下未保存草稿', async () => {
    const root = await mount();
    openConnectionForm(root);
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, 'http://2.2.2.2:18080');
    setValue(root.querySelector('input.kp-input-key') as HTMLInputElement, 'sk-draft');
    await flush();
    (root.querySelector('.kp-cancel') as HTMLButtonElement).click();
    await flush();
    openConnectionForm(root);
    await flush();
    expect((root.querySelector('input.kp-input-base') as HTMLInputElement).value).toBe(CONN.baseUrl);
    expect((root.querySelector('input.kp-input-key') as HTMLInputElement).value).toBe('');
  });

  it('未配置：点「配置连接」展开表单后点「取消」回到未配置空态', async () => {
    kbApi.getKbConnection.mockResolvedValue(null);
    const root = await mount();
    buttonByText(root, '配置连接')!.click();
    await flush();
    expect(root.querySelector('.kp-conn-card')).not.toBeNull();
    const cancel = root.querySelector('.kp-cancel') as HTMLButtonElement | null;
    expect(cancel).not.toBeNull();
    cancel!.click();
    await flush();
    expect(root.querySelector('.kp-conn-card')).toBeNull();
    expect(root.querySelector('.kp-empty-card')).not.toBeNull();
  });
});

describe('KnowledgePanel：未配置空态（Q5-1）', () => {
  it('未配置：只给说明 + 两步 + 配置连接按钮；点配置后才出精简表单', async () => {
    kbApi.getKbConnection.mockResolvedValue(null);
    const root = await mount();
    const text = textOf(root);
    expect(text).toContain('还没有连接知识库');
    expect(text).toContain('连接后，专家回答前可以先从单位资料里找依据');
    expect(text).toContain('不连接时一切照旧，继续用现有文件工具。');
    expect(text).toContain('连接 WeKnora');
    expect(text).toContain('选择允许专家使用的知识库');
    expect(root.querySelector('select.kp-select')).toBeNull();
    expect(root.querySelector('input.kp-input-base')).toBeNull();
    expect(root.querySelector('.kp-work')).toBeNull();
    expect(kbApi.listKbKnowledgeBases).not.toHaveBeenCalled();
    expect(kbApi.listKbDocuments).not.toHaveBeenCalled();

    const cta = buttonByText(root, '配置连接');
    expect(cta).not.toBeNull();
    cta!.click();
    await flush();
    expect(root.querySelector('input.kp-input-base')).not.toBeNull();
    expect(root.querySelector('input.kp-input-key')).not.toBeNull();
    expect(root.querySelector('input.kp-input-name')).toBeNull();
    openAdvanced(root);
    await flush();
    expect(root.querySelector('input.kp-input-name')).not.toBeNull();
    expect(root.querySelector('input.kp-input-ws')).not.toBeNull();
  });

  it('成员未配置：看得到空态说明与只读提示，没有任何配置入口', async () => {
    kbApi.getKbConnection.mockResolvedValue(null);
    const root = await mount({ canManage: false });
    const text = textOf(root);
    expect(text).toContain('还没有连接知识库');
    expect(text).toContain('仅管理员可修改知识库连接与密钥');
    expect(buttonByText(root, '配置连接')).toBeNull();
    expect(root.querySelector('input.kp-input-base')).toBeNull();
  });
});

describe('KnowledgePanel：成员只读（Q6-1）', () => {
  it('成员只看到只读摘要与文档只读表：0 个可编辑控件、0 个上传/保存/删除/重试按钮', async () => {
    const root = await mount({ canManage: false });
    const text = textOf(root);
    expect(text).toContain('仅管理员可修改知识库连接与密钥；你可以查看文档');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('WeKnora · 连接正常 · 已允许 2 个知识库');
    expect(root.querySelector('.kp-summary')).not.toBeNull();
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('知识库类型');
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('WeKnora · HTTP API');
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('服务地址');
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('http://8.8.8.8:18080');
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('制度手册、合同模板（2 个库）');
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('3 份（制度手册 2 份 · 合同模板 1 份）');

    expect(root.querySelectorAll('input, select, textarea').length).toBe(0);
    expect(root.querySelectorAll('button').length).toBe(0);
    expect(root.querySelector('.kp-drop')).toBeNull();
    expect(root.querySelector('.kp-kb-list')).toBeNull();
    expect(root.querySelector('.kp-fold')).toBeNull();
    expect(root.querySelector('.kp-conn-card')).toBeNull();
    expect(kbApi.listKbKnowledgeBases).not.toHaveBeenCalled();
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-1');
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-2');

    expect(root.querySelector('.kp-doc-title h2')?.textContent).toBe('文档 · 制度手册');
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row'));
    expect(rows).toHaveLength(2);
    expect(rows[0].querySelector('.kp-doc-ops')?.textContent?.trim()).toBe('—');
    expect(text).toContain('员工手册2026.pdf');
    expect(text).toContain('已就绪');
  });

  it('成员只读视角不展示密钥明文 / 密文扩展字段', async () => {
    kbApi.getKbConnection.mockResolvedValue({
      ...CONN,
      apiKey: 'sk-live-secret-LEAK',
      credentialCiphertext: 'ENC_LEAK_CIPHER',
      plainKey: 'sk-plain-LEAK'
    });
    const root = await mount({ canManage: false });
    expect(root.innerHTML).not.toContain('sk-live-secret-LEAK');
    expect(root.innerHTML).not.toContain('ENC_LEAK_CIPHER');
    expect(root.innerHTML).not.toContain('sk-plain-LEAK');
    expect(root.innerHTML).not.toContain('sk-****1234');
  });
});

describe('KnowledgePanel：文档重试 / 删除 / 失败原因', () => {
  it('解析失败：红标 + 原因行 + 重试；重试成功转解析中', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([makeDoc({ id: 5, fileName: '坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '文件可能已损坏' })])
    );
    const root = await mount();
    let text = textOf(root);
    expect(text).toContain('坏文件.pdf');
    expect(text).toContain('解析失败');
    expect(text).toContain('解析失败：文件可能已损坏；点「重试」重新解析，或删除后换一份。');
    const retryBtn = buttonByText(root, '重试');
    expect(retryBtn).not.toBeNull();
    kbApi.retryKbDocument.mockResolvedValueOnce(makeDoc({ id: 5, fileName: '坏文件.pdf', uploadStatus: 'PARSING', errorMessage: null }));
    retryBtn!.click();
    await flush();
    expect(kbApi.retryKbDocument).toHaveBeenCalledWith(5);
    text = textOf(root);
    expect(text).not.toContain('解析失败');
    expect(text).toContain('解析中');
  });

  it('解析失败但没有外部文档编号：不显示重试按钮，提示删除后重新上传', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([makeDoc({ id: 6, externalDocId: null, fileName: '无编号.pdf', uploadStatus: 'FAILED', errorMessage: '上传中断' })])
    );
    const root = await mount();
    const text = textOf(root);
    expect(text).toContain('解析失败：上传中断；请删除后重新上传。');
    expect(buttonByText(root, '重试')).toBeNull();
  });

  it('删除：先确认再调接口并移除行；取消不删', async () => {
    const root = await mount();
    const firstRow = root.querySelector('tr.kp-doc-row') as HTMLElement;
    const delBtn = Array.from(firstRow.querySelectorAll('button')).find((b) => b.textContent?.includes('删除')) as HTMLButtonElement;
    delBtn.click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(String(ep.ElMessageBox.confirm.mock.calls[0][0])).toContain('员工手册2026.pdf');
    expect(kbApi.deleteKbDocument).toHaveBeenCalledWith(1);
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(ep.ElMessage.success).toHaveBeenCalledWith('已删除');

    ep.ElMessageBox.confirm.mockRejectedValueOnce('cancel');
    const row2 = root.querySelector('tr.kp-doc-row') as HTMLElement;
    const delBtn2 = Array.from(row2.querySelectorAll('button')).find((b) => b.textContent?.includes('删除')) as HTMLButtonElement;
    delBtn2.click();
    await flush();
    expect(kbApi.deleteKbDocument).toHaveBeenCalledTimes(1);
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
  });
});

describe('KnowledgePanel：Q3 同源文档列表（外部只读 / 副标题 / 降级 / 旧响应兼容）', () => {
  it('管理员：本地与外部混排；外部行标「外部上传」、操作 — 带提示、无删除/重试；副标题按 origin 计数', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([
        makeDoc({ id: 11, externalDocId: 'doc-11', fileName: '本地制度.pdf', uploadStatus: 'FAILED', errorMessage: '文件损坏' }),
        makeExternalDoc({ externalDocId: 'ext-21', fileName: '外部上传制度.pdf', uploadStatus: 'READY' }),
        makeExternalDoc({ externalDocId: 'ext-22', fileName: '外部失败文档.pdf', uploadStatus: 'FAILED', errorMessage: '外部解析失败' })
      ])
    );
    const root = await mount();
    expect(textOf(root)).toContain('其中 1 份经本系统上传，2 份为外部上传（只读）');
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row')) as HTMLElement[];
    expect(rows).toHaveLength(3);

    // 本地失败行：重试 / 删除与失败原因行为保持不变
    expect(rows[0].textContent).toContain('本地制度.pdf');
    expect(rows[0].textContent).not.toContain('外部上传');
    expect(buttonByText(rows[0], '重试')).not.toBeNull();
    expect(buttonByText(rows[0], '删除')).not.toBeNull();

    // 外部行：文字标签 + 操作 — + title 提示，不出现可点的删除/重试
    const extReady = rows[1];
    expect(extReady.textContent).toContain('外部上传');
    expect(extReady.textContent).toContain('外部上传制度.pdf');
    const ops = extReady.querySelector('.kp-doc-ops') as HTMLElement;
    expect((ops.textContent ?? '').trim()).toBe('—');
    expect(ops.querySelectorAll('button').length).toBe(0);
    expect(ops.querySelector('[title]')?.getAttribute('title')).toBe('非本系统上传，请到知识库服务里管理');
    expect(buttonByText(extReady, '删除')).toBeNull();
    expect(buttonByText(extReady, '重试')).toBeNull();

    const extFailed = rows[2];
    expect(extFailed.textContent).toContain('外部上传');
    expect((extFailed.querySelector('.kp-doc-ops')?.textContent ?? '').trim()).toBe('—');
    expect(buttonByText(extFailed, '重试')).toBeNull();
    expect(buttonByText(extFailed, '删除')).toBeNull();

    const reasonRows = Array.from(root.querySelectorAll('tr.kp-doc-reason-row')).map((r) => textOf(r as HTMLElement));
    expect(reasonRows.some((t) => t.includes('文件损坏') && t.includes('点「重试」'))).toBe(true);
    // 外部失败行只给失败原因，不追加「非本系统上传」/「点重试」等未授权引导（审查 B-08 / C 线）
    const extReason = reasonRows.find((t) => t.includes('外部解析失败'));
    expect(extReason).toBeTruthy();
    expect(extReason).not.toContain('非本系统上传');
    expect(extReason).not.toContain('点「重试」');
    expect(extReason).not.toContain('删除后重新上传');
    expect(kbApi.retryKbDocument).not.toHaveBeenCalled();
    expect(kbApi.deleteKbDocument).not.toHaveBeenCalled();
    expect(ep.ElMessageBox.confirm).not.toHaveBeenCalled();
  });

  it('管理员：全部外部上传时副标题显示 0 份本地（0 也显示）', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([
        makeExternalDoc({ externalDocId: 'ext-31', fileName: '外部一.pdf' }),
        makeExternalDoc({ externalDocId: 'ext-32', fileName: '外部二.pdf' })
      ])
    );
    const root = await mount();
    expect(textOf(root)).toContain('其中 0 份经本系统上传，2 份为外部上传（只读）');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);
  });

  it('成员只读：同源展示外部行（标签 / 操作 — 带提示 / 副标题），正常态仍无任何按钮', async () => {
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => {
      if (kbId === 'kb-2') return listVo([makeDoc({ id: 3, kbId: 'kb-2', fileName: '合同模板2026.docx' })]);
      return listVo([
        makeDoc({ id: 1, kbId: 'kb-1', fileName: '员工手册2026.pdf' }),
        makeExternalDoc({ kbId: 'kb-1', externalDocId: 'ext-41', fileName: '外部制度.pdf', uploadStatus: 'PARSING' })
      ]);
    });
    const root = await mount({ canManage: false });
    expect(textOf(root)).toContain('其中 1 份经本系统上传，1 份为外部上传（只读）');
    expect(root.querySelectorAll('button').length).toBe(0);
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row')) as HTMLElement[];
    expect(rows).toHaveLength(2);
    expect(rows[0].textContent).not.toContain('外部上传');
    expect(rows[1].textContent).toContain('外部上传');
    expect(rows[1].textContent).toContain('外部制度.pdf');
    const ops = rows[1].querySelector('.kp-doc-ops') as HTMLElement;
    expect((ops.textContent ?? '').trim()).toBe('—');
    expect(ops.querySelector('[title]')?.getAttribute('title')).toBe('非本系统上传，请到知识库服务里管理');
    expect(rows[0].querySelector('.kp-doc-ops [title]')).toBeNull();
    expect(textOf(root.querySelector('.kp-summary') as HTMLElement)).toContain('3 份（制度手册 2 份 · 合同模板 1 份）');
  });

  it('成员只读：外部失败文档只显示原因行，没有重试/删除按钮', async () => {
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => {
      if (kbId === 'kb-2') return listVo([]);
      return listVo([
        makeExternalDoc({
          kbId: 'kb-1',
          externalDocId: 'ext-51',
          fileName: '外部坏文件.pdf',
          uploadStatus: 'FAILED',
          errorMessage: '外部服务解析失败'
        })
      ]);
    });
    const root = await mount({ canManage: false });
    const text = textOf(root);
    expect(text).toContain('外部上传');
    expect(text).toContain('解析失败');
    expect(text).toContain('解析失败：外部服务解析失败。');
    expect(text).not.toContain('非本系统上传，请到知识库服务里管理');
    expect(buttonByText(root, '重试')).toBeNull();
    expect(root.querySelectorAll('button').length).toBe(0);
  });

  it('externalUnavailable=true：保留本地行 + 文档区上方提示（优先 externalMessage），提示条无按钮；不弹窗不报错', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([makeDoc({ id: 61, fileName: '本地保留.pdf', uploadStatus: 'READY' })], {
        externalUnavailable: true,
        externalMessage: '知识库服务连接超时'
      })
    );
    const root = await mount();
    const notice = root.querySelector('.kp-doc-external-notice') as HTMLElement;
    expect(notice).not.toBeNull();
    expect(notice.getAttribute('role')).toBe('status');
    expect(notice.textContent).toContain('知识库服务连接超时');
    expect(notice.querySelector('button')).toBeNull();
    expect(textOf(root)).not.toContain('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(textOf(root)).toContain('本地保留.pdf');
    expect(textOf(root)).toContain('其中 1 份经本系统上传，0 份为外部上传（只读）');
    expect(ep.ElMessageBox.confirm).not.toHaveBeenCalled();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });

  it('externalUnavailable=true 且 externalMessage 为空：显示缺省文案', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([makeDoc({ id: 62, fileName: '本地保留.pdf' })], { externalUnavailable: true, externalMessage: null })
    );
    const root = await mount();
    const notice = root.querySelector('.kp-doc-external-notice') as HTMLElement;
    expect(notice).not.toBeNull();
    expect(notice.textContent).toContain('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
  });

  it('成员只读：externalUnavailable=true 时保留本地行并显示提示，提示条无按钮', async () => {
    let calls = 0;
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => {
      calls++;
      if (kbId === 'kb-2') return listVo([]);
      if (calls === 1) {
        return listVo([makeDoc({ id: 71, kbId: 'kb-1', fileName: '本地保留.pdf' })], {
          externalUnavailable: true,
          externalMessage: '外部服务暂时不可用'
        });
      }
      return listVo([
        makeDoc({ id: 71, kbId: 'kb-1', fileName: '本地保留.pdf' }),
        makeExternalDoc({ kbId: 'kb-1', externalDocId: 'ext-71', fileName: '成员恢复外部.pdf' })
      ]);
    });
    const root = await mount({ canManage: false });
    const notice = root.querySelector('.kp-doc-external-notice') as HTMLElement;
    expect(notice).not.toBeNull();
    expect(notice.textContent).toContain('外部服务暂时不可用');
    expect(notice.querySelector('button')).toBeNull();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(textOf(root)).toContain('本地保留.pdf');
  });

  it('兼容旧响应（后端仍返回数组）：按全 LOCAL 渲染、无外部提示，不崩', async () => {
    kbApi.listKbDocuments.mockResolvedValueOnce([makeDoc({ id: 81, fileName: '旧响应文档.pdf' })]);
    const root = await mount();
    expect(root.querySelector('.kp-doc-external-notice')).toBeNull();
    expect(textOf(root)).toContain('旧响应文档.pdf');
    expect(textOf(root)).toContain('其中 1 份经本系统上传，0 份为外部上传（只读）');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
  });
});

describe('KnowledgePanel：轮询只在解析中 / 上传中运行，隐藏与卸载即停', () => {
  it('解析中每 3 秒按当前 kbId 刷新一次；全部就绪后停表', async () => {
    vi.useFakeTimers();
    kbApi.listKbDocuments
      .mockResolvedValueOnce(listVo([makeDoc({ id: 2, uploadStatus: 'PARSING' })]))
      .mockResolvedValueOnce(listVo([makeDoc({ id: 2, uploadStatus: 'READY' })]));
    const root = await mount();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(1);
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-1');
    await vi.advanceTimersByTimeAsync(3000);
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(2);
    expect(textOf(root)).toContain('已就绪');
    await vi.advanceTimersByTimeAsync(9000);
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(2);
  });

  it('页面隐藏时停表；回到可见立刻补一次；卸载后不再请求', async () => {
    vi.useFakeTimers();
    kbApi.listKbDocuments.mockResolvedValue(listVo([makeDoc({ id: 2, uploadStatus: 'PARSING' })]));
    await mount();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(1);

    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
    document.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(9000);
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(1);

    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
    document.dispatchEvent(new Event('visibilitychange'));
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(2);

    unmount();
    await vi.advanceTimersByTimeAsync(12000);
    await flush();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(2);
  });
});

describe('KnowledgePanel：加载失败与重试', () => {
  it('连接读取失败：整页错误 + 重试；重试成功恢复工作台', async () => {
    kbApi.getKbConnection.mockRejectedValueOnce(new Error('配置读取失败'));
    const root = await mount();
    expect(root.querySelector('.kp-error')?.textContent).toContain('配置读取失败');
    const retry = root.querySelector('button.kp-retry-load') as HTMLButtonElement;
    expect(retry).not.toBeNull();
    retry.click();
    await flush();
    expect(root.querySelector('.kp-error')).toBeNull();
    expect(root.querySelector('.kp-work')).not.toBeNull();
    expect(root.querySelector('li.kp-kb-row')).not.toBeNull();
  });

  it('知识库列表失败：左栏局部错误 + 重试，不影响文档区', async () => {
    kbApi.listKbKnowledgeBases.mockRejectedValueOnce(new Error('列表接口挂了'));
    const root = await mount();
    expect(root.querySelector('.kp-kb-error')?.textContent).toContain('列表接口挂了');
    expect(root.querySelector('.kp-doc-card')).not.toBeNull();
    const retry = root.querySelector('button.kp-kb-retry') as HTMLButtonElement;
    retry.click();
    await flush();
    expect(root.querySelector('.kp-kb-error')).toBeNull();
    expect(root.querySelectorAll('input.kp-kb-check')).toHaveLength(3);
  });

  it('知识库列表失败但连接里已保存允许库：仍按该库显示本地文档与降级提示', async () => {
    kbApi.listKbKnowledgeBases.mockRejectedValueOnce(new Error('知识库服务异常（503）'));
    kbApi.listKbDocuments.mockResolvedValueOnce(
      listVo([makeDoc({ id: 71, fileName: '本地保留.pdf', uploadStatus: 'READY' })], {
        externalUnavailable: true,
        externalMessage: '知识库服务暂不可用，下面只显示本系统上传的文档'
      })
    );
    const root = await mount();
    expect(root.querySelector('.kp-kb-error')?.textContent).toContain('知识库服务异常（503）');
    expect(kbApi.listKbDocuments).toHaveBeenCalledWith('kb-1');
    expect(root.querySelector('.kp-doc-title h2')?.textContent).toBe('文档 · 制度手册');
    const notice = root.querySelector('.kp-doc-external-notice') as HTMLElement;
    expect(notice?.textContent).toContain('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(textOf(root)).toContain('本地保留.pdf');
    expect(textOf(root)).toContain('其中 1 份经本系统上传，0 份为外部上传（只读）');
    expect((root.querySelector('.kp-doc-external-notice') as HTMLElement).querySelector('button')).toBeNull();

    // 服务恢复：点左栏「重试」重新拉库列表，成功后再刷文档列表——左右两栏一起恢复，不留旧 503
    (root.querySelector('button.kp-kb-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.kp-kb-error')).toBeNull();
    expect(kbApi.listKbDocuments).toHaveBeenCalledTimes(2);
    expect(root.querySelector('.kp-doc-external-notice')).toBeNull();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);
  });

  it('文档列表失败：局部错误 + 重试；重试成功显示文档', async () => {
    kbApi.listKbDocuments.mockRejectedValueOnce(new Error('文档接口挂了'));
    const root = await mount();
    expect(root.querySelector('.kp-doc-error')?.textContent).toContain('文档接口挂了');
    const retry = root.querySelector('button.kp-docs-retry') as HTMLButtonElement;
    retry.click();
    await flush();
    expect(root.querySelector('.kp-doc-error')).toBeNull();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);
  });
});

describe('KnowledgePanel：连接回参夹带明文 / 密文扩展字段也不展示', () => {
  it('管理员展开连接设置后只显示掩码，不把 apiKey / credentialCiphertext / plainKey 渲染出来', async () => {
    const leaky = {
      ...CONN,
      apiKey: 'sk-live-secret-LEAK',
      credentialCiphertext: 'ENC_LEAK_CIPHER',
      plainKey: 'sk-plain-LEAK'
    };
    kbApi.getKbConnection.mockResolvedValue(leaky);
    const root = await mount();
    openConnectionForm(root);
    await flush();
    expect(root.innerHTML).not.toContain('sk-live-secret-LEAK');
    expect(root.innerHTML).not.toContain('ENC_LEAK_CIPHER');
    expect(root.innerHTML).not.toContain('sk-plain-LEAK');
    expect((root.querySelector('input.kp-input-key') as HTMLInputElement).value).toBe('');
    expect(textOf(root)).toContain('已保存：sk-****1234；留空表示不改密钥');
  });
});

describe('KnowledgePanel：检索与引用区（Q4-1 / W6-F2）', () => {
  it('管理员已配置：展示标题、说明、指标与日志表（列 / 旧行仅哈希 / 状态人话 / 口径 tooltip）', async () => {
    kbApi.listKbCallLogs.mockResolvedValueOnce(
      makeCallLogPage({
        total: 2,
        items: [
          makeCallLog(),
          makeCallLog({
            id: 'log-2',
            queryText: null,
            connectionName: null,
            connectionId: 'conn-9',
            hitCount: 0,
            durationMs: null,
            status: 'BLOCKED',
            createTime: '2026-12-22 09:05:00'
          })
        ]
      })
    );
    const root = await mount();
    expect(kbApi.listKbCallLogs).toHaveBeenCalledTimes(1);
    expect(kbApi.listKbCallLogs).toHaveBeenCalledWith({ pageNum: 1, pageSize: 20 });

    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(section).not.toBeNull();
    const text = textOf(section);
    expect(text).toContain('检索与引用');
    expect(text).toContain('检索日志保留 90 天 · 每条引用可追溯到文档片段');
    expect(text).toContain('检索验收题 10/10 · 2026-12-28');
    expect(text).toContain('本地模拟连接自动验收');
    expect(text).toContain('引用命中率 66.7%');
    expect(text).toContain('回答带出处的比例');
    const rateMetric = section.querySelector('.kbcl-metric--rate') as HTMLElement;
    expect(rateMetric.getAttribute('title')).toBe('回答带出处的比例（近 30 天命中数 ÷ 全部检索）');

    const headers = Array.from(section.querySelectorAll('th')).map((th) => (th.textContent ?? '').trim());
    expect(headers).toEqual(['时间', '问题', '知识库连接', '引用条数', '延迟', '结果']);
    const rows = Array.from(section.querySelectorAll('tr.kbcl-row'));
    expect(rows).toHaveLength(2);
    const first = Array.from(rows[0].querySelectorAll('td')).map((td) => (td.textContent ?? '').trim());
    expect(first).toEqual(['2026-12-23 14:20', '请假流程是什么', '公司制度库', '2', '120 ms', '成功']);
    const second = Array.from(rows[1].querySelectorAll('td')).map((td) => (td.textContent ?? '').trim());
    expect(second).toEqual(['2026-12-22 09:05', '（仅哈希）', 'conn-9', '0', '—', '被拦截']);

    // 原有工作台与文档区继续存在
    expect(root.querySelector('.kp-work')).not.toBeNull();
    expect(root.querySelector('.kp-doc-card')).not.toBeNull();
  });

  it('加载态：先显示「正在读取检索日志…」，返回后渲表格', async () => {
    let resolveLogs: (v: unknown) => void = () => {};
    kbApi.listKbCallLogs.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveLogs = resolve;
      })
    );
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(section).not.toBeNull();
    expect(textOf(section)).toContain('正在读取检索日志…');
    expect(section.querySelector('table')).toBeNull();

    resolveLogs(makeCallLogPage());
    await flush();
    expect(textOf(section)).not.toContain('正在读取检索日志…');
    expect(section.querySelectorAll('tr.kbcl-row')).toHaveLength(1);
  });

  it('空态：无日志显示「还没有检索日志」；验收 0/0 显示「暂无记录」，不报错', async () => {
    kbApi.listKbCallLogs.mockResolvedValueOnce(
      makeCallLogPage({
        total: 0,
        items: [],
        summary: {
          totalCalls: 0,
          citationHitCount: 0,
          citationHitRate: null,
          acceptancePassed: 0,
          acceptanceTotal: 0,
          acceptanceCheckedAt: null,
          acceptanceMethod: null
        }
      })
    );
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    const text = textOf(section);
    expect(text).toContain('还没有检索日志');
    expect(text).toContain('检索验收题 · 暂无记录');
    expect(text).toContain('引用命中率 —');
    expect(section.querySelector('table')).toBeNull();
    expect(section.querySelector('.kbcl-pager')).toBeNull();
  });

  it('失败态：显示错误与重试；重试成功恢复表格，不影响知识库页其余内容', async () => {
    kbApi.listKbCallLogs.mockRejectedValueOnce(new Error('检索日志接口挂了'));
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(textOf(section)).toContain('检索日志接口挂了');
    expect(section.querySelector('.kbcl-error')).not.toBeNull();
    expect(root.querySelector('.kp-error')).toBeNull();
    expect(root.querySelector('.kp-work')).not.toBeNull();

    kbApi.listKbCallLogs.mockResolvedValueOnce(makeCallLogPage());
    (section.querySelector('.kbcl-retry') as HTMLButtonElement).click();
    await flush();
    expect(kbApi.listKbCallLogs).toHaveBeenCalledTimes(2);
    expect(section.querySelectorAll('tr.kbcl-row')).toHaveLength(1);
    expect(textOf(section)).not.toContain('检索日志接口挂了');
  });

  it('403：显示无权限占位、不弹错误提示、无重试按钮，知识库页其余部分正常', async () => {
    kbApi.listKbCallLogs.mockRejectedValueOnce({ code: 403, message: '没有权限' });
    ep.ElMessage.error.mockClear();
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(textOf(section)).toContain('没有查看检索日志的权限');
    expect(section.querySelector('.kbcl-error')).toBeNull();
    expect(section.querySelector('.kbcl-retry')).toBeNull();
    expect(root.querySelector('.kp-work')).not.toBeNull();
    expect(root.querySelector('.kp-error')).toBeNull();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });

  it('分页：按 total 算页数，上一页 / 下一页按钮禁用边界与翻页请求参数正确', async () => {
    kbApi.listKbCallLogs
      .mockResolvedValueOnce(makeCallLogPage({ total: 45, pageNum: 1, pageSize: 20 }))
      .mockResolvedValueOnce(makeCallLogPage({ total: 45, pageNum: 2, pageSize: 20, items: [makeCallLog({ id: 'log-21' })] }))
      .mockResolvedValueOnce(makeCallLogPage({ total: 45, pageNum: 1, pageSize: 20 }));
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(textOf(section)).toContain('第 1 / 3 页 · 共 45 条');
    let prev = section.querySelector('.kbcl-prev') as HTMLButtonElement;
    let next = section.querySelector('.kbcl-next') as HTMLButtonElement;
    expect(prev.disabled).toBe(true);
    expect(next.disabled).toBe(false);

    next.click();
    await flush();
    expect(kbApi.listKbCallLogs).toHaveBeenLastCalledWith({ pageNum: 2, pageSize: 20 });
    expect(textOf(section)).toContain('第 2 / 3 页 · 共 45 条');
    prev = section.querySelector('.kbcl-prev') as HTMLButtonElement;
    next = section.querySelector('.kbcl-next') as HTMLButtonElement;
    expect(prev.disabled).toBe(false);
    expect(next.disabled).toBe(false);

    prev.click();
    await flush();
    expect(kbApi.listKbCallLogs).toHaveBeenLastCalledWith({ pageNum: 1, pageSize: 20 });
    expect(textOf(section)).toContain('第 1 / 3 页 · 共 45 条');
  });

  it('最后一页：下一页禁用；上一页可返回', async () => {
    kbApi.listKbCallLogs.mockResolvedValueOnce(
      makeCallLogPage({ total: 25, pageNum: 2, pageSize: 20, items: [makeCallLog({ id: 'log-25' })] })
    );
    const root = await mount();
    const section = root.querySelector('.kbcl-card') as HTMLElement;
    expect(textOf(section)).toContain('第 2 / 2 页 · 共 25 条');
    expect((section.querySelector('.kbcl-next') as HTMLButtonElement).disabled).toBe(true);
    expect((section.querySelector('.kbcl-prev') as HTMLButtonElement).disabled).toBe(false);
  });

  it('普通成员：不渲染检索与引用区，也不请求 call-logs 接口', async () => {
    const root = await mount({ canManage: false });
    expect(root.querySelector('.kbcl-card')).toBeNull();
    expect(textOf(root)).not.toContain('检索与引用');
    expect(kbApi.listKbCallLogs).not.toHaveBeenCalled();
  });

  it('未配置知识库：不渲染检索与引用区，也不请求 call-logs 接口', async () => {
    kbApi.getKbConnection.mockResolvedValue(null);
    const root = await mount();
    expect(root.querySelector('.kbcl-card')).toBeNull();
    expect(kbApi.listKbCallLogs).not.toHaveBeenCalled();
  });
});

describe('KnowledgePanel：U02 文档上传/重试结果只属原库', () => {
  function twoKbDocs() {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 1, kbId: 'kb-1', fileName: 'A 原文.docx', uploadStatus: 'READY' })],
      'kb-2': [makeDoc({ id: 3, kbId: 'kb-2', fileName: 'B 原文.docx', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    return docsByKb;
  }

  function clickKb(root: HTMLElement, index: number): void {
    (Array.from(root.querySelectorAll('li.kp-kb-row'))[index] as HTMLElement).click();
  }

  it.each(['上传', '重试'])('切回 A 后，过期列表不能覆盖先完成的%s', async (action) => {
    const data = twoKbDocs();
    const retry = action === '重试';
    if (retry) data['kb-1'][0].uploadStatus = 'FAILED';
    const ready = makeDoc({ id: retry ? 1 : 10, fileName: retry ? 'A 原文.docx' : 'A 新增.md' });
    const result = deferred<typeof ready>();
    const api = retry ? kbApi.retryKbDocument : kbApi.uploadKbDocument;
    api.mockReturnValueOnce(result.promise);
    const root = await mount();
    if (retry) root.querySelector<HTMLButtonElement>('.kp-doc-retry')!.click();
    else pickFile(root, new File(['x'], ready.fileName, { type: 'text/markdown' }));
    await flush();
    expect(api).toHaveBeenCalledTimes(1);
    clickKb(root, 1);
    await flush();
    const old = deferred<(typeof ready)[]>();
    const snapshot = [...data['kb-1']];
    kbApi.listKbDocuments.mockReturnValueOnce(old.promise);
    clickKb(root, 0);
    await flush();
    expect(textOf(root)).toContain('正在读取文档列表');
    data['kb-1'] = retry ? [ready] : [ready, ...snapshot];
    result.resolve(ready);
    await flush();
    old.resolve(snapshot);
    await flush();
    expect(Array.from(root.querySelectorAll('.kp-doc-name'), (el) => el.textContent)).toEqual(data['kb-1'].map((d) => d.fileName));
    expect(root.querySelector('.kp-doc-retry')).toBeNull();
    expect(root.querySelectorAll('.kp-doc-badge')).toHaveLength(data['kb-1'].length);
  });

  it('刷新库列表自动回到 A 时补报一次 A 的失败', async () => {
    twoKbDocs();
    const upload = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockReturnValueOnce(upload.promise);
    const root = await mount();
    pickFile(root, new File(['x'], 'A 新增.md', { type: 'text/markdown' }));
    await flush();
    clickKb(root, 1);
    await flush();
    upload.reject(new Error('A 上传失败'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
    kbApi.listKbKnowledgeBases.mockResolvedValue([KBS[0]]);
    openConnectionForm(root);
    await flush();
    for (let i = 0; i < 2; i++) {
      root.querySelector<HTMLButtonElement>('.kp-save')!.click();
      await flush();
      expect(root.querySelector('.kp-doc-title h2')?.textContent).toContain('制度手册');
      expect(ep.ElMessage.error).toHaveBeenCalledTimes(1);
      expect(ep.ElMessage.error).toHaveBeenCalledWith('A 上传失败');
    }
  });

  it.each(['地址', '凭据'])('保存连接后等待期间修改%s，旧回执不能覆盖新的连接参数', async (field) => {
    const saved = deferred<typeof CONN>();
    kbApi.saveKbConnection.mockReturnValueOnce(saved.promise);
    const root = await mount();
    openConnectionForm(root);
    await flush();
    const key = root.querySelector<HTMLInputElement>('.kp-input-key')!;
    const base = root.querySelector<HTMLInputElement>('.kp-input-base')!;
    setValue(key, 'sample');
    root.querySelector<HTMLButtonElement>('.kp-save')!.click();
    await flush();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    if (field === '地址') setValue(base, 'https://new.example.invalid');
    else setValue(key, 'replacement');
    await flush();
    saved.resolve({ ...CONN });
    await flush();
    expect(root.querySelector<HTMLInputElement>('.kp-input-base')!.value).toBe(field === '地址' ? 'https://new.example.invalid' : CONN.baseUrl);
    expect(root.querySelector<HTMLInputElement>('.kp-input-key')!.value).toBe(field === '地址' ? '' : 'replacement');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');
  });

  it.each([
    ['名称', '成功'],
    ['名称', '失败'],
    ['凭据', '成功'],
    ['凭据', '失败']
  ])('同一连接只更新%s，仍显示原上传进度并收到%s结果', async (field, outcome) => {
    twoKbDocs();
    const upload = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockReturnValueOnce(upload.promise);
    const root = await mount();
    pickFile(root, new File(['x'], 'A 新增.md', { type: 'text/markdown' }));
    await flush();
    openConnectionForm(root);
    await flush();
    if (field === '名称') {
      openAdvanced(root);
      await flush();
      setValue(root.querySelector<HTMLInputElement>('.kp-input-name')!, '仅改名');
    } else {
      setValue(root.querySelector<HTMLInputElement>('.kp-input-key')!, 'sample');
    }
    root.querySelector<HTMLButtonElement>('.kp-save')!.click();
    await flush();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    const payload = kbApi.saveKbConnection.mock.calls[0][0];
    if (field === '名称') expect(payload.displayName).toBe('仅改名');
    else expect(payload.apiKey).toBe('sample');
    expect.soft(root.querySelector<HTMLButtonElement>('.kp-upload-btn')!.disabled).toBe(true);
    expect.soft(textOf(root)).toContain('上传中');
    if (outcome === '成功') upload.resolve(makeDoc({ id: 10, fileName: 'A 新增.md' }));
    else upload.reject(new Error('上传失败样本'));
    await flush();
    expect(root.querySelector<HTMLButtonElement>('.kp-upload-btn')!.disabled).toBe(false);
    if (outcome === '成功') expect(textOf(root)).toContain('A 新增.md');
    else expect(ep.ElMessage.error).toHaveBeenCalledWith('上传失败样本');
  });

  it('上传中切到 B：进度与完成只属 A，B 始终 1 份，切回 A 重读并看到新文件', async () => {
    const docsByKb = twoKbDocs();
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockImplementationOnce((_kb: string, _file: File, onProgress?: (p: number) => void) => {
      onProgress?.(32);
      return pending.promise;
    });
    const root = await mount();
    pickFile(root, new File(['x'], 'A 新增.md', { type: 'text/markdown' }));
    await flush();
    expect(textOf(root)).toContain('上传中 32%');

    clickKb(root, 1);
    await flush();
    expect(root.querySelector('.kp-doc-title h2')?.textContent).toContain('合同模板');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('B 原文.docx');
    expect(root.querySelector('.kp-doc-card')?.textContent).not.toContain('上传中');
    expect(buttonByText(root, '上传到「合同模板」')?.disabled).toBe(true);

    const added = makeDoc({ id: 10, kbId: 'kb-1', fileName: 'A 新增.md', uploadStatus: 'READY' });
    docsByKb['kb-1'].unshift(added);
    pending.resolve(added);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelector('.kp-doc-card')?.textContent).not.toContain('A 新增.md');
    expect(buttonByText(root, '上传到「合同模板」')?.disabled).toBe(false);

    const callsBefore = kbApi.listKbDocuments.mock.calls.filter((c) => c[0] === 'kb-1').length;
    clickKb(root, 0);
    await flush();
    expect(kbApi.listKbDocuments.mock.calls.filter((c) => c[0] === 'kb-1').length).toBeGreaterThan(callsBefore);
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row')).map((r) => r.textContent ?? '');
    expect(rows).toHaveLength(2);
    expect(rows.some((r) => r.includes('A 新增.md'))).toBe(true);
    expect(rows.some((r) => r.includes('A 原文.docx'))).toBe(true);
  });

  it('上传 A→B→A：回到 A 显示原进度，完成后合并落库且不重复', async () => {
    const docsByKb = twoKbDocs();
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockImplementationOnce((_kb: string, _file: File, onProgress?: (p: number) => void) => {
      onProgress?.(32);
      return pending.promise;
    });
    const root = await mount();
    pickFile(root, new File(['x'], 'A 新增.md', { type: 'text/markdown' }));
    await flush();
    clickKb(root, 1);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    clickKb(root, 0);
    await flush();
    expect(textOf(root)).toContain('上传中 32%');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);

    const added = makeDoc({ id: 10, kbId: 'kb-1', fileName: 'A 新增.md', uploadStatus: 'READY' });
    docsByKb['kb-1'].unshift(added);
    pending.resolve(added);
    await flush();
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row')).map((r) => r.textContent ?? '');
    expect(rows).toHaveLength(2);
    expect(rows.some((r) => r.includes('A 新增.md') && r.includes('已就绪'))).toBe(true);
    expect(root.querySelectorAll('.kp-doc-retry')).toHaveLength(0);
  });

  it('重试中切到 B：重试结果不迁到 B；回到 A 重读显示已就绪且不重复', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: 'A 坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })],
      'kb-2': [makeDoc({ id: 21, kbId: 'kb-2', fileName: 'B 原文.docx', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    clickKb(root, 1);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('B 原文.docx');

    docsByKb['kb-1'][0] = { ...docsByKb['kb-1'][0], uploadStatus: 'READY', errorMessage: null };
    pending.resolve({ ...docsByKb['kb-1'][0] });
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('B 原文.docx');
    expect(root.querySelector('.kp-doc-card')?.textContent).not.toContain('A 坏文件.pdf');

    clickKb(root, 0);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('A 坏文件.pdf');
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('已就绪');
    expect(root.querySelectorAll('.kp-doc-retry')).toHaveLength(0);
  });

  it('重试 A→B→A：回到 A 后操作返回，原地更新不重复', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: 'A 坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })],
      'kb-2': [makeDoc({ id: 21, kbId: 'kb-2', fileName: 'B 原文.docx', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    clickKb(root, 1);
    await flush();
    clickKb(root, 0);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(textOf(root)).toContain('解析失败');

    docsByKb['kb-1'][0] = { ...docsByKb['kb-1'][0], uploadStatus: 'READY', errorMessage: null };
    pending.resolve({ ...docsByKb['kb-1'][0] });
    await flush();
    const rows = Array.from(root.querySelectorAll('tr.kp-doc-row')).map((r) => r.textContent ?? '');
    expect(rows).toHaveLength(1);
    expect(rows[0]).toContain('已就绪');
    expect(root.querySelectorAll('.kp-doc-retry')).toHaveLength(0);
  });

  it('同名不同标识：上传 A 同名文件不污染 B；切回 A 显示两份同名', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: '同名.md', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })],
      'kb-2': [makeDoc({ id: 21, kbId: 'kb-2', fileName: '同名.md', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    pickFile(root, new File(['x'], '同名.md', { type: 'text/markdown' }));
    await flush();
    clickKb(root, 1);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelectorAll('.kp-doc-badge')[0]?.textContent).toContain('已就绪');

    const added = makeDoc({ id: 101, kbId: 'kb-1', fileName: '同名.md', uploadStatus: 'READY' });
    docsByKb['kb-1'].unshift(added);
    pending.resolve(added);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelectorAll('.kp-doc-badge')[0]?.textContent).toContain('已就绪');

    clickKb(root, 0);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);
    const badges = Array.from(root.querySelectorAll('.kp-doc-badge')).map((b) => b.textContent ?? '');
    expect(badges).toContain('已就绪');
    expect(badges).toContain('解析失败');
  });

  it('同名不同标识：重试 A 同名文件不污染 B；回到 A 原地更新', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: '同名.md', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })],
      'kb-2': [makeDoc({ id: 21, kbId: 'kb-2', fileName: '同名.md', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    clickKb(root, 1);
    await flush();
    docsByKb['kb-1'][0] = { ...docsByKb['kb-1'][0], uploadStatus: 'READY', errorMessage: null };
    pending.resolve({ ...docsByKb['kb-1'][0] });
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelectorAll('.kp-doc-badge')[0]?.textContent).toContain('已就绪');

    clickKb(root, 0);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(root.querySelectorAll('.kp-doc-badge')[0]?.textContent).toContain('已就绪');
  });

  it('上传迟到失败：B 不弹错，首次切回 A 提示一次且无残留进度行', async () => {
    twoKbDocs();
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    pickFile(root, new File(['x'], 'A 失败.md', { type: 'text/markdown' }));
    await flush();
    clickKb(root, 1);
    await flush();
    pending.reject(new Error('本地上传失败样本'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();

    clickKb(root, 0);
    await flush();
    expect(ep.ElMessage.error).toHaveBeenCalledTimes(1);
    expect(ep.ElMessage.error).toHaveBeenCalledWith('本地上传失败样本');
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(1);
    expect(textOf(root)).not.toContain('上传中');
    expect(root.querySelector('.kp-doc-card')?.textContent).toContain('A 原文.docx');

    ep.ElMessage.error.mockClear();
    clickKb(root, 1);
    await flush();
    clickKb(root, 0);
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });

  it('重试迟到失败：B 不弹错，首次切回 A 提示一次', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: 'A 坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })],
      'kb-2': [makeDoc({ id: 21, kbId: 'kb-2', fileName: 'B 原文.docx', uploadStatus: 'READY' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    const root = await mount();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    clickKb(root, 1);
    await flush();
    pending.reject(new Error('重试失败样本'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();

    clickKb(root, 0);
    await flush();
    expect(ep.ElMessage.error).toHaveBeenCalledTimes(1);
    expect(ep.ElMessage.error).toHaveBeenCalledWith('重试失败样本');
    expect(textOf(root)).toContain('解析失败');
    expect(root.querySelectorAll('.kp-doc-retry')).toHaveLength(1);

    ep.ElMessage.error.mockClear();
    clickKb(root, 1);
    await flush();
    clickKb(root, 0);
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });

  it('上传中取消勾选允许库：不切当前库、不换上传目标，完成后仍落 A', async () => {
    const docsByKb = twoKbDocs();
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.uploadKbDocument.mockImplementationOnce((_kb: string, _file: File, onProgress?: (p: number) => void) => {
      onProgress?.(32);
      return pending.promise;
    });
    const root = await mount();
    pickFile(root, new File(['x'], 'A 新增.md', { type: 'text/markdown' }));
    await flush();
    const checks = Array.from(root.querySelectorAll('input.kp-kb-check')) as HTMLInputElement[];
    checks[0].click();
    checks[0].dispatchEvent(new Event('change', { bubbles: true }));
    await flush();
    expect(root.querySelector('.kp-doc-title h2')?.textContent).toContain('制度手册');
    expect(textOf(root)).toContain('上传中 32%');
    expect(root.querySelector('.kp-kb-dirty')).not.toBeNull();
    expect(kbApi.uploadKbDocument.mock.calls[0][0]).toBe('kb-1');

    const added = makeDoc({ id: 10, kbId: 'kb-1', fileName: 'A 新增.md', uploadStatus: 'READY' });
    docsByKb['kb-1'].unshift(added);
    pending.resolve(added);
    await flush();
    expect(root.querySelectorAll('tr.kp-doc-row')).toHaveLength(2);
    expect((root.querySelectorAll('input.kp-kb-check')[0] as HTMLInputElement).checked).toBe(false);
    expect(root.querySelector('.kp-kb-dirty')).not.toBeNull();
    expect(docsByKb['kb-2']).toHaveLength(1);
  });

  it('卸载后迟到失败：不再弹错、不留状态', async () => {
    twoKbDocs();
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    kbApi.listKbDocuments.mockResolvedValueOnce([
      makeDoc({ id: 11, kbId: 'kb-1', fileName: 'A 坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })
    ]);
    const root = await mount();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    unmount();
    pending.reject(new Error('卸载后迟到失败'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });

  it('失去写权限或切换作用域：旧操作迟到失败不提示也不留待提示', async () => {
    const docsByKb: Record<string, ReturnType<typeof makeDoc>[]> = {
      'kb-1': [makeDoc({ id: 11, kbId: 'kb-1', fileName: 'A 坏文件.pdf', uploadStatus: 'FAILED', errorMessage: '解析失败样本' })]
    };
    kbApi.listKbDocuments.mockImplementation(async (kbId?: string | null) => (docsByKb[String(kbId)] ?? []).map((d) => ({ ...d })));
    const pending = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending.promise);
    const { root, state } = await mountReactive();
    (root.querySelector('.kp-doc-retry') as HTMLButtonElement).click();
    await flush();
    state.canManage = false;
    await flush();
    pending.reject(new Error('权限变化后失败'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();

    state.canManage = true;
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();

    const pending2 = deferred<ReturnType<typeof makeDoc>>();
    kbApi.retryKbDocument.mockReturnValueOnce(pending2.promise);
    await flush();
    root.querySelector<HTMLButtonElement>('.kp-doc-retry')!.click();
    await flush();
    expect(kbApi.retryKbDocument).toHaveBeenCalledTimes(2);
    state.scopeEpoch = 2;
    await flush();
    pending2.reject(new Error('作用域切换后失败'));
    await flush();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
  });
});

describe('KnowledgePanel：U03 连接测试只认当前输入', () => {
  const BASE_A = 'http://8.8.8.8:18080';
  const BASE_B = 'https://b.example.invalid';

  it('在途改服务地址：旧成功不复活，显示目标文案且旧票据不随保存提交', async () => {
    const pending = deferred<Record<string, unknown>>();
    kbApi.testKbConnection.mockReturnValueOnce(pending.promise);
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_B);
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');
    expect((root.querySelector('.kp-btn-test') as HTMLButtonElement).disabled).toBe(true);
    pending.resolve({ status: 'CONNECTED', message: '连接成功', durationMs: 123, testTicket: 'local-ticket' });
    await flush();

    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(textOf(root)).not.toContain('连接正常');
    expect(textOf(root)).not.toContain('123 ms');
    expect(textOf(root)).not.toContain('最后检查');
    expect((root.querySelector('.kp-btn-test') as HTMLButtonElement).disabled).toBe(false);

    ep.ElMessageBox.confirm.mockResolvedValueOnce('confirm');
    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    const payload = kbApi.saveKbConnection.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.testTicket).toBeUndefined();
    expect(payload.baseUrl).toBe(BASE_B);
  });

  it('测试成功后改 B 再改回 A：仍显示目标文案，折叠摘要无旧状态/时间，保存不带旧票据', async () => {
    kbApi.testKbConnection.mockResolvedValueOnce({
      status: 'CONNECTED',
      message: '连接成功',
      durationMs: 123,
      testTicket: 'ticket-a'
    });
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接正常');
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('123 ms');

    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_B);
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_A);
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(bar.textContent).not.toContain('连接正常');
    expect(bar.textContent).not.toContain('123 ms');
    expect(bar.textContent).not.toContain('最后检查');

    (root.querySelector('.kp-fold-close') as HTMLButtonElement).click();
    await flush();
    const fold = root.querySelector('.kp-fold') as HTMLElement;
    expect(fold.textContent).not.toContain('连接正常');
    expect(fold.textContent).not.toContain('最后检查');
    expect(fold.textContent).not.toContain('检索延迟');
    (root.querySelector('.kp-fold') as HTMLElement).click();
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');

    ep.ElMessageBox.confirm.mockClear();
    (root.querySelector('.kp-save') as HTMLButtonElement).click();
    await flush();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    const payload = kbApi.saveKbConnection.mock.calls[0][0] as Record<string, unknown>;
    expect(payload.testTicket).toBeUndefined();
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');
    expect(textOf(root)).not.toContain('最后检查');
  });

  it.each(['失权成功', '失权失败', '切换范围', '卸载'])('保存过程中离开当前身份，忽略旧连接回执 · %s', async (action) => {
    const save = deferred<typeof CONN>();
    kbApi.saveKbConnection.mockReturnValueOnce(save.promise);
    const { root, state } = await mountReactive();
    openConnectionForm(root);
    await flush();
    root.querySelector<HTMLButtonElement>('.kp-save')!.click();
    await flush();
    expect(kbApi.saveKbConnection).toHaveBeenCalledTimes(1);
    if (action === '卸载') unmount();
    else if (action === '切换范围') state.scopeEpoch = 2;
    else state.canManage = false;
    await flush();
    if (action === '失权失败') save.reject(new Error('旧保存失败'));
    else save.resolve({ ...CONN, displayName: '旧连接回执' });
    await flush();
    expect(ep.ElMessage.success).not.toHaveBeenCalled();
    expect(ep.ElMessage.error).not.toHaveBeenCalled();
    expect(textOf(root)).not.toContain('旧保存失败');
  });

  it('只改连接名称不作废测试结果；在途改名称也保留成功响应', async () => {
    kbApi.testKbConnection.mockResolvedValueOnce({
      status: 'CONNECTED',
      message: '连接成功',
      durationMs: 123,
      testTicket: 'ticket-a'
    });
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('123 ms');

    openAdvanced(root);
    await flush();
    setValue(root.querySelector('input.kp-input-name') as HTMLInputElement, '改名演示');
    await flush();
    let bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接正常');
    expect(bar.textContent).toContain('123 ms');
    expect(bar.textContent).toContain('最后检查');

    const pending = deferred<Record<string, unknown>>();
    kbApi.testKbConnection.mockReturnValueOnce(pending.promise);
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    setValue(root.querySelector('input.kp-input-name') as HTMLInputElement, '改名演示二');
    await flush();
    pending.resolve({ status: 'CONNECTED', message: '连接成功', durationMs: 123, testTicket: 'ticket-b' });
    await flush();
    bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接正常');
    expect(bar.textContent).toContain('123 ms');
    expect((root.querySelector('input.kp-input-name') as HTMLInputElement).value).toBe('改名演示二');
  });

  it('改工作空间立即失效；改回原值也要求重测', async () => {
    kbApi.testKbConnection.mockResolvedValueOnce({
      status: 'CONNECTED',
      message: '连接成功',
      durationMs: 123,
      testTicket: 'ticket-a'
    });
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    openAdvanced(root);
    await flush();
    setValue(root.querySelector('input.kp-input-ws') as HTMLInputElement, 'ws-b');
    await flush();
    expect(root.querySelector('.kp-statusbar')?.textContent).toContain('连接信息已改动，请重新测试。');
    setValue(root.querySelector('input.kp-input-ws') as HTMLInputElement, 'ws-demo-01');
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(bar.textContent).not.toContain('连接正常');
    expect(bar.textContent).not.toContain('123 ms');
  });

  it('在途改地址后迟到失败：不显示旧失败，也不覆盖改动提示', async () => {
    const pending = deferred<Record<string, unknown>>();
    kbApi.testKbConnection.mockReturnValueOnce(pending.promise);
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_B);
    await flush();
    pending.reject(new Error('本地失败样本'));
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect(bar.textContent).not.toContain('连接失败');
    expect(textOf(root)).not.toContain('本地失败样本');
    expect((root.querySelector('.kp-btn-test') as HTMLButtonElement).disabled).toBe(false);
  });

  it('私网确认等待期间改了地址：确认后不自动改标记也不自动重测', async () => {
    kbApi.testKbConnection.mockRejectedValueOnce({ message: 'PRIVATE_NETWORK_CONFIRM_REQUIRED' });
    const confirmPending = deferred<string>();
    ep.ElMessageBox.confirm.mockReturnValueOnce(confirmPending.promise);
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush(20);
    expect(ep.ElMessageBox.confirm).toHaveBeenCalledTimes(1);
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_B);
    await flush();
    confirmPending.resolve('confirm');
    await flush(20);
    expect(kbApi.testKbConnection).toHaveBeenCalledTimes(1);
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接信息已改动，请重新测试。');
    expect((root.querySelector('input.kp-input-base') as HTMLInputElement).value).toBe(BASE_B);
  });

  it('改 B 后重新测试：只显示 B 的新结果与耗时', async () => {
    kbApi.testKbConnection
      .mockResolvedValueOnce({ status: 'CONNECTED', message: '连接成功', durationMs: 123, testTicket: 'ticket-a' })
      .mockResolvedValueOnce({ status: 'CONNECTED', message: '连接成功', durationMs: 87, testTicket: 'ticket-b' });
    const root = await mount();
    openConnectionForm(root);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    setValue(root.querySelector('input.kp-input-base') as HTMLInputElement, BASE_B);
    await flush();
    (root.querySelector('.kp-btn-test') as HTMLButtonElement).click();
    await flush();
    const bar = root.querySelector('.kp-statusbar') as HTMLElement;
    expect(bar.textContent).toContain('连接正常');
    expect(bar.textContent).toContain('87 ms');
    expect(bar.textContent).not.toContain('123 ms');
  });
});
