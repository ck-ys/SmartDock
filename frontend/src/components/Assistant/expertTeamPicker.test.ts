/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';
import type { ExpertTeamVo } from '@/api/smartdock/assistant/expertTeam';

const { listExpertsMock, toggleExpertMock, listTeamsMock, pushMock, confirmMock } = vi.hoisted(() => ({
  listExpertsMock: vi.fn(),
  toggleExpertMock: vi.fn(),
  listTeamsMock: vi.fn(),
  pushMock: vi.fn(() => Promise.resolve()),
  confirmMock: vi.fn(() => Promise.resolve())
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return {
    ...actual,
    listExperts: (...args: unknown[]) => listExpertsMock(...args),
    toggleExpert: (...args: unknown[]) => toggleExpertMock(...args)
  };
});

vi.mock('@/api/smartdock/assistant/expertTeam', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expertTeam')>();
  return {
    ...actual,
    listExpertTeams: (...args: unknown[]) => listTeamsMock(...args)
  };
});

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: pushMock }) };
});

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessageBox: { ...actual.ElMessageBox, confirm: (...args: unknown[]) => (confirmMock as (...a: unknown[]) => Promise<unknown>)(...args) }
  };
});

import { useUserStore } from '@/store/modules/user';
import {
  expertInConversation,
  registerNewTaskRunner,
  resetExpertBridge,
  selectExpert,
  selectedExpert,
  selectTeam,
  selectedTeam,
  setExpertInConversation,
  setTeamInConversation,
  teamInConversation
} from '@/views/smartdock/agent/bridge';
import ExpertTeamPicker from './ExpertTeamPicker.vue';

/**
 * 拍板页 v2.1（Q1-1 + Q2-1 + Q3-1 + Q4-1 全部按推荐）统一选择器行为测试。
 * 真实挂载组件（jsdom），接口全部 mock。
 */

const EXPERTS: ExpertVo[] = [
  {
    id: 11, slug: 'contract', name: '合同审阅', color: '#e5484d', icon: null, category: '法务合规',
    tags: ['条款'], quickPrompts: [], description: '逐条审合同条款风险', publishStatus: 'shared',
    sourceKind: 'builtin', builtin: true, enabled: true, canEdit: false
  },
  {
    id: 12, slug: 'weekly', name: '周报助手', color: '#1f8a5b', icon: null, category: '办公效率',
    tags: ['周报'], quickPrompts: [], description: '把工作记录整理成周报', publishStatus: 'shared',
    sourceKind: 'builtin', builtin: true, enabled: true, canEdit: false
  },
  {
    id: 13, slug: 'off', name: '停用测试专家', color: '#999', icon: null, category: '测试',
    tags: [], quickPrompts: [], description: '已停用', publishStatus: 'disabled',
    sourceKind: 'manual', builtin: false, enabled: false, canEdit: true
  }
];

const TEAMS: ExpertTeamVo[] = [
  {
    id: '101', name: '经营分析团', leadExpertId: '12', lead: { expertId: '12', name: '周报助手', available: true },
    members: [{ expertId: '11', name: '合同审阅', available: true }],
    memberCount: 1, sort: 1, available: true, warnings: []
  } as unknown as ExpertTeamVo,
  {
    id: '102', name: '缺人团', leadExpertId: '99', lead: { expertId: '99', name: '不存在', available: false, unavailableReason: '已停用' },
    members: [], memberCount: 0, sort: 2, available: false, warnings: ['主理人已停用'],
    leadName: '不存在'
  } as unknown as ExpertTeamVo
];

let app: App | null = null;
let host: HTMLDivElement | null = null;
let unregisterNewTask: (() => void) | null = null;

async function flush() {
  for (let i = 0; i < 4; i++) {
    await nextTick();
    await Promise.resolve();
  }
}

function mountPicker(props: Record<string, unknown> = {}) {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render() {
      return h(ExpertTeamPicker, props);
    }
  });
  app.use(createPinia());
  app.mount(host);
}

function btn(): HTMLButtonElement {
  const b = host?.querySelector<HTMLButtonElement>('.etp-btn');
  if (!b) throw new Error('找不到统一触发按钮 .etp-btn');
  return b;
}

function pop(): HTMLElement | null {
  return document.body.querySelector<HTMLElement>('.etp-pop');
}

beforeEach(() => {
  setActivePinia(createPinia());
  resetExpertBridge();
  listExpertsMock.mockReset();
  toggleExpertMock.mockReset();
  listTeamsMock.mockReset();
  pushMock.mockClear();
  confirmMock.mockReset();
  confirmMock.mockImplementation(() => Promise.resolve());
  listExpertsMock.mockImplementation(() => Promise.resolve({ data: EXPERTS }));
  listTeamsMock.mockImplementation(() => Promise.resolve({ data: { items: TEAMS, total: TEAMS.length, canEdit: false } }));
  unregisterNewTask = registerNewTaskRunner(async () => true);
  document.body.innerHTML = '';
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  unregisterNewTask?.();
  unregisterNewTask = null;
  document.body.innerHTML = '';
});

describe('ExpertTeamPicker · Q1-1 统一透明幽灵钮与互斥选中', () => {
  it('未选时按钮写「专家」、带星图标与下拉箭头；没有专家/团外层分段', () => {
    mountPicker();
    const b = btn();
    expect(b.textContent?.trim()).toContain('专家');
    expect(b.textContent).not.toContain('专家团：');
    expect(b.querySelector('svg')).toBeTruthy();
    expect(host?.querySelector('.pick-seg')).toBeNull();
  });

  it('选专家：按钮只写名字（无「专家」前缀）、写 bridge 且清掉团；弹层可再次打开换团', async () => {
    selectTeam({ id: '101', name: '经营分析团', color: null } as never);
    mountPicker();
    expect(btn().textContent?.trim()).toContain('经营分析团');
    // 未锁定（未开跑），按钮仍在
    btn().click();
    await flush();
    // 弹层打开时默认切到当前选中的「专家团」页签或专家页签；这里直接找专家行
    const tabs = Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab'));
    expect(tabs.map((t) => t.textContent?.trim().replace(/\s+/g, ' '))).toEqual(expect.arrayContaining(['专家', '专家团 2']));
    tabs.find((t) => t.textContent?.includes('专家') && !t.textContent?.includes('专家团'))!.click();
    await flush();
    const rows = Array.from(pop()!.querySelectorAll<HTMLElement>('.etp-row'));
    const target = rows.find((r) => r.textContent?.includes('周报助手'))!;
    target.click();
    await flush();
    expect(String(selectedExpert.value?.id)).toBe('12');
    expect(selectedTeam.value).toBeNull();
    expect(pop()).toBeNull(); // 选完自动收起
    expect(btn().textContent?.trim()).toBe('周报助手');
    expect(btn().textContent).not.toContain('专家：');
  });

  it('点「通用助手」清除专家选择回到默认；选团互斥清掉专家', async () => {
    selectExpert({ id: 12, name: '周报助手', color: null } as never);
    mountPicker();
    btn().click();
    await flush();
    const tabs = Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab'));
    tabs[0].click();
    await flush();
    const general = Array.from(pop()!.querySelectorAll<HTMLElement>('.etp-row')).find((r) => r.textContent?.includes('通用助手'))!;
    expect(general).toBeTruthy();
    general.click();
    await flush();
    expect(selectedExpert.value).toBeNull();
    expect(btn().textContent?.trim()).toBe('专家');

    btn().click();
    await flush();
    Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab')).find((t) => t.textContent?.includes('专家团'))!.click();
    await flush();
    const teamRow = Array.from(pop()!.querySelectorAll<HTMLElement>('.etp-row')).find((r) => r.textContent?.includes('经营分析团'))!;
    teamRow.click();
    await flush();
    expect(String(selectedTeam.value?.id)).toBe('101');
    expect(selectedExpert.value).toBeNull();
    expect(btn().textContent?.trim()).toBe('经营分析团');
  });
});

describe('ExpertTeamPicker · Q2-1 纯文字双行列表与权限统一（专家行保留 20px 圆形 logo）', () => {
  it('专家行左侧显示专家 logo（ExpertAvatar 圆形图标/首字），无「已选」文字徽标，保留 13px 名字 + 12px 说明 + 勾选图标', async () => {
    selectExpert({ id: 12, name: '周报助手', color: null } as never);
    mountPicker();
    btn().click();
    await flush();
    const p = pop()!;
    expect(p.textContent).not.toContain('已选');
    const onRow = p.querySelector<HTMLElement>('.etp-row.on')!;
    expect(onRow.textContent).toContain('周报助手');
    expect(onRow.querySelector('.etp-name')).toBeTruthy();
    expect(onRow.querySelector('.etp-desc')?.textContent).toContain('把工作记录整理成周报');
    expect(onRow.querySelector('.etp-check')).toBeTruthy();
    // 2026-12-25 用户反馈：点击专家弹层里要看到专家 logo（20px 圆形 ExpertAvatar，含 icon / 首字）
    const av = onRow.querySelector<HTMLElement>('.etp-av');
    expect(av, '专家行应有 .etp-av 头像').toBeTruthy();
    expect(av!.getAttribute('style')).toContain('20px');
    // 「通用助手」行也要有同尺寸的占位小圆标，保证左侧文字对齐
    const general = Array.from(p.querySelectorAll<HTMLElement>('.etp-row')).find((r) => r.textContent?.includes('通用助手'))!;
    expect(general.querySelector('.etp-av')).toBeTruthy();
  });

  it('切到专家团页签时团行不画专家头像（团行保持纯文字双行）', async () => {
    mountPicker();
    btn().click();
    await flush();
    Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab')).find((t) => t.textContent?.includes('专家团'))!.click();
    await flush();
    expect(pop()!.querySelector('.etp-av')).toBeNull();
  });

  it('团页签副行用现有「主理人 X · N 位成员」口径，不可用团置灰不可选并显示原因', async () => {
    mountPicker();
    btn().click();
    await flush();
    Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab')).find((t) => t.textContent?.includes('专家团'))!.click();
    await flush();
    const rows = Array.from(pop()!.querySelectorAll<HTMLElement>('.etp-row'));
    const ok = rows.find((r) => r.textContent?.includes('经营分析团'))!;
    expect(ok.querySelector('.etp-desc')?.textContent).toContain('主理人');
    const off = rows.find((r) => r.textContent?.includes('缺人团'))!;
    expect(off.classList.contains('off')).toBe(true);
    off.click();
    await flush();
    expect(selectedTeam.value).toBeNull();
    expect(pop()).not.toBeNull(); // 不可选行点击不收弹层
  });

  it('普通成员（无 subagent:edit 权限）在专家页签与团页签都不见「管理」，且看不到停用专家', async () => {
    mountPicker();
    useUserStore().permissions = [];
    btn().click();
    await flush();
    expect(pop()!.querySelector('.etp-manage')).toBeNull();
    expect(pop()!.textContent).not.toContain('停用测试专家');
    Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab')).find((t) => t.textContent?.includes('专家团'))!.click();
    await flush();
    expect(pop()!.querySelector('.etp-manage')).toBeNull();
  });

  it('有权限用户点专家页签「管理」跳专家管理；点团页签「管理」跳团管理 tab', async () => {
    mountPicker();
    useUserStore().permissions = ['smartdock:assistant:subagent:edit'];
    btn().click();
    await flush();
    (pop()!.querySelector('.etp-manage') as HTMLButtonElement).click();
    await flush();
    expect(pushMock).toHaveBeenLastCalledWith('/agent/experts');
    expect(pop()).toBeNull();

    btn().click();
    await flush();
    Array.from(pop()!.querySelectorAll<HTMLButtonElement>('.etp-tab')).find((t) => t.textContent?.includes('专家团'))!.click();
    await flush();
    (pop()!.querySelector('.etp-manage') as HTMLButtonElement).click();
    await flush();
    expect(pushMock).toHaveBeenLastCalledWith('/agent/experts?tab=teams');
  });

  it('超管可见停用专家并带「启用并选择」，点击先调 toggleExpert 再选中', async () => {
    toggleExpertMock.mockImplementation(() => Promise.resolve({ id: 13, enabled: true, publishStatus: 'shared' }));
    mountPicker();
    useUserStore().permissions = ['*:*:*'];
    btn().click();
    await flush();
    const offRow = Array.from(pop()!.querySelectorAll<HTMLElement>('.etp-row')).find((r) => r.textContent?.includes('停用测试专家'))!;
    expect(offRow.textContent).toContain('启用并选择');
    offRow.click();
    await flush();
    expect(toggleExpertMock).toHaveBeenCalledWith(13, true);
    expect(String(selectedExpert.value?.id)).toBe('13');
  });
});

describe('ExpertTeamPicker · Q3-1 锁定后按钮收起 + 历史会话防误选', () => {
  it('会话已绑定专家（expertInConversation=true）时按钮隐藏（由会话标题栏标签接管）', async () => {
    selectExpert({ id: 12, name: '周报助手', color: null } as never);
    setExpertInConversation(true);
    mountPicker();
    await flush();
    expect(host!.querySelector('.etp-btn')).toBeNull();
  });

  it('会话已绑定专家团（teamInConversation=true 且 selectedTeam）时按钮隐藏', async () => {
    selectTeam({ id: '101', name: '经营分析团', color: null } as never);
    setTeamInConversation(true);
    mountPicker();
    await flush();
    expect(host!.querySelector('.etp-btn')).toBeNull();
  });

  it('显式传入 draftMode=false 时按钮也隐藏（兼容已有轮次但标志尚未落位）', async () => {
    mountPicker({ draftMode: false });
    await flush();
    expect(host!.querySelector('.etp-btn')).toBeNull();
  });

  it('新任务草稿已选团但未开跑：按钮显示且团队标记不锁死', async () => {
    selectTeam({ id: '101', name: '经营分析团', color: null } as never);
    mountPicker({ draftMode: true });
    await flush();
    expect(btn().textContent?.trim()).toBe('经营分析团');
  });

  it('键盘 Esc 关闭并回焦按钮；搜索过滤无匹配时显示空态；加载失败可点重试', async () => {
    listExpertsMock.mockRejectedValueOnce(new Error('network'));
    mountPicker();
    btn().click();
    await flush();
    const retry = pop()!.querySelector<HTMLButtonElement>('.etp-retry');
    expect(retry).toBeTruthy();
    retry!.click();
    await flush();
    const input = pop()!.querySelector<HTMLInputElement>('.etp-search-input')!;
    input.value = '完全不存在的名字xyz';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(pop()!.textContent).toContain('没有匹配');
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await flush();
    expect(pop()).toBeNull();
    expect(document.activeElement).toBe(btn());
  });
});
