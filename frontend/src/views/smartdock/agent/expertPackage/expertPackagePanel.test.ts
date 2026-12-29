/**
 * @vitest-environment jsdom
 *
 * 专家包面板 + 三个弹窗（二期之三 WP4）：状态、权限只读、向导 scanToken 流、更新确认、回滚。
 * 只测纯交互与文案（不依赖浏览器 / 网络）；样式与布局由独立视觉验收另验。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type {
  ExpertPackageDetail,
  ExpertPackageListResult,
  ImportConfirmResult,
  ScanResult,
  UpdatePreviewResult
} from '@/api/smartdock/assistant/expertPackage';

const api = vi.hoisted(() => ({
  listExpertPackages: vi.fn(),
  getExpertPackageDetail: vi.fn(),
  installExpertPackage: vi.fn(),
  scanExpertPackageImport: vi.fn(),
  confirmExpertPackageImport: vi.fn(),
  previewExpertPackageUpdate: vi.fn(),
  confirmExpertPackageUpdate: vi.fn(),
  rollbackExpertPackage: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expertPackage', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expertPackage')>();
  return { ...actual, ...api };
});

import ExpertPackagePanel from './ExpertPackagePanel.vue';

const BUILTIN_SKILLS = Array.from({ length: 16 }, (_, i) => ({
  skillId: `generic-${i + 1}`,
  name: `通用技能${i + 1}`,
  description: `说明${i + 1}`,
  version: '1.0.0'
}));

function recommend(i: number, extra: Partial<ExpertPackageListResult['recommendedPackages'][number]> = {}) {
  return {
    packageId: `pkg-${i}`,
    name: `专家包${i}`,
    displayName: '',
    description: `介绍${i}`,
    version: '1.0.0',
    license: 'MIT',
    expertCount: i,
    skillCount: i + 1,
    installed: false,
    installedVersion: '',
    currentVersion: '',
    hasUpdate: false,
    cautious: false,
    certification: 'official' as const,
    ...extra
  };
}

const ACCEPTANCE_QUESTIONS = Array.from({ length: 10 }, (_, i) => ({
  id: `Q${i + 1}`,
  question: `验收题 ${i + 1}`,
  points: ['要点甲', '要点乙'],
  covered: true
}));

const QUALITY = {
  acceptancePassed: 10,
  acceptanceTotal: 10,
  acceptanceMethod: '发布前要点覆盖核对',
  acceptanceCheckedAt: '2026-12-28',
  acceptanceQuestions: ACCEPTANCE_QUESTIONS,
  selfCheckPassed: 7,
  selfCheckTotal: 7,
  selfCheckCheckedAt: '2026-12-28',
  selfChecks: [
    { id: 'structure', label: '包结构符合标准', ok: true, applicable: true, detail: 'plugin.json 通过' },
    { id: 'docSandbox', label: '文档转换依赖', ok: true, applicable: false, detail: '不适用' }
  ],
  updates: [
    { version: '1.1.0', date: '2026-12-28', acceptance: '10/10', selfCheck: '7/7', changes: ['+1 位专家', '+4 个技能'] },
    { version: '1.0.0', date: '2026-12-20', acceptance: '10/10', selfCheck: '7/7', changes: ['初始版本'] }
  ]
};

function makeList(): ExpertPackageListResult {
  return {
    builtinSkills: { total: 16, items: BUILTIN_SKILLS },
    recommendedPackages: [
      recommend(1, { name: '行政办公', description: '日常办公', license: 'MIT', expertCount: 2, skillCount: 1 }),
      recommend(2, {
        packageId: 'pkg-social',
        name: '社工服务',
        installed: true,
        installedVersion: '1.0.0',
        currentVersion: '1.0.0',
        hasUpdate: true,
        cautious: true,
        expertCount: 4,
        skillCount: 2,
        version: '1.1.0',
        disclaimer: '个案内容仅作辅助参考，不替代持证社工判断',
        prohibited: ['不替代持证社工做危机评估', '紧急情况请立即报警']
      }),
      recommend(3, { installed: true, installedVersion: '2.0.0', currentVersion: '2.0.0', license: 'Apache-2.0', expertCount: 3, skillCount: 2 }),
      recommend(4),
      recommend(5),
      recommend(6),
      recommend(7),
      recommend(8, {
        packageId: 'pkg-finance',
        name: '金融与财务',
        cautious: true,
        license: 'MIT',
        expertCount: 3,
        skillCount: 8,
        version: '1.0.0',
        disclaimer: '内容仅作金融知识辅助参考，不构成投资建议',
        prohibited: ['不推荐具体个股或基金', '不承诺任何收益', '不替代持牌投资顾问'],
        kbBindingRequired: true,
        quality: QUALITY
      }),
      recommend(9, { packageId: 'enterprise-management', name: '企业管理', expertCount: 3, skillCount: 8 }),
      recommend(10, { packageId: 'document-office', name: '文档与办公', expertCount: 3, skillCount: 4 }),
      recommend(11, { packageId: 'project-management', name: '计划与项目管理', expertCount: 3, skillCount: 8 }),
      recommend(12, { packageId: 'pkg-extra', name: '补充专家包', expertCount: 2, skillCount: 2 })
    ],
    installedPackages: [
      {
        packageId: 'pkg-social',
        name: '社工服务',
        displayName: '',
        description: '个案与小组',
        license: 'MIT',
        currentVersion: '1.0.0',
        latestVersion: '1.2.0',
        sourceKind: 'builtin',
        sourceUrl: '',
        installedAt: '2026-12-23T09:00:00+08:00',
        installedBy: '管理员',
        hasUpdate: true,
        localModified: false,
        expertCount: 4,
        skillCount: 2
      },
      {
        packageId: 'pkg-3',
        name: '专家包3',
        displayName: '',
        description: '第三包',
        license: 'Apache-2.0',
        currentVersion: '2.0.0',
        latestVersion: '2.0.0',
        sourceKind: 'zip',
        sourceUrl: 'https://example.com/pkg-3-2.0.0.zip',
        installedAt: '2026-12-20 08:30:00',
        installedBy: '管理员',
        hasUpdate: false,
        localModified: true,
        expertCount: 2,
        skillCount: 3
      }
    ]
  };
}

const DETAIL: ExpertPackageDetail = {
  installed: true,
  packageId: 'pkg-social',
  name: '社工服务',
  displayName: '社工服务专家包',
  description: '个案与小组',
  license: 'MIT',
  sourceKind: 'builtin',
  sourceUrl: 'https://example.com/packages/pkg-social-1.1.0.zip?token=abcdef1234567890',
  sourceRef: '内置推荐包',
  currentVersion: '1.1.0',
  contentHash: 'sha256:current-hash-0123456789abcdef',
  installedAt: '2026-12-23T09:00:00+08:00',
  installedBy: '管理员',
  localModified: true,
  localModifiedSkills: ['随访提醒'],
  expertCount: 4,
  skillCount: 2,
  latestBuiltinVersion: '1.1.0',
  hasUpdate: false,
  versions: [
    {
      version: '1.0.0',
      contentHash: 'sha256:old-hash-0123456789abcdef',
      createdAt: '2026-12-01T09:00:00+08:00',
      createdBy: '管理员',
      current: false,
      localModified: false,
      findingCount: 0,
      note: ''
    },
    {
      version: '1.1.0',
      contentHash: 'sha256:current-hash-0123456789abcdef',
      createdAt: '2026-12-23T09:00:00+08:00',
      createdBy: '管理员',
      current: true,
      localModified: true,
      findingCount: 1,
      note: '本地调整'
    }
  ],
  skills: [
    {
      skillId: 'builtin-skill',
      displayName: '内置技能',
      description: '',
      minRole: 'member',
      version: '1.0.0',
      locallyModified: false,
      disabled: false,
      hasScripts: false,
      builtin: true
    },
    {
      skillId: 'custom-skill',
      displayName: '自写技能',
      description: '',
      minRole: 'member',
      version: '1.0.0',
      locallyModified: false,
      disabled: false,
      hasScripts: false,
      builtin: false
    }
  ],
  experts: [
    {
      slug: 'reviewer',
      name: '样例审查员',
      description: '',
      publishStatus: 'draft',
      packageVersion: '1.1.0',
      published: false
    }
  ],
  findings: []
};

function makeScan(extra: Partial<ScanResult> = {}): ScanResult {
  return {
    scanToken: 'tok-1',
    packageId: 'pkg-zip',
    name: '上传专家包',
    version: '1.0.0',
    license: 'MIT',
    fileName: 'upload.zip',
    sizeBytes: 2048,
    structureOk: true,
    rejected: false,
    cautious: false,
    expertCount: 2,
    skillCount: 1,
    scriptCount: 1,
    mcpCount: 1,
    hookCount: 0,
    expandedBytes: 10 * 1024 * 1024,
    entryCount: 12,
    maxCompressionRatio: 20,
    contentHash: 'abcdef1234567890abcdef1234567890',
    expertNames: ['营养师', '健康管理师'],
    findings: [
      { level: 'warn', code: 'SCRIPTS_NOT_EXECUTED', message: '包含脚本文件，不会自动执行', path: 'scripts/run.js' },
      { level: 'warn', code: 'MCP_NOT_MOUNTED', message: '包含外部服务声明，不会自动启用', path: 'mcp.json' }
    ],
    ...extra
  };
}

const IMPORT_RESULT: ImportConfirmResult = {
  packageId: 'pkg-zip',
  version: '1.0.0',
  importedSkills: 1,
  draftExperts: 2,
  pendingApprovalSkills: 0,
  status: 'IMPORTED'
};

function makePreview(extra: Partial<UpdatePreviewResult> = {}): UpdatePreviewResult {
  return {
    packageId: 'pkg-social',
    currentVersion: '1.0.0',
    newVersion: '1.2.0',
    upToDate: false,
    rejected: false,
    message: '',
    scanToken: 'scan-1',
    license: 'MIT',
    expandedBytes: 4096,
    entryCount: 4,
    maxCompressionRatio: 1.5,
    currentHash: 'oldhash0123456789abcdef',
    targetHash: 'newhash0123456789abcdef',
    findings: [{ level: 'warn', code: 'SCRIPTS_NOT_EXECUTED', message: '包含脚本文件', path: null }],
    summary: {
      addedExperts: ['营养师'],
      addedSkills: ['饮食记录'],
      modifiedExperts: [],
      modifiedSkills: [],
      localModifiedSkills: ['随访提醒'],
      publishedExperts: ['健康管理师']
    },
    ...extra
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: { canManage?: boolean; onSwitchToSkills?: () => void } = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertPackagePanel, props) });
  app.mount(host);
  await flush();
  return host;
}

function q<T extends Element = HTMLElement>(root: ParentNode, selector: string): T {
  const el = root.querySelector(selector);
  if (!el) throw new Error(`找不到元素：${selector}`);
  return el as T;
}

function pickFile(input: HTMLInputElement, file: File): void {
  Object.defineProperty(input, 'files', { value: [file], configurable: true });
  input.dispatchEvent(new Event('change'));
}

async function checkBox(el: HTMLInputElement): Promise<void> {
  el.checked = true;
  el.dispatchEvent(new Event('change'));
  await flush(4);
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  vi.clearAllMocks();
});

function mockHappyList(): void {
  api.listExpertPackages.mockResolvedValue(makeList());
  api.getExpertPackageDetail.mockResolvedValue(DETAIL);
  api.installExpertPackage.mockResolvedValue(IMPORT_RESULT);
  api.scanExpertPackageImport.mockResolvedValue(makeScan());
  api.confirmExpertPackageImport.mockResolvedValue(IMPORT_RESULT);
  api.previewExpertPackageUpdate.mockResolvedValue(makePreview());
  api.confirmExpertPackageUpdate.mockResolvedValue(undefined);
  api.rollbackExpertPackage.mockResolvedValue({
    status: 'ROLLED_BACK',
    upToDate: false,
    version: '1.0.0',
    currentVersion: '1.0.0',
    message: ''
  });
}

describe('ExpertPackagePanel · 管理员', () => {
  it('F3a-F3c：内置通用技能 4 个 + 查看全部、12 个推荐包卡（图标/标签/底对齐）、已安装浅底行卡', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });

    const builtin = q(root, '.ep-builtin');
    expect(builtin.textContent).toContain('内置通用技能');
    expect(builtin.textContent).toContain('查看全部 ›');
    expect(builtin.textContent).toContain('16 个 · 随应用升级 · 只读；可在技能库停用');
    expect(builtin.textContent).not.toContain('另有');
    expect(root.querySelectorAll('.ep-builtin-item').length).toBe(4);
    expect(q(root, '.ep-builtin-item').textContent).toContain('通用技能1');
    expect(q(root, '.ep-builtin-id').textContent?.trim()).toBe('generic-1');

    expect(root.querySelectorAll('.ep-pkg').length).toBe(12);
    const office = q(root, '.ep-pkg[data-package-id="pkg-1"]');
    expect(office.querySelector('.ep-pkg-ico')).not.toBeNull();
    expect(office.textContent).toContain('2 位专家');
    expect(office.textContent).toContain('1 个技能');
    expect(office.textContent).toContain('MIT');
    expect(office.textContent).toContain('未安装');
    expect(q(root, '.ep-head').textContent).toContain('导入 ZIP');

    const social = q(root, '.ep-inst-row[data-package-id="pkg-social"]');
    expect(social.textContent).toContain('随应用内置');
    expect(social.textContent).toContain('4 位专家');
    expect(social.textContent).toContain('2 个技能');
    expect(social.textContent).toContain('安装时间 2026-12-23 09:00');
    expect(social.textContent).toContain('可更新 v1.2.0');
    expect(social.textContent).toContain('v1.0.0');
    expect(social.querySelector('.ep-check-update')).not.toBeNull();
    expect(social.querySelector('.ep-rollback')).not.toBeNull();
    expect(social.querySelector('.ep-toggle')).toBeNull();

    const zipRow = q(root, '.ep-inst-row[data-package-id="pkg-3"]');
    expect(zipRow.textContent).toContain('上传 ZIP');
    expect(zipRow.textContent).toContain('2 位专家');
    expect(zipRow.textContent).toContain('3 个技能');
    expect(zipRow.textContent).toContain('安装时间 2026-12-20 08:30');
    expect(zipRow.textContent).toContain('本地已修改');
    expect(zipRow.textContent).toContain('v2.0.0');
    expect(zipRow.textContent).not.toContain('已停用');
    expect(zipRow.querySelector('.ep-toggle')).toBeNull();
    expect(root.querySelector('table')).toBeNull();

    // F1a：非审慎包安装只传 packageId 一个参数，不带 cautiousConfirmed
    const installBtn = q<HTMLButtonElement>(root, '.ep-pkg[data-package-id="pkg-1"] .ep-install');
    installBtn.click();
    await flush();
    expect(api.installExpertPackage).toHaveBeenCalledWith('pkg-1');
    expect(api.installExpertPackage.mock.calls[0].length).toBe(1);
    expect(api.listExpertPackages).toHaveBeenCalledTimes(2);
    // F1b：安装完成文案用回包 importedSkills / draftExperts，不自己数
    expect(root.textContent).toContain('已安装「行政办公」：导入技能 1 个 · 专家草稿 2 位');

    // 推荐包：已装且有更新出「更新」；已是最新无「更新」不留「已安装」顶部标签
    expect(q(root, '.ep-pkg[data-package-id="pkg-social"] .ep-update')).not.toBeNull();
    const pkg3Card = q(root, '.ep-pkg[data-package-id="pkg-3"]');
    expect(pkg3Card.textContent).toContain('已装 v2.0.0');
    expect(pkg3Card.querySelector('.ep-update')).toBeNull();
    expect(pkg3Card.querySelector('.ep-tag')?.textContent?.trim()).not.toBe('已安装');
  });

  it('F1a：审慎包安装前二次确认按包元数据泛化（包名/disclaimer/prohibited/知识库要求，不写死健康社工），取消不调接口，确认带 cautiousConfirmed:true', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    const card = q(root, '.ep-pkg[data-package-id="pkg-finance"]');
    q<HTMLButtonElement>(card, '.ep-install').click();
    await flush(2);
    expect(api.installExpertPackage).not.toHaveBeenCalled();
    const dlg = q(root, '.ep-dialog[aria-label="确认安装审慎专家包"]');
    expect(dlg.textContent).toContain('金融与财务');
    expect(dlg.textContent).toContain('内容仅作金融知识辅助参考，不构成投资建议');
    expect(dlg.textContent).toContain('不推荐具体个股或基金');
    expect(dlg.textContent).toContain('不承诺任何收益');
    expect(dlg.textContent).toContain('不替代持牌投资顾问');
    expect(dlg.textContent).toContain('不回答并提示稍后重试');
    expect(dlg.textContent).not.toContain('健康 / 社工');
    expect(dlg.textContent).not.toContain('不替代医生');

    q<HTMLButtonElement>(root, '.ep-dialog .ep-btn').click(); // 取消
    await flush(2);
    expect(root.querySelector('.ep-mask')).toBeNull();
    expect(api.installExpertPackage).not.toHaveBeenCalled();

    q<HTMLButtonElement>(card, '.ep-install').click();
    await flush(2);
    q<HTMLButtonElement>(root, '.ep-cautious-ok').click();
    await flush();
    expect(api.installExpertPackage).toHaveBeenCalledWith('pkg-finance', { cautiousConfirmed: true });
    expect(root.textContent).toContain('已安装「金融与财务」：导入技能 1 个 · 专家草稿 2 位');
  });

  it('F1a：安装失败显示后端人话提示，不显示成功提示', async () => {
    mockHappyList();
    api.installExpertPackage.mockRejectedValueOnce({ response: { data: { msg: '技能库暂不可写，请稍后重试' } } });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-pkg[data-package-id="pkg-1"] .ep-install').click();
    await flush();
    expect(root.textContent).toContain('技能库暂不可写，请稍后重试');
    expect(root.textContent).not.toContain('已安装「行政办公」');
  });

  it('已安装包行没有包级停用 / 启用按钮，也没有「已停用」标签', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    expect(root.querySelector('.ep-toggle')).toBeNull();
    expect(root.querySelector('.ep-row[data-package-id="pkg-3"]')?.textContent).not.toContain('已停用');
    expect(root.querySelector('.ep-row[data-package-id="pkg-social"]')?.textContent).not.toContain('停用');
  });
});

describe('ExpertPackagePanel · 成员只读 / 状态', () => {
  it('成员看不到安装 / 更新 / 回滚 / 导入按钮，只看到只读与由管理员安装', async () => {
    mockHappyList();
    const root = await mount({ canManage: false });
    expect(root.querySelector('.ep-import')).toBeNull();
    expect(root.querySelector('.ep-install')).toBeNull();
    expect(root.querySelector('.ep-update')).toBeNull();
    expect(root.querySelector('.ep-check-update')).toBeNull();
    expect(q(root, '.ep-pkg[data-package-id="pkg-social"]').textContent).toContain('管理员可更新 v1.1.0');
    expect(root.querySelector('.ep-rollback')).toBeNull();
    expect(root.querySelector('.ep-toggle')).toBeNull();
    expect(q(root, '.ep-head').textContent).toContain('只读');
    expect(q(root, '.ep-pkg[data-package-id="pkg-1"]').textContent).toContain('由管理员安装');
    expect(q(root, '.ep-row[data-package-id="pkg-social"] .ep-detail')).not.toBeNull();

    // 成员打开详情仍可看版本，但没有回滚按钮
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    const dialog = q(root, '.epd-detail');
    expect(dialog.textContent).toContain('版本快照');
    expect(dialog.querySelector('.epd-rollback-btn')).toBeNull();
    expect(dialog.querySelector('.epd-confirm')).toBeNull();
    expect(dialog.textContent).toContain('来源');
  });

  it('加载中 / 读取失败（重试）/ 空态', async () => {
    let resolveList: (v: ExpertPackageListResult) => void = () => {};
    api.listExpertPackages.mockReturnValueOnce(new Promise((r) => (resolveList = r)));
    const root = await mount({ canManage: true });
    expect(root.textContent).toContain('正在读取专家包…');
    resolveList(makeList());
    await flush();
    expect(root.querySelector('.ep-pkg')).not.toBeNull();
    app?.unmount();
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    api.listExpertPackages.mockRejectedValueOnce(new Error('Network Error'));
    const errRoot = await mount({ canManage: true });
    expect(errRoot.textContent).toContain('专家包没读出来');
    expect(errRoot.textContent).toContain('专家包读取失败，请稍后重试');
    api.listExpertPackages.mockResolvedValueOnce(makeList());
    q<HTMLButtonElement>(errRoot, '.ep-retry').click();
    await flush();
    expect(errRoot.querySelector('.ep-pkg')).not.toBeNull();
    app?.unmount();
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    api.listExpertPackages.mockResolvedValueOnce({
      builtinSkills: { total: 0, items: [] },
      recommendedPackages: [],
      installedPackages: []
    });
    const emptyRoot = await mount({ canManage: true });
    expect(emptyRoot.textContent).toContain('还没有安装专家包');
    expect(emptyRoot.textContent).toContain('推荐专家包由管理员按需安装；也可以导入标准 ZIP 包。');
    expect(emptyRoot.textContent).toContain('导入 ZIP');
    expect(emptyRoot.textContent).toContain('查看推荐专家包');
    expect(emptyRoot.textContent).toContain('暂无推荐专家包');
    expect(emptyRoot.querySelector('table')).toBeNull();
    app?.unmount();
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    api.listExpertPackages.mockResolvedValueOnce({
      builtinSkills: { total: 0, items: [] },
      recommendedPackages: [],
      installedPackages: []
    });
    const memberEmpty = await mount({ canManage: false });
    expect(memberEmpty.textContent).toContain('还没有安装专家包');
    expect(memberEmpty.querySelector('.ep-empty-acts')).toBeNull();
  });

  it('「在技能库查看全部」抛 switch-to-skills', async () => {
    mockHappyList();
    const onSwitchToSkills = vi.fn();
    const root = await mount({ canManage: true, onSwitchToSkills });
    q<HTMLButtonElement>(root, '.ep-builtin .ep-link').click();
    expect(onSwitchToSkills).toHaveBeenCalledTimes(1);
  });
});

describe('导入向导（4 步）', () => {
  it('非法格式挡住 → 扫描告警分需确认 → 必须人工勾选 → confirm 带一次性 scanToken → 完成', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-import').click();
    await flush(2);
    expect(q(root, '.epi-steps').textContent).toContain('选择文件');
    expect(q(root, '.epi-steps').textContent).toContain('导入完成');

    const input = q<HTMLInputElement>(root, '.epi-file-input');
    pickFile(input, new File(['hello'], 'not-zip.txt', { type: 'text/plain' }));
    await flush(2);
    expect(root.textContent).toContain('只支持 .zip 格式');
    expect(q<HTMLButtonElement>(root, '.epi-next').disabled).toBe(true);

    const zip = new File(['zip-bytes'], 'upload.zip', { type: 'application/zip' });
    pickFile(input, zip);
    await flush(2);
    expect(q<HTMLButtonElement>(root, '.epi-next').disabled).toBe(false);
    q<HTMLButtonElement>(root, '.epi-next').click();
    await flush();
    expect(api.scanExpertPackageImport).toHaveBeenCalledWith(zip);
    // 步骤条：已完成打 ✓、当前第 3 步高亮
    const steps = root.querySelectorAll('.epi-step');
    expect(steps[0].classList.contains('done')).toBe(true);
    expect(steps[0].querySelector('.epi-step-no')?.textContent?.trim()).toBe('✓');
    expect(steps[2].classList.contains('on')).toBe(true);
    expect(steps[2].querySelector('.epi-step-no')?.textContent?.trim()).toBe('3');

    // F4a：顶部总述 + 七行检查清单（✓/⚠ 与扫描结果一致）
    expect(q(root, '.epi-summary-bar').textContent?.trim()).toBe(
      '扫描完成：可以导入为草稿。没有硬性问题；2 条需要你确认。'
    );
    const items = root.querySelectorAll('.epi-check-item');
    expect(items.length).toBe(7);
    const marks = [...items].map((x) => x.querySelector('.epi-check-mark')?.textContent?.trim());
    expect(marks).toEqual(['✓', '✓', '✓', '⚠', '⚠', '✓', '✓']);
    expect(q(root, '.epi-checklist').textContent).toContain('ZIP 2.0 KB ≤ 32 MB');
    expect(q(root, '.epi-checklist').textContent).toContain('解压 10.0 MB ≤ 64 MB');
    expect(q(root, '.epi-checklist').textContent).toContain('12 项 ≤ 2000');
    expect(q(root, '.epi-checklist').textContent).toContain('压缩比 x20 ≤ 100');
    expect(q(root, '.epi-checklist').textContent).toContain('MIT（LICENSE 随包保留）');
    expect(q(root, '.epi-checklist').textContent).toContain('包内脚本 1 个 · 只展示、不执行，启用前需要单独审批');
    expect(q(root, '.epi-checklist').textContent).toContain('MCP 声明 1 项 · 只读展示，不会挂载，也不自动连接');
    expect(q(root, '.epi-checklist').textContent).toContain('没有 hooks 声明');
    expect(q(root, '.epi-checklist').textContent).toContain('技能进技能库；专家先进草稿，管理员审核后才共享');
    expect(q(root, '.epi-checklist').textContent).toContain('技术细节：包含脚本文件，不会自动执行 · scripts/run.js');
    // F4a：右栏包内资产（专家名字 / 许可 / 指纹前 12 位 + title 完整值 / 下一步）
    const assets = q(root, '.epi-assets');
    expect(assets.textContent).toMatch(/专家\s*2\s*位 · 营养师、健康管理师/);
    expect(assets.textContent).toMatch(/技能\s*1\s*个/);
    expect(assets.textContent).toContain('MIT');
    const hash = q(root, '.epi-asset-hash');
    expect(hash.textContent?.trim()).toBe('abcdef123456…');
    expect(hash.getAttribute('title')).toBe('abcdef1234567890abcdef1234567890');
    expect(assets.textContent).toContain('下一步：导入后出现在「已安装专家包」和专家草稿箱，不会直接共享给成员。');
    expect(root.textContent).not.toContain('整包拒收');

    const confirmBtn = q<HTMLButtonElement>(root, '.epi-confirm-import');
    expect(confirmBtn.disabled).toBe(true);
    await checkBox(q<HTMLInputElement>(root, '.epi-confirm-check'));
    expect(confirmBtn.disabled).toBe(false);
    confirmBtn.click();
    await flush();
    expect(api.confirmExpertPackageImport).toHaveBeenCalledWith({ scanToken: 'tok-1', confirmed: true });
    expect(root.textContent).toContain('已导入为草稿');
    expect(root.textContent).toContain('导入技能 1 个 · 专家草稿 2 位');
    expect(root.textContent).toContain('已导入为草稿：导入技能 1 个 · 专家草稿 2 位');
    expect(api.listExpertPackages).toHaveBeenCalledTimes(2);
    q<HTMLButtonElement>(root, '.epi-done').click();
    await flush(2);
    expect(root.querySelector('.epi-dialog')).toBeNull();
  });

  it('F4b：硬性问题整包拒收（红条总述 + 三行键值，无继续导入类按钮）', async () => {
    mockHappyList();
    api.scanExpertPackageImport.mockResolvedValueOnce(
      makeScan({
        rejected: true,
        findings: [{ level: 'hard', code: 'MISSING_PLUGIN_JSON', message: '缺少 plugin.json', path: '' }]
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-import').click();
    await flush(2);
    pickFile(q<HTMLInputElement>(root, '.epi-file-input'), new File(['z'], 'bad.zip'));
    await flush(2);
    q<HTMLButtonElement>(root, '.epi-next').click();
    await flush();
    expect(q(root, '.epi-reject-bar').textContent?.trim()).toBe('这个 ZIP 不是标准专家包：根目录没有清单文件。');
    const rows = root.querySelectorAll('.epi-kv-row');
    expect(rows.length).toBe(3);
    expect(rows[0].textContent).toContain('文件');
    expect(rows[0].textContent).toContain('upload.zip');
    expect(rows[1].textContent).toContain('检查结果');
    expect(rows[1].textContent).toContain('根目录没有包清单文件');
    expect(rows[2].textContent).toContain('可以怎么做');
    expect(rows[2].textContent).toContain('Agent Plugins 1.1.0');
    expect(q(root, '.epi-reject-foot').textContent).toContain('未读取包内任何可执行内容');
    expect(root.querySelector('.epi-confirm-import')).toBeNull();
    expect(root.querySelector('.epi-confirm-check')).toBeNull();
    const btnTexts = [...root.querySelectorAll('.epi-reject-foot button')].map((b) => b.textContent?.trim());
    expect(btnTexts).toEqual(['关闭', '重新选择文件']);
    expect(root.textContent).not.toContain('继续导入');
  });

  it('扫描失败可重试；重新扫描成功后直接显示确认步七行（无审慎额外勾选）', async () => {
    mockHappyList();
    api.scanExpertPackageImport.mockRejectedValueOnce(new Error('扫描服务不可用')).mockResolvedValueOnce(
      makeScan({
        scanToken: 'tok-2',
        cautious: true,
        scriptCount: 0,
        mcpCount: 0,
        expandedBytes: null,
        entryCount: null,
        maxCompressionRatio: null,
        contentHash: '',
        expertNames: [],
        findings: []
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-import').click();
    await flush(2);
    pickFile(q<HTMLInputElement>(root, '.epi-file-input'), new File(['z'], 'health.zip'));
    await flush(2);
    q<HTMLButtonElement>(root, '.epi-next').click();
    await flush();
    expect(root.textContent).toContain('扫描失败');
    expect(root.textContent).toContain('扫描服务不可用');
    q<HTMLButtonElement>(root, '.epi-rescan').click();
    await flush();
    expect(api.scanExpertPackageImport).toHaveBeenCalledTimes(2);
    expect(root.textContent).not.toContain('健康 / 社工');
    expect(root.querySelector('.epi-cautious')).toBeNull();
    expect(q(root, '.epi-summary-bar').textContent?.trim()).toBe(
      '扫描完成：可以导入为草稿。没有硬性问题；0 条需要你确认。'
    );
    // C2 字段缺失时压缩包行只写 ZIP 大小，不写解压/项数/压缩比
    const archiveRow = q(root, '.epi-check-item');
    expect(archiveRow.textContent).toContain('ZIP 2.0 KB ≤ 32 MB');
    expect(archiveRow.textContent).not.toContain('解压');
    expect(archiveRow.textContent).not.toContain('压缩比');
    expect(q(root, '.epi-assets').textContent).toContain('内容指纹');
    expect(q(root, '.epi-asset-hash').textContent?.trim()).toBe('—');

    const confirmBtn = q<HTMLButtonElement>(root, '.epi-confirm-import');
    await checkBox(q<HTMLInputElement>(root, '.epi-confirm-check'));
    expect(confirmBtn.disabled).toBe(false);
    confirmBtn.click();
    await flush();
    expect(api.confirmExpertPackageImport).toHaveBeenCalledWith({
      scanToken: 'tok-2',
      confirmed: true
    });
  });
});

describe('详情与回滚', () => {
  it('F5：详情指纹/来源截断、版本快照行卡、内容清单与内置标签；回滚走独立确认小弹窗', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    expect(api.getExpertPackageDetail).toHaveBeenCalledWith('pkg-social');
    const dialog = q(root, '.epd-detail');
    expect(dialog.textContent).toContain('当前版本');
    expect(dialog.textContent).toContain('v1.1.0');
    const hash = q(dialog, '.epd-hash');
    expect(hash.textContent?.trim()).toBe('sha256:curre…');
    expect(hash.getAttribute('title')).toBe('sha256:current-hash-0123456789abcdef');
    expect(dialog.textContent).not.toContain('sha256:current-hash-0123456789abcdef');
    // 来源记录长串也只显示前 12 位，完整值放 title
    const lines = [...dialog.querySelectorAll('.epd-line')];
    const sourceLine = lines.find((x) => x.textContent?.includes('来源记录'));
    expect(sourceLine?.textContent).toContain('内置推荐包 · https://exam…');
    expect(sourceLine?.getAttribute('title')).toContain('https://example.com/packages/');
    expect(dialog.textContent).toContain('本地已修改');
    expect(dialog.textContent).toContain('随访提醒');

    // F5 版本快照行卡：v版本 · 当前版本 · 日期 · N 条扫描提示（+ 本地已修改标签）
    const curRow = q(dialog, '.epd-ver-row[data-version="1.1.0"]');
    expect(curRow.textContent).toContain('v1.1.0');
    expect(curRow.textContent).toContain('当前版本');
    expect(curRow.textContent).toContain('2026-12-23 09:00');
    expect(curRow.textContent).toContain('1 条扫描提示');
    expect(curRow.querySelector('.epd-tag-warn')?.textContent?.trim()).toBe('本地已修改');
    expect(curRow.querySelector('.epd-rollback-btn')).toBeNull();
    expect(dialog.querySelectorAll('.epd-ver-row').length).toBe(2);
    const oldRow = q(dialog, '.epd-ver-row[data-version="1.0.0"]');
    expect(oldRow.querySelector('.epd-rollback-btn')?.textContent?.trim()).toBe('回滚到此版本');

    // F1b / F5 内容清单：应用内置标签 + 悬停说明；专家显示中文名
    const content = q(dialog, '.epd-content');
    expect(content.textContent).toContain('内容清单');
    expect(content.textContent).toContain('内置技能');
    const builtinTag = q(content, '.epd-tag-builtin');
    expect(builtinTag.textContent?.trim()).toBe('应用内置');
    expect(builtinTag.getAttribute('title')).toBe('与应用内置技能同名，沿用应用内置版本，包里这份不写入技能库');
    expect(content.textContent).toContain('自写技能');
    expect(content.querySelectorAll('.epd-tag-builtin').length).toBe(1);
    expect(content.textContent).toContain('样例审查员');

    // 回滚：独立小弹窗（标题 / 副标题 / 提示条 / 当前与将恢复两张卡 / 底部说明与两按钮），无通知勾选
    q<HTMLButtonElement>(oldRow, '.epd-rollback-btn').click();
    await flush(2);
    expect(api.rollbackExpertPackage).not.toHaveBeenCalled();
    const rb = q(dialog, '.epd-rb-dialog');
    expect(rb.textContent).toContain('回滚专家包');
    expect(q(rb, '.epd-rb-sub').textContent?.trim()).toBe('社工服务 · v1.1.0 → v1.0.0');
    expect(q(rb, '.epd-rb-notice').textContent).toContain(
      '回滚到 v1.0.0？当前 v1.1.0 会先保存为快照；已发布专家保持当前线上快照，回滚后的专家需要重新审核。'
    );
    expect(rb.querySelectorAll('.epd-rb-card').length).toBe(2);
    expect(rb.textContent).toContain('当前');
    expect(rb.textContent).toContain('将恢复');
    expect(rb.textContent).toContain('sha256:old-h…');
    expect(rb.querySelector('input[type="checkbox"]')).toBeNull();
    expect(q(rb, '.epd-rb-hint').textContent?.trim()).toBe('回滚不重新下载，直接切回旧快照');
    const rbActs = [...rb.querySelectorAll('.epd-rb-acts button')].map((b) => b.textContent?.trim());
    expect(rbActs).toEqual(['取消', '备份当前并回滚']);

    q<HTMLButtonElement>(rb, '.epd-rollback-confirm').click();
    await flush();
    expect(api.rollbackExpertPackage).toHaveBeenCalledWith({
      packageId: 'pkg-social',
      version: '1.0.0',
      contentHash: 'sha256:old-hash-0123456789abcdef',
      confirmed: true
    });
    expect(dialog.querySelector('.epd-rb-dialog')).toBeNull();
    expect(dialog.textContent).toContain('已回滚到 v1.0.0');
    expect(api.listExpertPackages).toHaveBeenCalledTimes(2);
    expect(api.getExpertPackageDetail).toHaveBeenCalledTimes(2);
  });

  it('回滚返回 UP_TO_DATE 时如实提示当前已是目标版本，不假报已回滚', async () => {
    mockHappyList();
    api.rollbackExpertPackage.mockResolvedValueOnce({
      status: 'UP_TO_DATE',
      upToDate: true,
      version: '1.0.0',
      currentVersion: '1.0.0',
      message: ''
    });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    q<HTMLButtonElement>(root, '.epd-rollback-btn').click();
    await flush(2);
    q<HTMLButtonElement>(root, '.epd-rb-dialog .epd-rollback-confirm').click();
    await flush();
    expect(root.textContent).toContain('当前已是 v1.0.0（未改动）');
    expect(root.textContent).not.toContain('已回滚到 v1.0.0');
  });

  it('确认导入失败后主按钮禁用，重新扫描拿新令牌后恢复可用', async () => {
    mockHappyList();
    api.confirmExpertPackageImport.mockRejectedValueOnce(new Error('已安装'));
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-import').click();
    await flush(2);
    pickFile(q<HTMLInputElement>(root, '.epi-file-input'), new File(['z'], 'health.zip'));
    await flush(2);
    q<HTMLButtonElement>(root, '.epi-next').click();
    await flush();
    await checkBox(q<HTMLInputElement>(root, '.epi-confirm-check'));
    const confirmBtn = q<HTMLButtonElement>(root, '.epi-confirm-import');
    expect(confirmBtn.disabled).toBe(false);
    confirmBtn.click();
    await flush();
    expect(root.querySelector('.epi-error')).not.toBeNull();
    expect(q<HTMLButtonElement>(root, '.epi-confirm-import').disabled).toBe(true);
    q<HTMLButtonElement>(root, '.epi-rescan').click();
    await flush();
    await checkBox(q<HTMLInputElement>(root, '.epi-confirm-check'));
    expect(q<HTMLButtonElement>(root, '.epi-confirm-import').disabled).toBe(false);
  });

  it('回滚弹窗取消不发请求', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    q<HTMLButtonElement>(root, '.epd-rollback-btn').click();
    await flush(2);
    q<HTMLButtonElement>(root, '.epd-rollback-cancel').click();
    await flush(2);
    expect(root.querySelector('.epd-rb-dialog')).toBeNull();
    expect(api.rollbackExpertPackage).not.toHaveBeenCalled();
  });

  it('详情读取失败显示重试', async () => {
    mockHappyList();
    api.getExpertPackageDetail.mockRejectedValueOnce({ response: { data: { msg: '详情读取超时' } } });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    expect(q(root, '.epd-detail').textContent).toContain('详情读取超时');
    api.getExpertPackageDetail.mockResolvedValueOnce(DETAIL);
    q<HTMLButtonElement>(root, '.epd-retry').click();
    await flush();
    expect(q(root, '.epd-detail').textContent).toContain('版本快照');
  });
});

describe('更新预览 / 确认', () => {
  it('F6：更新弹窗副标题、扫描完成条、四行摘要、两个默认勾选与提交成功', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-check-update').click();
    await flush();
    await flush();
    expect(api.previewExpertPackageUpdate).toHaveBeenCalledWith({ packageId: 'pkg-social', file: null });
    expect(q(root, '.epu-sub').textContent?.trim()).toBe('社工服务 · v1.0.0 → v1.2.0');
    expect(q(root, '.epu-scan-ok').textContent?.trim()).toBe('扫描完成，可以更新。');
    const rows = root.querySelectorAll('.epu-sum-row');
    expect(rows.length).toBe(4);
    expect(rows[0].textContent).toContain('新增');
    expect(rows[0].textContent).toContain('营养师、饮食记录');
    expect(rows[1].textContent).toContain('修改');
    expect(rows[1].textContent).toContain('健康管理师');
    expect(rows[2].textContent).toContain('本地修改');
    expect(rows[2].textContent).toContain('随访提醒');
    expect(rows[3].textContent).toContain('许可证 · 扫描');
    expect(rows[3].textContent).toContain('MIT · 1 条需要确认');
    expect(q(root, '.epu-hashline').textContent).toContain('旧版 oldhash01234…');
    expect(q(root, '.epu-hashline').textContent).toContain('新版 newhash01234…');

    const backup = q<HTMLInputElement>(root, '.epu-backup-check');
    const ack = q<HTMLInputElement>(root, '.epu-ack-check');
    expect(backup.checked).toBe(true);
    expect(ack.checked).toBe(true);
    const confirmBtn = q<HTMLButtonElement>(root, '.epu-confirm');
    expect(confirmBtn.textContent?.trim()).toBe('备份并更新');
    expect(confirmBtn.disabled).toBe(false);

    // 只勾知悉不勾备份：按钮叫「更新」且仍可提交（后端 backup 缺省按不备份处理）
    backup.checked = false;
    backup.dispatchEvent(new Event('change'));
    await flush(2);
    expect(confirmBtn.disabled).toBe(false);
    expect(confirmBtn.textContent?.trim()).toBe('更新');
    backup.checked = true;
    backup.dispatchEvent(new Event('change'));
    await flush(2);
    expect(confirmBtn.textContent?.trim()).toBe('备份并更新');

    ack.checked = false;
    ack.dispatchEvent(new Event('change'));
    await flush(2);
    expect(confirmBtn.disabled).toBe(true);
    ack.checked = true;
    ack.dispatchEvent(new Event('change'));
    await flush(2);
    expect(confirmBtn.disabled).toBe(false);

    confirmBtn.click();
    await flush();
    expect(api.confirmExpertPackageUpdate).toHaveBeenCalledWith({
      packageId: 'pkg-social',
      scanToken: 'scan-1',
      confirmed: true,
      backup: true,
      acknowledgedRepublish: true
    });
    await flush();
    expect(root.querySelector('.epu-dialog')).toBeNull();
    expect(api.listExpertPackages).toHaveBeenCalledTimes(2);
    expect(root.textContent).toContain('已更新专家包「社工服务」（v1.0.0 → v1.2.0）');
  });

  it('F6：更新预览被拒收时显示拒收原因、不出确认按钮（不当成可更新）', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockResolvedValueOnce(
      makePreview({
        rejected: true,
        message: '结构检查或安全检查未通过，已拒收',
        scanToken: '',
        upToDate: false,
        findings: [{ level: 'hard', code: 'PATH_TRAVERSAL', message: '压缩包里有指向包外面的路径', path: null }]
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-check-update').click();
    await flush();
    await flush();
    expect(root.querySelector('.epu-rejected')).not.toBeNull();
    expect(q(root, '.epu-rejected').textContent).toContain('结构检查或安全检查未通过，已拒收');
    expect(q(root, '.epu-rejected').textContent).toContain('压缩包里有指向包外面的路径');
    expect(root.querySelector('.epu-scan-ok')).toBeNull();
    expect(root.querySelector('.epu-confirm')).toBeNull();
    expect(api.confirmExpertPackageUpdate).not.toHaveBeenCalled();
  });

  it('F6：不勾备份时确认请求 backup=false，主按钮文案「更新」', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockResolvedValueOnce(
      makePreview({
        summary: {
          addedExperts: [],
          addedSkills: [],
          modifiedExperts: [],
          modifiedSkills: [],
          localModifiedSkills: [],
          publishedExperts: []
        }
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-check-update').click();
    await flush();
    await flush();
    // 即使没有已发布专家（publishedExperts 为空），两个勾选也始终展示且默认勾上
    const backup = q<HTMLInputElement>(root, '.epu-backup-check');
    const ack = q<HTMLInputElement>(root, '.epu-ack-check');
    expect(backup.checked).toBe(true);
    expect(ack.checked).toBe(true);
    backup.checked = false;
    backup.dispatchEvent(new Event('change'));
    await flush(2);
    const confirmBtn = q<HTMLButtonElement>(root, '.epu-confirm');
    expect(confirmBtn.textContent?.trim()).toBe('更新');
    expect(confirmBtn.disabled).toBe(false);
    ack.checked = false;
    ack.dispatchEvent(new Event('change'));
    await flush(2);
    expect(confirmBtn.disabled).toBe(true);
    ack.checked = true;
    ack.dispatchEvent(new Event('change'));
    await flush(2);
    confirmBtn.click();
    await flush();
    expect(api.confirmExpertPackageUpdate).toHaveBeenCalledWith({
      packageId: 'pkg-social',
      scanToken: 'scan-1',
      confirmed: true,
      backup: false
    });
  });

  it('推荐包已安装且有更新 → 更新按钮；已是最新时只显示知道了', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockResolvedValueOnce(
      makePreview({
        currentVersion: '1.2.0',
        newVersion: '1.2.0',
        upToDate: true,
        summary: {
          addedExperts: [],
          addedSkills: [],
          modifiedExperts: [],
          modifiedSkills: [],
          localModifiedSkills: [],
          publishedExperts: []
        }
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-pkg[data-package-id="pkg-social"] .ep-update').click();
    await flush();
    await flush();
    expect(api.previewExpertPackageUpdate).toHaveBeenCalledWith({ packageId: 'pkg-social', file: null });
    expect(root.textContent).toContain('已是最新');
    expect(root.querySelector('.epu-confirm')).toBeNull();
    q<HTMLButtonElement>(root, '.epu-uptodate-ok').click();
    await flush(2);
    expect(root.querySelector('.epu-dialog')).toBeNull();
  });

  it('ZIP 包更新：先选新版 ZIP（非法格式挡住），再比对和确认', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockResolvedValueOnce(
      makePreview({
        packageId: 'pkg-3',
        currentVersion: '2.0.0',
        newVersion: '2.1.0',
        scanToken: 'scan-zip',
        summary: {
          addedExperts: ['新专家'],
          addedSkills: [],
          modifiedExperts: [],
          modifiedSkills: [],
          localModifiedSkills: [],
          publishedExperts: []
        }
      })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-3"] .ep-check-update').click();
    await flush(2);
    expect(api.previewExpertPackageUpdate).not.toHaveBeenCalled();
    expect(root.textContent).toContain('这个专家包来自上传 ZIP');

    const input = q<HTMLInputElement>(root, '.epu-file-input');
    pickFile(input, new File(['x'], 'bad.tar', { type: 'application/x-tar' }));
    await flush(2);
    expect(root.textContent).toContain('只支持 .zip 格式');
    expect(q<HTMLButtonElement>(root, '.epu-start').disabled).toBe(true);

    const zipFile = new File(['new-zip'], 'pkg-3-2.1.0.zip', { type: 'application/zip' });
    pickFile(input, zipFile);
    await flush(2);
    expect(q<HTMLButtonElement>(root, '.epu-start').disabled).toBe(false);
    q<HTMLButtonElement>(root, '.epu-start').click();
    await flush();
    await flush();
    expect(api.previewExpertPackageUpdate).toHaveBeenCalledWith({ packageId: 'pkg-3', file: zipFile });
    expect(root.textContent).toContain('新专家');
    q<HTMLButtonElement>(root, '.epu-confirm').click();
    await flush();
    expect(api.confirmExpertPackageUpdate).toHaveBeenCalledWith({
      packageId: 'pkg-3',
      scanToken: 'scan-zip',
      confirmed: true,
      backup: true
    });
  });

  it('预览失败显示重试，重试成功后进入摘要；确认失败保留弹窗并显示后端提示', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockRejectedValueOnce({ data: { message: '版本比对超时' } }).mockResolvedValueOnce(makePreview());
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-check-update').click();
    await flush();
    expect(root.textContent).toContain('版本比对超时');
    q<HTMLButtonElement>(root, '.epu-retry').click();
    await flush();
    await flush();
    expect(q(root, '.epu-scan-ok').textContent?.trim()).toBe('扫描完成，可以更新。');
    expect(root.textContent).toContain('营养师');

    api.confirmExpertPackageUpdate.mockRejectedValueOnce(new Error('版本冲突，请刷新'));
    q<HTMLButtonElement>(root, '.epu-confirm').click();
    await flush();
    expect(root.textContent).toContain('版本冲突，请刷新');
    expect(root.querySelector('.epu-dialog')).not.toBeNull();
  });
});

describe('专家包正式化（W6 F1）', () => {
  it('卡片显示来源分级、审慎与版本标签，保留专家/技能/许可/已装版本与安装按钮', async () => {
    mockHappyList();
    const root = await mount({ canManage: true });
    const office = q(root, '.ep-pkg[data-package-id="pkg-1"]');
    expect(office.textContent).toContain('官方精选');
    expect(office.textContent).toContain('v1.0.0');
    expect(office.querySelector('.ep-install')).not.toBeNull();

    const social = q(root, '.ep-pkg[data-package-id="pkg-social"]');
    expect(social.textContent).toContain('官方精选');
    expect(social.textContent).toContain('审慎');
    expect(social.textContent).toContain('v1.1.0');
    expect(social.querySelector('.ep-update')).not.toBeNull();

    const fin = q(root, '.ep-pkg[data-package-id="pkg-finance"]');
    expect(fin.textContent).toContain('审慎');
    expect(fin.querySelector('.ep-install')).not.toBeNull();
  });

  it('未安装推荐包点击卡片名称即可预览详情：预览提示/来源/仓库commit路径/三档分级/6门槛/审慎/质量区，且无安装时间与回滚', async () => {
    mockHappyList();
    api.getExpertPackageDetail.mockResolvedValueOnce({
      ...DETAIL,
      packageId: 'pkg-finance',
      name: '金融与财务',
      installed: false,
      currentVersion: '1.0.0',
      latestBuiltinVersion: '1.0.0',
      installedAt: '',
      contentHash: '',
      sourceUrl: '',
      sourceRef: '',
      versions: [],
      certification: 'official',
      sourceRepo: 'JoelLewis/finance_skills',
      sourceCommit: '0123456789abcdef0123456789abcdef01234567',
      sourcePath: 'skills/',
      cautious: true,
      disclaimer: '内容仅作金融知识辅助参考，不构成投资建议',
      prohibited: ['不推荐具体个股或基金', '不承诺任何收益'],
      kbBindingRequired: true,
      quality: QUALITY
    });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-pkg[data-package-id="pkg-finance"] .ep-pkg-name-btn').click();
    await flush();
    expect(api.getExpertPackageDetail).toHaveBeenCalledWith('pkg-finance');
    expect(api.installExpertPackage).not.toHaveBeenCalled();
    const dialog = q(root, '.epd-detail');
    expect(dialog.textContent).toContain('预览：尚未安装（可查看详情与验收记录）');
    expect(dialog.textContent).toContain('来源：内置推荐目录 · 随应用发版');
    expect(dialog.textContent).toContain('JoelLewis/finance_skills');
    expect(dialog.textContent).toContain('0123456789abcdef0123456789abcdef01234567');
    expect(dialog.textContent).toContain('skills/');
    expect(dialog.textContent).toContain('官方精选');
    expect(dialog.textContent).toContain('社区验证');
    expect(dialog.textContent).toContain('自导入');
    expect(q(dialog, '.epd-gates').querySelectorAll('li').length).toBe(6);
    expect(dialog.textContent).toContain('免责声明');
    expect(dialog.textContent).toContain('内容仅作金融知识辅助参考，不构成投资建议');
    expect(dialog.textContent).toContain('不推荐具体个股或基金');
    const quality = q(dialog, '.epd-quality');
    expect(quality.textContent).toContain('10/10');
    expect(quality.textContent).toContain('2026-12-28');
    expect(quality.textContent).toContain('7/7');
    expect(quality.textContent).toContain('包结构符合标准');
    expect(quality.textContent).toContain('查看 10 道验收题与要点');
    expect(quality.textContent).toContain('验收题 1');
    expect(quality.querySelector('.epd-q-check[data-applicable="false"] .epd-q-detail')).toBeNull();
    expect(quality.textContent).toContain('版本更新记录');
    expect(quality.textContent).toContain('v1.1.0');
    expect(quality.textContent).toContain('1.0.0');
    expect(quality.textContent).toContain('+1 位专家');
    expect(quality.textContent).toContain('初始版本');
    expect(dialog.textContent).not.toContain('安装时间：');
    expect(dialog.querySelector('.epd-versions')).toBeNull();
    expect(dialog.querySelector('.epd-rollback-btn')).toBeNull();
    expect(dialog.querySelector('.epd-rb-dialog')).toBeNull();
    expect(dialog.querySelector('.epd-content')).not.toBeNull();
  });

  it('成员也能点开未装推荐包预览，但没有回滚等管理动作', async () => {
    mockHappyList();
    api.getExpertPackageDetail.mockResolvedValueOnce({
      ...DETAIL,
      installed: false,
      installedAt: '',
      versions: [],
      quality: QUALITY
    });
    const memberRoot = await mount({ canManage: false });
    q<HTMLButtonElement>(memberRoot, '.ep-pkg[data-package-id="pkg-1"] .ep-pkg-name-btn').click();
    await flush();
    const dialog = q(memberRoot, '.epd-detail');
    expect(dialog.textContent).toContain('预览：尚未安装');
    expect(dialog.querySelector('.epd-versions')).toBeNull();
    expect(dialog.querySelector('.epd-rollback-btn')).toBeNull();
  });

  it('详情来源仓库不重复前缀；单版本快照给出「暂无可回滚」说明', async () => {
    mockHappyList();
    api.getExpertPackageDetail.mockResolvedValueOnce({
      ...DETAIL,
      sourceRepo: 'awslabs/hcls-agent-skills',
      sourceCommit: '336e2211',
      sourcePath: 'skills/',
      versions: [
        {
          version: '1.0.0', contentHash: 'h1', createdAt: '2026-12-28T09:00:00+08:00',
          createdBy: '管理员', current: true, localModified: false, findingCount: 0, note: ''
        }
      ],
      quality: QUALITY
    });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    const dialog = q(root, '.epd-detail');
    const repoLine = Array.from(dialog.querySelectorAll('.epd-line')).find((el) =>
      (el.textContent ?? '').includes('来源仓库：')
    );
    expect(repoLine?.textContent ?? '').toContain('来源仓库：awslabs/hcls-agent-skills');
    expect(repoLine?.textContent ?? '').not.toContain('来源仓库：仓库');
    expect(dialog.querySelector('.epd-ver-single')?.textContent ?? '').toContain('当前只有 1 个版本快照，暂无可回滚的历史版本');
  });

  it('已装包详情展示质量验收区与安装时间/版本快照', async () => {
    mockHappyList();
    api.getExpertPackageDetail.mockResolvedValueOnce({ ...DETAIL, quality: QUALITY, certification: 'official' });
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-detail').click();
    await flush();
    const dialog = q(root, '.epd-detail');
    expect(dialog.textContent).not.toContain('预览：尚未安装');
    expect(dialog.textContent).toContain('安装时间：');
    expect(dialog.querySelector('.epd-versions')).not.toBeNull();
    expect(q(dialog, '.epd-quality').textContent).toContain('10/10');
  });

  it('更新预览展示目标版本质量验收结果（targetQuality）', async () => {
    mockHappyList();
    api.previewExpertPackageUpdate.mockResolvedValueOnce(
      makePreview({ targetQuality: QUALITY, targetQualityCheckedAt: '2026-12-28' })
    );
    const root = await mount({ canManage: true });
    q<HTMLButtonElement>(root, '.ep-row[data-package-id="pkg-social"] .ep-check-update').click();
    await flush(3);
    const quality = q(root, '.epu-body .epd-quality');
    expect(quality.textContent).toContain('10/10');
    expect(quality.textContent).toContain('7/7');
    expect(quality.textContent).toContain('2026-12-28');
    expect(quality.textContent).toContain('v1.1.0');
    expect(quality.textContent).toContain('+4 个技能');
  });
});
