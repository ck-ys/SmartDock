// @vitest-environment jsdom
/**
 * Q5-1 技能成员详情行为（SettingsSkillList.vue）：
 * - 暂不可用原因只在顶部出现一次，旧的两处重复（状态标签 + 可用性行）不再出现；
 * - 详情行是 用途 / 开放对象 / 技能标识 / 来源，开放对象按角色写「成员」等短标签；
 * - 技能正文默认折叠在「查看技能正文」原生按钮里，键盘可用（button + aria-expanded），
 *   展开后保留整段正文，再点收起。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRoute: () => ({ query: {} }) };
});

vi.mock('@/api/smartdock/assistant', () => ({
  getAssistantSkillDetailView: vi.fn(async (id: string) => ({
    code: 200,
    data:
      id === 'xlsx'
        ? {
            id: 'xlsx',
            name: '表格（Excel）',
            desc: 'Create and edit spreadsheets',
            summary: '读写表格（.xlsx、.csv），公式重算、图表与数据整理',
            minRole: 'member',
            available: false,
            disabledReason: '需要运行环境（管理员开启运行环境并检测通过后才可用）',
            moduleKey: '',
            body: '# XLSX creation, editing, and analysis\n\n完整正文段落-唯一标记'
          }
        : {
            id: 'weekly-report',
            name: '写周报',
            desc: '按三步问法帮用户成稿（进展/问题/下周计划）',
            summary: '按三步问法帮用户成稿',
            minRole: 'publisher',
            available: true,
            disabledReason: '',
            moduleKey: 'core',
            body: '周报正文-完整保留'
          }
  })),
  saveAssistantSkillAdmin: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/skillLibrary', () => ({
  importAssistantSkillLibrary: vi.fn(),
  toggleAssistantSkillLibrary: vi.fn()
}));

import SettingsSkillList from './SettingsSkillList.vue';
import { buildSkillRows, type SkillCatalogLike, type SkillListRow } from './capabilityList';

const xlsx: SkillCatalogLike = {
  id: 'xlsx',
  name: '表格（Excel）',
  desc: 'Create and edit spreadsheets',
  summary: '读写表格（.xlsx、.csv），公式重算、图表与数据整理',
  minRole: 'member',
  available: false,
  disabledReason: '需要运行环境（管理员开启运行环境并检测通过后才可用）',
  moduleKey: ''
};
const weekly: SkillCatalogLike = {
  id: 'weekly-report',
  name: '写周报',
  desc: '按三步问法帮用户成稿（进展/问题/下周计划）',
  summary: '按三步问法帮用户成稿',
  minRole: 'publisher',
  available: true,
  disabledReason: '',
  moduleKey: 'core'
};

function makeRows(catalog: SkillCatalogLike[]): SkillListRow[] {
  return buildSkillRows({
    catalog,
    library: [],
    adminRows: [],
    adminLoaded: false,
    canManage: false,
    canEditSkills: false,
    canConfig: false
  });
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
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
        canManage: false,
        canEditSkills: false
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

describe('SettingsSkillList · Q5-1 成员详情', () => {
  it('暂不可用技能：原因顶部只出现一次，用途 / 开放对象 成员 / 标识 / 来源，正文默认折叠可展开', async () => {
    const root = await mount(makeRows([xlsx]));
    const hit = root.querySelector<HTMLButtonElement>('.cap-row .cap-hit');
    expect(hit).not.toBeNull();
    hit!.click();
    await flush(20);

    const reason = document.body.querySelector<HTMLElement>('.cap-detail-reason');
    expect(reason).not.toBeNull();
    expect(reason!.textContent).toContain('暂不可用');
    expect(reason!.textContent).toContain('需要运行环境（管理员开启运行环境并检测通过后才可用）');
    expect(document.body.querySelectorAll('.cap-detail-reason').length).toBe(1);

    // 详情正文里「暂不可用」只在顶部横幅出现一次（不再有顶部状态标签 + 中间可用性行两处重复）
    const detailScope = reason!.parentElement!;
    expect((detailScope.textContent!.match(/暂不可用/g) ?? []).length).toBe(1);
    expect(detailScope.textContent).not.toContain('谁能用');
    expect(detailScope.textContent).not.toContain('可用性');
    expect(detailScope.textContent).not.toContain('成员可用');

    const pairs = Array.from(detailScope.querySelectorAll('.cap-dl > div')).map((div) => [
      div.querySelector('dt')?.textContent?.trim(),
      div.querySelector('dd')?.textContent?.trim()
    ]);
    expect(pairs).toEqual([
      ['用途', '读写表格（.xlsx、.csv），公式重算、图表与数据整理'],
      ['开放对象', '成员'],
      ['技能标识', 'xlsx'],
      ['来源', '目录技能']
    ]);

    const toggle = detailScope.querySelector<HTMLButtonElement>('.cap-detail-toggle');
    expect(toggle).not.toBeNull();
    expect(toggle!.tagName).toBe('BUTTON');
    expect(toggle!.getAttribute('type')).toBe('button');
    expect(toggle!.getAttribute('aria-expanded')).toBe('false');
    expect(toggle!.textContent).toContain('查看技能正文');
    expect(toggle!.getAttribute('aria-controls')).toBe('cap-skill-detail-body');

    const body = detailScope.querySelector<HTMLElement>('#cap-skill-detail-body');
    expect(body).not.toBeNull();
    expect(body!.style.display).toBe('none');

    toggle!.click();
    await flush();
    expect(toggle!.getAttribute('aria-expanded')).toBe('true');
    expect(toggle!.textContent).toContain('收起技能正文');
    expect(body!.style.display).not.toBe('none');
    expect(body!.textContent).toContain('完整正文段落-唯一标记');

    toggle!.click();
    await flush();
    expect(toggle!.getAttribute('aria-expanded')).toBe('false');
    expect(toggle!.textContent).toContain('查看技能正文');
    expect(body!.style.display).toBe('none');
  });

  it('可用技能：不弹原因横幅，仍显示状态与用途，开放对象按角色写「发布人」，正文可展开', async () => {
    const root = await mount(makeRows([weekly]));
    root.querySelector<HTMLButtonElement>('.cap-row .cap-hit')!.click();
    await flush(20);

    expect(document.body.querySelector('.cap-detail-reason')).toBeNull();
    const drawer = document.body.querySelector('.cap-drawer') ?? document.body;
    const text = drawer.textContent ?? '';
    expect(text).toContain('已启用');
    expect(text).toContain('用途');
    expect(text).toContain('按三步问法帮用户成稿');
    const pairs = Array.from(drawer.querySelectorAll('.cap-dl > div')).map((div) => [
      div.querySelector('dt')?.textContent?.trim(),
      div.querySelector('dd')?.textContent?.trim()
    ]);
    expect(pairs).toEqual([
      ['用途', '按三步问法帮用户成稿'],
      ['开放对象', '发布人'],
      ['技能标识', 'weekly-report'],
      ['来源', '目录技能']
    ]);
    const toggle = document.body.querySelector<HTMLButtonElement>('.cap-detail-toggle');
    expect(toggle!.getAttribute('aria-expanded')).toBe('false');
    toggle!.click();
    await flush();
    expect(document.body.querySelector('#cap-skill-detail-body')?.textContent).toContain('周报正文-完整保留');
  });
});
