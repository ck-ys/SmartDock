// @vitest-environment jsdom
/**
 * 技能库「内置通用技能」分组组件行为（Q3-1 / Q8-1）：
 * 默认只渲染前 5 行 + 「查看其余 11 个 ›」，点击展开全部 16 行并变「收起」；
 * 非 general 组不受折叠影响，仍沿用同一行组件 / 开关 / 详情抽屉。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRoute: () => ({ query: {} }) };
});

import SettingsSkillList from './SettingsSkillList.vue';
import { buildSkillRows, type SkillAdminRowView, type SkillCatalogLike, type SkillListRow } from './capabilityList';

const generalCatalog: SkillCatalogLike[] = Array.from({ length: 16 }, (_, i) => ({
  id: `general-${i + 1}`,
  name: `通用技能${i + 1}`,
  desc: `通用说明${i + 1}`,
  minRole: 'member',
  available: true,
  disabledReason: '',
  moduleKey: 'core',
  generalBuiltin: true
}));
const installedCatalog: SkillCatalogLike[] = [
  ...Array.from({ length: 14 }, (_, i) => ({
    id: `builtin-${i + 1}`,
    name: `内置技能${i + 1}`,
    desc: `内置说明${i + 1}`,
    minRole: 'member',
    available: true,
    disabledReason: '',
    moduleKey: 'core'
  })),
  {
    id: 'online-1',
    name: '在线技能',
    desc: '在线说明',
    minRole: 'member',
    available: true,
    disabledReason: '',
    moduleKey: 'core'
  }
];
const adminRows: SkillAdminRowView[] = [...generalCatalog, ...installedCatalog].map((c) => ({
  skillId: c.id,
  displayName: c.name,
  description: c.desc,
  minRole: 'member',
  body: '正文',
  source: c.id === 'online-1' ? 'online-new' : 'builtin',
  builtinMinRole: 'member',
  useCount: 0,
  lastUsedAt: '',
  version: '1.0.0',
  ...(c.generalBuiltin ? { generalBuiltin: true } : {})
}));

function makeRows(): SkillListRow[] {
  return buildSkillRows({
    catalog: [...generalCatalog, ...installedCatalog],
    library: [],
    adminRows,
    adminLoaded: true,
    canManage: true,
    canEditSkills: true,
    canConfig: true
  });
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(rows: SkillListRow[]): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(SettingsSkillList, {
        rows,
        sources: [],
        policy: { allowSelfInstall: true, allowedSourceIds: [], disableExternalImport: false },
        canManage: true,
        canEditSkills: true
      })
  });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  vi.clearAllMocks();
});

describe('SettingsSkillList · 内置通用技能分组', () => {
  it('标题 + 计数 + 组说明；默认只渲染 5 行与「查看其余 11 个 ›」，展开到 16 行并变「收起」', async () => {
    const root = await mount(makeRows());
    const groups = Array.from(root.querySelectorAll<HTMLElement>('.cap-group'));
    expect(groups.map((g) => g.getAttribute('aria-label'))).toEqual(['内置通用技能', '已安装技能']);

    const general = groups[0];
    expect(general.querySelector('.cap-group-title')?.textContent).toContain('内置通用技能');
    expect(general.querySelector('.cap-group-count')?.textContent?.trim()).toBe('16 个');
    expect(general.textContent).toContain('来自 MIT 许可的开源技能，随应用版本升级；租户不能改正文，只能停用和调最低角色。');
    expect(general.textContent).toContain('只读 · 升级由应用版本带来，租户无需逐个安装');
    expect(general.querySelectorAll('.cap-row').length).toBe(5);

    const more = general.querySelector<HTMLButtonElement>('.cap-group-more');
    expect(more).not.toBeNull();
    expect(more?.tagName).toBe('BUTTON');
    expect(more?.getAttribute('type')).toBe('button');
    expect(more?.getAttribute('aria-expanded')).toBe('false');
    expect(more?.textContent).toContain('查看其余 11 个');

    // 仍是既有行组件 + 开关 + 操作位（不复制新行）
    expect(general.querySelectorAll('.cap-row .cap-hit').length).toBe(5);
    expect(general.querySelector('.cap-row .cap-name')?.textContent).toBe('通用技能1');
    // 工单 C §7：行内版本号（名字后小字），缺省不显示
    expect(general.querySelector('.cap-row .cap-ver')?.textContent).toBe('v1.0.0');
    expect(Array.from(general.querySelectorAll('.cap-row')).every((r) => r.querySelector('.cap-ver')?.textContent === 'v1.0.0')).toBe(true);

    more!.click();
    await flush();
    expect(general.querySelectorAll('.cap-row').length).toBe(16);
    expect(general.querySelector('.cap-group-more')?.textContent).toContain('收起');
    expect(general.querySelector('.cap-group-more')?.getAttribute('aria-expanded')).toBe('true');

    general.querySelector<HTMLButtonElement>('.cap-group-more')!.click();
    await flush();
    expect(general.querySelectorAll('.cap-row').length).toBe(5);
    expect(general.querySelector('.cap-group-more')?.textContent).toContain('查看其余 11 个');

    // 非 general 组不显示组说明与折叠，15 条全部渲染
    const installed = groups[1];
    expect(installed.textContent).not.toContain('来自 MIT 许可的开源技能');
    expect(installed.textContent).not.toContain('租户无需逐个安装');
    expect(installed.querySelector('.cap-group-more')).toBeNull();
    expect(installed.querySelectorAll('.cap-row').length).toBe(15);
  });

  it('工单 C §7：开关关掉的行名字旁出现「停用」小标签（读 installed/enabled 字段）', async () => {
    const library = [
      {
        skillId: 'general-1',
        name: '通用技能1',
        description: '通用说明1',
        sourceId: 'builtin',
        sourceName: '随版内置',
        version: '1.0.0',
        sha256: '',
        hasScripts: false,
        requiresMcp: false,
        needsApproval: false,
        installed: true,
        enabled: false,
        status: 'disabled'
      }
    ];
    const rows = buildSkillRows({
      catalog: [generalCatalog[0]],
      library,
      adminRows: [adminRows[0]],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    const root = await mount(rows);
    const row = root.querySelector('.cap-row') as HTMLElement;
    const stopTag = row.querySelector('.cap-tag.is-off');
    expect(stopTag?.textContent?.trim()).toBe('停用');
    expect(row.querySelector('.cap-ver')?.textContent).toBe('v1.0.0');
  });

  it('工单 C §7：管理行没有 version 时不显示版本小字', async () => {
    const rows = buildSkillRows({
      catalog: [generalCatalog[1]],
      library: [],
      adminRows: [{ ...adminRows[1], version: '' }],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    const root = await mount(rows);
    expect(root.querySelector('.cap-row .cap-ver')).toBeNull();
    expect(root.querySelector('.cap-row .cap-name')?.textContent).toBe('通用技能2');
  });
});
