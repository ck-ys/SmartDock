/**
 * @vitest-environment jsdom
 *
 * 专家团（第三期 W4）输入区选择器 TeamPicker：
 * - 触发钮 / 只读徽标（locked）/ 弹层 role=dialog；
 * - 顶部分段「专家 | 专家团 N」+ 管理入口；搜索；常用 / 其他团队分组；
 * - 行信息（团名 + 主理人 + 成员数 + 成员名）、已选标签 + 对勾、不可用置灰 + 暂不可用 + 原因；
 * - 0 结果 / 无团 / 加载失败重试；底部统计与口径说明；pick / switch-expert 事件。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type { ExpertTeamVo } from '@/api/smartdock/assistant/expertTeam';
import type { TeamPick } from '@/views/smartdock/agent/bridge';

const { listTeamsMock, pushMock } = vi.hoisted(() => ({
  listTeamsMock: vi.fn(),
  pushMock: vi.fn(() => Promise.resolve())
}));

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

import TeamPicker from './TeamPicker.vue';
import { resetTeamInfoCache } from './teamView';

function team(over: Partial<ExpertTeamVo> & { id: string; name: string }): ExpertTeamVo {
  const members = over.members ?? [
    { expertId: 'e-m1', name: '法务甲', color: '#111111', icon: null, available: true },
    { expertId: 'e-m2', name: '法务乙', color: '#222222', icon: null, available: true }
  ];
  return {
    leadExpertId: 'e-lead',
    lead: { expertId: 'e-lead', name: '法务主理', color: '#333333', icon: null, available: true },
    members,
    memberCount: members.length,
    sort: 1,
    available: true,
    warnings: [],
    ...over
  } as ExpertTeamVo;
}

const T1 = team({ id: 't1', name: '合同审查团', sort: 1 });
const T2 = team({
  id: 't2',
  name: '投标助力团',
  sort: 2,
  members: [{ expertId: 'e-m3', name: '投标甲', color: null, icon: null, available: true }]
});
const T3 = team({
  id: 't3',
  name: '停用团',
  sort: 3,
  available: false,
  warnings: ['主理人「旧专家」已停用'],
  lead: { expertId: 'e-old', name: '旧专家', color: null, icon: null, available: false, unavailableReason: '已停用' }
});
const T4 = team({
  id: 't4',
  name: '财务复核团',
  sort: 4,
  members: [{ expertId: 'e-m4', name: '财务甲', color: null, icon: null, available: true }]
});
const TEAMS = [T1, T2, T3, T4];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function listRes(items: ExpertTeamVo[], total = items.length) {
  return { data: { items, total, canEdit: true } };
}

function mount(props: Record<string, unknown> = {}, emitted: Record<string, unknown[]> = {}): HTMLElement {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TeamPicker, {
        ...props,
        'onSwitch-expert': () => emitted['switch-expert'].push(true),
        onPick: (t: ExpertTeamVo) => emitted.pick.push(t)
      })
  });
  app.mount(host);
  return host;
}

function trigger(root: HTMLElement): HTMLButtonElement {
  return root.querySelector<HTMLButtonElement>('.team-pick-btn') as HTMLButtonElement;
}

async function open(root: HTMLElement): Promise<void> {
  trigger(root).click();
  await flush();
}

function rows(root: HTMLElement): HTMLButtonElement[] {
  return Array.from(root.querySelectorAll<HTMLButtonElement>('.team-row'));
}

beforeEach(() => {
  listTeamsMock.mockReset();
  pushMock.mockClear();
  resetTeamInfoCache();
  listTeamsMock.mockResolvedValue(listRes(TEAMS));
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('TeamPicker：弹层结构与分组', () => {
  it('点触发钮打开 role=dialog：分段 专家 / 专家团 N、管理入口、搜索、常用 / 其他团队、底部说明', async () => {
    const root = mount();
    await flush();
    const btn = trigger(root);
    expect(btn.getAttribute('aria-label')).toBe('选择专家团');
    expect(btn.textContent).toContain('专家团');
    await open(root);

    const pop = root.querySelector('.team-pop')!;
    expect(pop).not.toBeNull();
    expect(pop.getAttribute('role')).toBe('dialog');
    expect(pop.getAttribute('aria-label')).toBe('选择专家团');

    const segTexts = Array.from(pop.querySelectorAll('.team-seg-btn')).map((b) => b.textContent?.replace(/\s+/g, ' ').trim());
    expect(segTexts[0]).toBe('专家');
    expect(segTexts[1]).toContain('专家团');
    expect(pop.querySelector('.team-seg-n')?.textContent).toBe('4');

    const manage = pop.querySelector<HTMLButtonElement>('.team-manage')!;
    expect(manage.textContent).toContain('管理专家团');
    manage.click();
    await flush();
    expect(pushMock).toHaveBeenCalledWith('/agent/experts?tab=teams');
    expect(root.querySelector('.team-pop')).toBeNull();
  });

  it('分组：常用 = 排序前 2；其他团队 = 其余（含不可用团）；行文案含主理人与成员数、成员名', async () => {
    const root = mount();
    await flush();
    await open(root);
    const grpNames = Array.from(root.querySelectorAll('.team-grp-name')).map((e) => e.textContent?.trim());
    expect(grpNames).toEqual(['常用', '其他团队']);
    const list = rows(root);
    expect(list.map((r) => r.dataset.teamId)).toEqual(['t1', 't2', 't3', 't4']);
    expect(list[0].querySelector('.team-row-sub')?.textContent).toBe('主理人 法务主理 · 2 位成员');
    expect(list[1].querySelector('.team-row-sub')?.textContent).toBe('主理人 法务主理 · 1 位成员');
    expect(list[0].textContent).toContain('合同审查团');
    expect(root.querySelector('.team-foot')?.textContent).toBe(
      '共 4 个专家团；选中后在新任务里使用，主理人先出派工计划，你确认后才开始。'
    );
  });

  it('搜索「搜索专家团」按团名/成员过滤；0 结果显示「没有匹配的专家团」', async () => {
    const root = mount();
    await flush();
    await open(root);
    const input = root.querySelector<HTMLInputElement>('.team-search-input')!;
    expect(input.getAttribute('placeholder')).toBe('搜索专家团');
    expect(input.getAttribute('aria-label')).toBe('搜索专家团');

    input.value = '投标';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(rows(root).map((r) => r.dataset.teamId)).toEqual(['t2']);

    input.value = '不存在的团';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(rows(root)).toHaveLength(0);
    expect(root.querySelector('.team-empty')?.textContent?.trim()).toBe('没有匹配的专家团');

    input.value = '';
    input.dispatchEvent(new Event('input'));
    await flush();
    expect(rows(root)).toHaveLength(4);
  });

  it('不可用团置灰 + 暂不可用 + 原因，disabled 不可选；点可用行 emit pick 并关闭弹层', async () => {
    const emitted: Record<string, unknown[]> = { pick: [], 'switch-expert': [] };
    const root = mount({}, emitted);
    await flush();
    await open(root);

    const off = root.querySelector<HTMLButtonElement>('.team-row[data-team-id="t3"]')!;
    expect(off.disabled).toBe(true);
    expect(off.getAttribute('aria-disabled')).toBe('true');
    expect(off.classList.contains('off')).toBe(true);
    expect(off.querySelector('.team-off-tag')?.textContent).toBe('暂不可用');
    expect(off.querySelector('.team-row-reason')?.textContent).toBe('主理人「旧专家」已停用');
    off.click();
    await flush();
    expect(emitted.pick).toEqual([]);

    const on = root.querySelector<HTMLButtonElement>('.team-row[data-team-id="t1"]')!;
    expect(on.disabled).toBe(false);
    on.click();
    await flush();
    expect(emitted.pick).toEqual([T1]);
    expect(root.querySelector('.team-pop')).toBeNull();
  });

  it('已选团：触发钮显示「专家团：<名>」；行内「已选」标签 + 对勾 + aria-selected', async () => {
    const selected: TeamPick = { id: 't1', name: '合同审查团', color: null };
    const root = mount({ selected });
    await flush();
    expect(trigger(root).textContent?.replace(/\s+/g, ' ').trim()).toBe('专家团：合同审查团');
    await open(root);
    const row = root.querySelector<HTMLButtonElement>('.team-row[data-team-id="t1"]')!;
    expect(row.classList.contains('on')).toBe(true);
    expect(row.getAttribute('aria-selected')).toBe('true');
    expect(row.querySelector('.team-sel-tag')?.textContent).toBe('已选');
    expect(row.querySelector('.team-check')).not.toBeNull();
    expect(root.querySelector('.team-row[data-team-id="t2"] .team-check')).toBeNull();
  });

  it('locked=true：只渲染只读徽标「专家团：<名>」，没有按钮也不能打开面板', async () => {
    const selected: TeamPick = { id: 't1', name: '合同审查团', color: null };
    const root = mount({ selected, locked: true });
    await flush();
    expect(root.querySelector('.team-pick-btn')).toBeNull();
    const badge = root.querySelector('.team-badge')!;
    expect(badge.getAttribute('role')).toBe('status');
    expect(badge.textContent?.replace(/\s+/g, ' ').trim()).toBe('专家团：合同审查团');
    expect(root.querySelector('.team-pop')).toBeNull();
  });

  it('面板分段点「专家」emit switch-expert 并关闭', async () => {
    const emitted: Record<string, unknown[]> = { pick: [], 'switch-expert': [] };
    const root = mount({}, emitted);
    await flush();
    await open(root);
    root.querySelector<HTMLButtonElement>('.team-seg-btn')!.click();
    await flush();
    expect(emitted['switch-expert']).toEqual([true]);
    expect(root.querySelector('.team-pop')).toBeNull();
  });
});

describe('TeamPicker：空态与失败重试', () => {
  it('没有团：显示「还没有可用的专家团，请联系管理员在专家页创建」，不画行与分组', async () => {
    listTeamsMock.mockResolvedValue(listRes([], 0));
    const root = mount();
    await flush();
    await open(root);
    expect(root.querySelector('.team-empty')?.textContent?.trim()).toBe('还没有可用的专家团，请联系管理员在专家页创建');
    expect(root.querySelectorAll('.team-row')).toHaveLength(0);
    expect(root.querySelector('.team-grp')).toBeNull();
    expect(root.querySelector('.team-foot')?.textContent).toContain('共 0 个专家团');
  });

  it('加载失败：显示可重试文案，点击后重新拉取并显示列表', async () => {
    listTeamsMock.mockReset();
    listTeamsMock.mockRejectedValueOnce(new Error('网关超时')).mockResolvedValueOnce(listRes(TEAMS));
    const root = mount();
    await flush();
    await open(root);
    const retry = root.querySelector<HTMLButtonElement>('.team-retry')!;
    expect(retry).not.toBeNull();
    expect(retry.textContent?.trim()).toBe('专家团加载失败，点此重试');
    expect(root.querySelector('.team-row')).toBeNull();
    retry.click();
    await flush();
    expect(listTeamsMock).toHaveBeenCalledTimes(2);
    expect(rows(root)).toHaveLength(4);
  });
});
