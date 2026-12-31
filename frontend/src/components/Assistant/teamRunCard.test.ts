/**
 * @vitest-environment jsdom
 *
 * 专家团（第三期 W4）会话流卡片与纯函数口径：
 * - teamView 纯函数：行副标题 / 不可用原因 / 排队说明（仅 >3 成员且有 waiting）/ 缺口横幅 /
 *   耗时 / token 格式 / 用量行（null → 「—」）；
 * - TeamUsageCard：主理人 + 成员 + 合计，口径脚注，无估算/免费字样；
 * - TeamRunCard：成员行（任务 + 「<名> · 按自己的专家配置执行」+ 耗时 + 状态文案）、点行 emit open-subagent、
 *   排队说明、缺口横幅、停止按钮 → stopExpertTeamRun；
 * - TeamPlanCard：标题 / 状态灯 /「v<version> · 已锁定」/ 两行说明 + 计费行；
 *   取消 / 改计划（不发任何 API）/ 按计划开始（唯一确认入口）；
 * - TeamMemberDrawer：390 全屏抽屉（返回 + 成员名/状态 + SubagentChildView + 返回会话看汇总）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import type {
  ExpertTeamRunMemberVo,
  ExpertTeamRunPlanStepVo,
  ExpertTeamRunVo,
  ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import type { RunVo } from './subagent/subagentTypes';

const { stopMock, confirmMock, cancelMock, errorMsgMock, listRunsMock } = vi.hoisted(() => ({
  stopMock: vi.fn(),
  confirmMock: vi.fn(),
  cancelMock: vi.fn(),
  errorMsgMock: vi.fn(),
  listRunsMock: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expertTeam', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expertTeam')>();
  return {
    ...actual,
    stopExpertTeamRun: (...args: unknown[]) => stopMock(...args),
    confirmExpertTeamRun: (...args: unknown[]) => confirmMock(...args),
    cancelExpertTeamRun: (...args: unknown[]) => cancelMock(...args),
    listExpertTeamRunsByThread: (...args: unknown[]) => listRunsMock(...args)
  };
});

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: {
      ...(typeof actual.ElMessage === 'function' ? actual.ElMessage : {}),
      error: (...args: unknown[]) => errorMsgMock(...args),
      success: vi.fn(),
      warning: vi.fn(),
      info: vi.fn()
    }
  };
});

import {
  memberStatusText,
  summarizeUsage
} from '@/api/smartdock/assistant/expertTeam';
import {
  formatTeamElapsed,
  formatTeamTokens,
  queueHintText,
  teamGapView,
  teamRowMeta,
  teamUnavailableReason,
  teamUsageRows,
  resetTeamInfoCache
} from './teamView';
import { resetTeamRunsState, teamRunsState, useTeamPolling } from './useTeamPolling';
import { subagentStore } from './subagent/subagentStore';
import TeamUsageCard from './TeamUsageCard.vue';
import TeamRunCard from './TeamRunCard.vue';
import TeamPlanCard from './TeamPlanCard.vue';
import TeamMemberDrawer from './TeamMemberDrawer.vue';
import SubagentDirectoryPane from './subagent/SubagentDirectoryPane.vue';
import { siderTabs } from './subagent/siderTabs';

function member(over: Partial<ExpertTeamRunMemberVo> = {}): ExpertTeamRunMemberVo {
  return {
    runId: 'r1',
    expertId: 'e1',
    name: '成员甲',
    color: '#111111',
    icon: null,
    task: '核对条款',
    status: 'completed',
    resultSummary: null,
    errorMessage: null,
    elapsedMs: 5000,
    usage: { totalTokens: 800 },
    ...over
  };
}

function run(over: Partial<ExpertTeamRunVo> = {}): ExpertTeamRunVo {
  return {
    id: 'run1',
    teamId: 't1',
    teamName: '合同审查团',
    userId: 'u1',
    threadId: 'th1',
    parentRunId: null,
    question: '检查合同',
    status: 'running',
    cancelReason: null,
    plan: { members: [] },
    members: [],
    leadTokens: 1200,
    summaryMessageId: null,
    summaryError: null,
    createdAt: null,
    confirmedAt: null,
    startedAt: null,
    endedAt: null,
    canConfirm: true,
    canCancel: true,
    canStop: true,
    ...over
  };
}

function planStep(over: Partial<ExpertTeamRunPlanStepVo> = {}): ExpertTeamRunPlanStepVo {
  return { expertId: 'e1', name: '成员甲', color: '#111111', icon: null, task: '核对条款', version: 2, ...over };
}

function team(over: Partial<ExpertTeamVo> & { id: string; name: string }): ExpertTeamVo {
  return {
    leadExpertId: 'e-lead',
    lead: { expertId: 'e-lead', name: '法务主理', color: '#333333', icon: null, available: true },
    members: [{ expertId: 'e-m1', name: '法务甲', color: null, icon: null, available: true }],
    memberCount: 1,
    sort: 1,
    available: true,
    warnings: [],
    ...over
  } as ExpertTeamVo;
}

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

let app: App | null = null;
let host: HTMLElement | null = null;

function mount(
  comp: unknown,
  props: Record<string, unknown>,
  emitted: Record<string, unknown[]> = {}
): HTMLElement {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(comp as never, {
        ...props,
        onOpenSubagent: (id: string) => emitted['open-subagent'].push(id),
        onPlanStatus: (status: string, r: ExpertTeamRunVo | null) => emitted['plan-status'].push([status, r]),
        onAdjust: (id: string) => emitted.adjust.push(id),
        onClose: () => emitted.close.push(true)
      })
  });
  app.mount(host);
  return host;
}

function unmount(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
}

beforeEach(() => {
  stopMock.mockReset();
  confirmMock.mockReset();
  cancelMock.mockReset();
  errorMsgMock.mockReset();
  listRunsMock.mockReset();
  resetTeamInfoCache();
  resetTeamRunsState();
  subagentStore.reset();
  siderTabs.setTeamFilter(null);
});

afterEach(() => {
  unmount();
});

/* ===== 纯函数 ===== */

describe('teamView 纯函数：行信息 / 不可用原因 / 排队 / 缺口 / 时间与 token', () => {
  it('行副标题：主理人 <名> · N 位成员（成员名只参与搜索，不额外展示）；不可用原因优先后端 warnings', () => {
    expect(teamRowMeta(team({ id: 't1', name: '团一', memberCount: 2 }))).toBe(
      '主理人 法务主理 · 2 位成员'
    );
    expect(teamRowMeta(team({ id: 't2', name: '团二', members: [], memberCount: 0 }))).toBe(
      '主理人 法务主理 · 0 位成员'
    );
    expect(teamUnavailableReason(team({ id: 't3', name: '可用团' }))).toBe('');
    expect(
      teamUnavailableReason(
        team({ id: 't4', name: '停用团', available: false, warnings: ['主理人「旧专家」已停用'] })
      )
    ).toBe('主理人「旧专家」已停用');
    expect(
      teamUnavailableReason(
        team({
          id: 't5',
          name: '停用团2',
          available: false,
          warnings: [],
          lead: {
            expertId: 'e-lead',
            name: '旧主理',
            available: false,
            unavailableReason: '已停用'
          }
        })
      )
    ).toBe('主理人「旧主理」已停用，请联系管理员');
  });

  it('queueHintText：仅成员数 > 3 且有 waiting 成员时显示；N 为首位 waiting 成员的 1-based 序号', () => {
    const four = { members: [member({ status: 'running' }), member({ status: 'waiting' }), member({ status: 'waiting' }), member({ status: 'completed' })] };
    expect(queueHintText(four)).toBe('第 2 位不会创建第 2 个运行槽，等空位后自动开始');
    expect(queueHintText({ members: [member({ status: 'running' }), member({ status: 'waiting' }), member({ status: 'waiting' })] })).toBe('');
    expect(queueHintText({ members: [member({ status: 'completed' }), member({ status: 'completed' }), member({ status: 'completed' }), member({ status: 'completed' })] })).toBe('');
    expect(queueHintText(null)).toBe('');
  });

  it('teamGapView：partial = 已汇总 X 位（Y 位未完成）+ 逐条点名；failed = 本次没有可用结果 + 原因 + 不编造', () => {
    const partial = teamGapView(
      run({
        status: 'partial',
        members: [
          member({ runId: 'r1', name: '成员甲', status: 'completed' }),
          member({ runId: 'r2', name: '成员乙', status: 'failed', errorMessage: '模型超时' })
        ]
      })
    );
    expect(partial.kind).toBe('partial');
    expect(partial.title).toBe('已汇总 1 位（1 位未完成）');
    expect(partial.items).toEqual([
      '成员「成员乙」未完成：模型超时；不自动重试、不自动加成员，可重新提问'
    ]);

    const failed = teamGapView(
      run({
        status: 'failed',
        members: [
          member({ runId: 'r1', name: '成员甲', status: 'failed', errorMessage: '' }),
          member({ runId: 'r2', name: '成员乙', status: 'lost', errorMessage: null })
        ]
      })
    );
    expect(failed.kind).toBe('failed');
    expect(failed.title).toBe('本次没有可用结果');
    expect(failed.items).toEqual([
      '成员「成员甲」未完成：执行失败',
      '成员「成员乙」未完成：超时未返回'
    ]);
    expect(failed.note).toBe('不自动重试、不自动加成员，可重新提问；没有返回的结果不会编造');

    expect(teamGapView(run({ status: 'completed', members: [member()] })).kind).toBe('none');
    expect(teamGapView(run({ status: 'cancelled', members: [member()] })).kind).toBe('none');
  });

  it('耗时与 token 格式：0/缺省「0 秒」；<60 秒 N 秒；≥60 秒 M 分 S 秒；null token → 「—」不当作 0', () => {
    expect(formatTeamElapsed(null)).toBe('0 秒');
    expect(formatTeamElapsed(0)).toBe('0 秒');
    expect(formatTeamElapsed(59_999)).toBe('59 秒');
    expect(formatTeamElapsed(65_000)).toBe('1 分 5 秒');
    expect(formatTeamTokens(null)).toBe('—');
    expect(formatTeamTokens(undefined)).toBe('—');
    expect(formatTeamTokens(0)).toBe('0 tokens');
    expect(formatTeamTokens(1234567)).toBe('1,234,567 tokens');
    expect(memberStatusText('running')).toBe('执行中');
    expect(memberStatusText('waiting')).toBe('排队中');
    expect(memberStatusText('blocked')).toBe('已阻塞');
    expect(memberStatusText('completed')).toBe('已完成');
    expect(memberStatusText('failed')).toBe('失败');
    expect(memberStatusText('cancelled')).toBe('已取消');
    expect(memberStatusText('lost')).toBe('已丢失');
  });

  it('summarizeUsage / teamUsageRows：null 保留为「—」，合计只加真实回传的 tokens', () => {
    const r = run({
      leadTokens: 1200,
      members: [
        member({ runId: 'r1', name: '成员甲', usage: { totalTokens: 800 } }),
        member({ runId: 'r2', name: '成员乙', usage: { totalTokens: null } })
      ]
    });
    const sum = summarizeUsage(r);
    expect(sum.leadTokens).toBe(1200);
    expect(sum.members.map((m) => m.totalTokens)).toEqual([800, null]);
    expect(sum.totalTokens).toBe(2000);
    const rows = teamUsageRows(r, '法务主理');
    expect(rows.map((row) => row.label)).toEqual(['主理人 · 法务主理', '成员甲', '成员乙', '合计']);
    expect(rows.map((row) => row.value)).toEqual(['1,200 tokens', '800 tokens', '—', '2,000 tokens']);

    const emptyRows = teamUsageRows(run({ leadTokens: null, members: [member({ usage: null })] }), '');
    expect(emptyRows.map((row) => row.value)).toEqual(['—', '—', '—']);
    expect(emptyRows[0].label).toBe('主理人');
  });
});

/* ===== TeamUsageCard ===== */

describe('TeamUsageCard：本轮用量', () => {
  it('头部口径 + 主理人/成员/合计行 + 脚注；缺数据行显示「—」；无积分/固定团费/免费/估算字样', async () => {
    const root = mount(TeamUsageCard, {
      run: run({
        leadTokens: 1200,
        members: [
          member({ runId: 'r1', name: '成员甲', usage: { totalTokens: 800 } }),
          member({ runId: 'r2', name: '成员乙', usage: null })
        ]
      }),
      leadName: '法务主理'
    });
    await flush();
    expect(root.querySelector('.tu-card')?.getAttribute('aria-label')).toBe('本轮用量');
    expect(root.querySelector('.tu-hd')?.textContent).toContain('本轮用量');
    expect(root.querySelector('.tu-hd-sub')?.textContent).toBe(
      '· 按实际用量计费 · 计入发起人个人额度，并消耗租户总额度'
    );
    const rows = Array.from(root.querySelectorAll('.tu-row'));
    expect(rows.map((r) => r.querySelector('.tu-label')?.textContent)).toEqual([
      '主理人 · 法务主理',
      '成员甲',
      '成员乙',
      '合计'
    ]);
    expect(rows.map((r) => r.querySelector('.tu-val')?.textContent)).toEqual([
      '1,200 tokens',
      '800 tokens',
      '—',
      '2,000 tokens'
    ]);
    expect(root.querySelector('.tu-foot')?.textContent?.trim()).toBe(
      '成员用量计入发起人今日个人额度，同时消耗租户总额度；各成员独立记账，明细与现有用量页一致；未回传用量时显示「—」。'
    );
    const text = root.textContent ?? '';
    expect(text).not.toMatch(/积分|固定团费|免费|估算/);
  });

  it('全部无用量时各行都是「—」而非编造 0', async () => {
    const root = mount(TeamUsageCard, { run: run({ leadTokens: null, members: [member({ usage: null })] }) });
    await flush();
    const vals = Array.from(root.querySelectorAll('.tu-val')).map((e) => e.textContent);
    expect(vals).toEqual(['—', '—', '—']);
  });
});

/* ===== TeamRunCard ===== */

describe('TeamRunCard：成员行 / 排队说明 / 缺口横幅 / 停止', () => {
  it('成员行：任务 + 「<名> · 按自己的专家配置执行」+ 耗时 + 状态文案；点行 emit open-subagent', async () => {
    const emitted: Record<string, unknown[]> = { 'open-subagent': [] };
    const root = mount(
      TeamRunCard,
      {
        run: run({
          status: 'running',
          members: [
            member({ runId: 'r1', name: '成员甲', task: '核对条款', status: 'running', elapsedMs: 5000 }),
            member({ runId: 'r2', name: '成员乙', task: '查案例', status: 'completed', elapsedMs: 65_000 })
          ]
        }),
        leadName: '法务主理'
      },
      emitted
    );
    await flush();
    const rows = Array.from(root.querySelectorAll<HTMLButtonElement>('.tr-row'));
    expect(rows).toHaveLength(2);
    expect(rows[0].dataset.runId).toBe('r1');
    expect(rows[0].textContent).toContain('核对条款');
    expect(rows[0].textContent).toContain('成员甲 · 按自己的专家配置执行');
    expect(rows[0].querySelector('.tr-elapsed')?.textContent).toBe('5 秒');
    expect(rows[0].querySelector('.tr-status')?.textContent?.trim()).toBe('执行中');
    expect(rows[1].querySelector('.tr-elapsed')?.textContent).toBe('1 分 5 秒');
    expect(rows[1].querySelector('.tr-status')?.textContent?.trim()).toBe('已完成');
    expect(rows[0].querySelector('.tr-lamp')?.className).toContain('is-running');
    expect(root.querySelector('.tu-card')).toBeNull();
    rows[1].click();
    await flush();
    expect(emitted['open-subagent']).toEqual(['r2']);
  });

  it('排队说明：仅成员数 > 3 且存在 waiting 时显示；≤3 位或非进行中不显示', async () => {
    const fourWait = run({
      status: 'running',
      members: [
        member({ runId: 'r1', status: 'running' }),
        member({ runId: 'r2', status: 'waiting' }),
        member({ runId: 'r3', status: 'waiting' }),
        member({ runId: 'r4', status: 'waiting' })
      ]
    });
    let root = mount(TeamRunCard, { run: fourWait });
    await flush();
    expect(root.querySelector('.tr-queue')?.textContent).toContain(
      '第 2 位不会创建第 2 个运行槽，等空位后自动开始'
    );
    unmount();

    root = mount(TeamRunCard, {
      run: run({
        status: 'running',
        members: [member({ runId: 'r1', status: 'running' }), member({ runId: 'r2', status: 'waiting' })]
      })
    });
    await flush();
    expect(root.querySelector('.tr-queue')).toBeNull();
    unmount();

    root = mount(TeamRunCard, { run: { ...fourWait, status: 'completed' } });
    await flush();
    expect(root.querySelector('.tr-queue')).toBeNull();
  });

  it('partial：已汇总 X 位（Y 位未完成）+ 逐条点名；底部挂用量卡', async () => {
    const root = mount(TeamRunCard, {
      run: run({
        status: 'partial',
        leadTokens: 100,
        members: [
          member({ runId: 'r1', name: '成员甲', status: 'completed', usage: { totalTokens: 10 } }),
          member({ runId: 'r2', name: '成员乙', status: 'failed', errorMessage: '模型超时' })
        ]
      })
    });
    await flush();
    const gap = root.querySelector('.tr-gap')!;
    expect(gap.getAttribute('role')).toBe('status');
    expect(gap.classList.contains('is-partial')).toBe(true);
    expect(gap.querySelector('.tr-gap-title')?.textContent).toBe('已汇总 1 位（1 位未完成）');
    expect(gap.querySelector('.tr-gap-list')?.textContent).toContain(
      '成员「成员乙」未完成：模型超时；不自动重试、不自动加成员，可重新提问'
    );
    expect(root.querySelector('.tu-card')).not.toBeNull();
    expect(root.querySelector('.tr-stop')).toBeNull();
  });

  it('failed：本次没有可用结果 + 原因 + 不编造说明；不显示停止', async () => {
    const root = mount(TeamRunCard, {
      run: run({
        status: 'failed',
        members: [member({ runId: 'r1', name: '成员甲', status: 'failed', errorMessage: '额度不足' })]
      })
    });
    await flush();
    const gap = root.querySelector('.tr-gap')!;
    expect(gap.classList.contains('is-failed')).toBe(true);
    expect(gap.querySelector('.tr-gap-title')?.textContent).toBe('本次没有可用结果');
    expect(gap.querySelector('.tr-gap-list')?.textContent).toContain('成员「成员甲」未完成：额度不足');
    expect(gap.querySelector('.tr-gap-note')?.textContent).toBe(
      '不自动重试、不自动加成员，可重新提问；没有返回的结果不会编造'
    );
    expect(root.querySelector('.tr-stop')).toBeNull();
  });

  it('停止按钮：pending_confirm / running 显示「停止」→ stopExpertTeamRun(id) 并回写运行缓存', async () => {
    stopMock.mockResolvedValue(run({ status: 'cancelled' }));
    const root = mount(TeamRunCard, { run: run({ status: 'running', members: [member({ status: 'running' })] }) });
    await flush();
    const btn = root.querySelector<HTMLButtonElement>('.tr-stop')!;
    expect(btn.textContent?.replace(/\s+/g, ' ').trim()).toBe('停止');
    btn.click();
    await flush();
    expect(stopMock).toHaveBeenCalledTimes(1);
    expect(stopMock).toHaveBeenCalledWith('run1');
    expect(teamRunsState.runs['run1']?.status).toBe('cancelled');
  });

  it('停止失败：ElMessage 显示后端人话，不误改缓存状态', async () => {
    stopMock.mockRejectedValue({ response: { data: { msg: '已结束，不能停止' } } });
    const root = mount(TeamRunCard, { run: run({ status: 'running', members: [member({ status: 'running' })] }) });
    await flush();
    root.querySelector<HTMLButtonElement>('.tr-stop')!.click();
    await flush();
    expect(errorMsgMock).toHaveBeenCalledWith('已结束，不能停止');
    expect(teamRunsState.runs['run1']).toBeUndefined();
  });
});

/* ===== TeamPlanCard ===== */

describe('TeamPlanCard：派工计划卡', () => {
  const steps = [
    planStep({ expertId: 'e1', name: '成员甲', task: '核对条款', version: 2 }),
    planStep({ expertId: 'e2', name: '成员乙', task: '查案例', version: null })
  ];

  it('标题「主理人 <名> · 派工计划」、状态灯「等待你确认」、行版本「v2 · 已锁定」/「已锁定」、两行说明 + 计费口径 + 三按钮', async () => {
    const root = mount(TeamPlanCard, {
      teamRunId: 'run1',
      teamId: 't1',
      teamName: '合同审查团',
      leadName: '法务主理',
      members: steps,
      status: 'pending_confirm'
    });
    await flush();
    expect(root.querySelector('.tp-card')?.getAttribute('aria-label')).toBe('派工计划');
    expect(root.querySelector('.tp-title')?.textContent).toBe('主理人 法务主理 · 派工计划');
    expect(root.querySelector('.tp-lamp')?.textContent?.trim()).toBe('等待你确认');
    const rows = Array.from(root.querySelectorAll('.tp-row'));
    expect(rows).toHaveLength(2);
    expect(rows[0].textContent).toContain('成员甲');
    expect(rows[0].textContent).toContain('核对条款');
    expect(rows[0].querySelector('.tp-ver')?.textContent).toBe('v2 · 已锁定');
    expect(rows[1].querySelector('.tp-ver')?.textContent).toBe('已锁定');
    expect(Array.from(root.querySelectorAll('.tp-note')).map((e) => e.textContent)).toEqual([
      '确认前不会启动任何成员',
      '多位成员会叠加消耗'
    ]);
    expect(root.querySelector('.tp-fee')?.textContent?.trim()).toBe(
      '按每位成员实际用量归集，扣发起人个人额度，再消耗租户总额度'
    );
    const btns = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn')).map((b) =>
      b.textContent?.replace(/\s+/g, ' ').trim()
    );
    expect(btns).toEqual(['取消', '改计划', '按计划开始']);
  });

  it('改计划：不发任何 API，只 emit adjust；宿主回传提示后卡片显示「已请你修改计划」并禁用确认/改计划', async () => {
    const emitted: Record<string, unknown[]> = { adjust: [], 'plan-status': [] };
    const root = mount(
      TeamPlanCard,
      { teamRunId: 'run1', leadName: '法务主理', members: steps, status: 'pending_confirm' },
      emitted
    );
    await flush();
    const adjustBtn = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn')).find(
      (b) => b.textContent?.trim() === '改计划'
    )!;
    adjustBtn.click();
    await flush();
    expect(emitted.adjust).toEqual(['run1']);
    expect(confirmMock).not.toHaveBeenCalled();
    expect(cancelMock).not.toHaveBeenCalled();
    expect(stopMock).not.toHaveBeenCalled();
    expect(root.querySelector('.tp-adjust-hint')?.textContent).toBe('已请你修改计划，发送后主理人会重新出一版');
    const buttons = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn'));
    expect(buttons[1].disabled).toBe(true);
    expect(buttons[2].disabled).toBe(true);
  });

  it('按计划开始：只调 confirmExpertTeamRun；成功后状态灯「执行中」、收回成员行，emit plan-status', async () => {
    confirmMock.mockResolvedValue(run({ status: 'running' }));
    const emitted: Record<string, unknown[]> = { 'plan-status': [] };
    const root = mount(
      TeamPlanCard,
      { teamRunId: 'run1', leadName: '法务主理', members: steps, status: 'pending_confirm' },
      emitted
    );
    await flush();
    const startBtn = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn')).find(
      (b) => b.textContent?.replace(/\s+/g, ' ').trim() === '按计划开始'
    )!;
    startBtn.click();
    await flush();
    expect(confirmMock).toHaveBeenCalledTimes(1);
    expect(confirmMock).toHaveBeenCalledWith('run1');
    expect(cancelMock).not.toHaveBeenCalled();
    expect(emitted['plan-status'][0]).toEqual(['running', expect.objectContaining({ id: 'run1', status: 'running' })]);
    expect(root.querySelector('.tp-lamp')?.textContent?.trim()).toBe('执行中');
    expect(root.querySelector('.tp-rows')).toBeNull();
  });

  it('取消：调 cancelExpertTeamRun，状态灯「已取消」并 emit plan-status', async () => {
    cancelMock.mockResolvedValue(run({ status: 'cancelled' }));
    const emitted: Record<string, unknown[]> = { 'plan-status': [] };
    const root = mount(
      TeamPlanCard,
      { teamRunId: 'run1', leadName: '法务主理', members: steps, status: 'pending_confirm' },
      emitted
    );
    await flush();
    const cancelBtn = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn')).find(
      (b) => b.textContent?.trim() === '取消'
    )!;
    cancelBtn.click();
    await flush();
    expect(cancelMock).toHaveBeenCalledTimes(1);
    expect(cancelMock).toHaveBeenCalledWith('run1');
    expect(confirmMock).not.toHaveBeenCalled();
    expect(emitted['plan-status'][0]).toEqual(['cancelled', expect.objectContaining({ id: 'run1', status: 'cancelled' })]);
    expect(root.querySelector('.tp-lamp')?.textContent?.trim()).toBe('已取消');
    expect(root.querySelector('.tp-rows')).toBeNull();
  });

  it('确认失败：ElMessage 显示后端人话，状态保持「等待你确认」，不 emit plan-status，按钮恢复可点', async () => {
    confirmMock.mockRejectedValue({ response: { data: { msg: '计划已被处理' } } });
    const emitted: Record<string, unknown[]> = { 'plan-status': [] };
    const root = mount(
      TeamPlanCard,
      { teamRunId: 'run1', leadName: '法务主理', members: steps, status: 'pending_confirm' },
      emitted
    );
    await flush();
    const startBtn = Array.from(root.querySelectorAll<HTMLButtonElement>('.tp-btn')).find(
      (b) => b.textContent?.replace(/\s+/g, ' ').trim() === '按计划开始'
    )!;
    startBtn.click();
    await flush();
    expect(errorMsgMock).toHaveBeenCalledWith('计划已被处理');
    expect(emitted['plan-status'] ?? []).toEqual([]);
    expect(root.querySelector('.tp-lamp')?.textContent?.trim()).toBe('等待你确认');
    expect(startBtn.disabled).toBe(false);
  });
});

/* ===== useTeamPolling ===== */

describe('useTeamPolling：1500ms 轮询与汇总消息刷新', () => {
  it('pending_confirm 持续轮询；终态等汇总，summary 出现后刷新一次并停表', async () => {
    vi.useFakeTimers();
    const pending = run({ id: 'run-p', status: 'pending_confirm', members: [member({ runId: 'r1', status: 'waiting' })] });
    const awaiting = run({ id: 'run-p', status: 'completed', summaryMessageId: null });
    const withSummary = run({ id: 'run-p', status: 'completed', summaryMessageId: 'msg-1' });
    listRunsMock
      .mockResolvedValueOnce({ items: [pending] })
      .mockResolvedValueOnce({ items: [awaiting] })
      .mockResolvedValueOnce({ items: [withSummary] });
    const onSummaryReady = vi.fn().mockResolvedValue(true);
    const h0 = document.createElement('div');
    document.body.appendChild(h0);
    const pollApp = createApp({
      setup() {
        useTeamPolling(() => 'th-poll', { enabled: () => true, onSummaryReady, intervalMs: 1500 });
        return () => h('div');
      }
    });
    pollApp.mount(h0);
    try {
      await flush(12);
      expect(listRunsMock).toHaveBeenCalledTimes(1);
      expect(teamRunsState.runs['run-p']?.status).toBe('pending_confirm');
      await vi.advanceTimersByTimeAsync(1500);
      await flush(12);
      expect(listRunsMock).toHaveBeenCalledTimes(2);
      expect(teamRunsState.runs['run-p']?.status).toBe('completed');
      expect(onSummaryReady).not.toHaveBeenCalled();
      await vi.advanceTimersByTimeAsync(1500);
      await flush(12);
      expect(listRunsMock).toHaveBeenCalledTimes(3);
      expect(onSummaryReady).toHaveBeenCalledTimes(1);
      expect(onSummaryReady.mock.calls[0][0]?.id).toBe('run-p');
      await vi.advanceTimersByTimeAsync(5000);
      await flush(12);
      expect(listRunsMock).toHaveBeenCalledTimes(3);
    } finally {
      pollApp.unmount();
      h0.remove();
      vi.useRealTimers();
    }
  });

  it('汇总刷新失败保留轮询重试：同一运行最多 3 次，之后停表不再空转', async () => {
    vi.useFakeTimers();
    const withSummary = run({ id: 'run-r', status: 'completed', summaryMessageId: 'msg-2' });
    listRunsMock.mockResolvedValue({ items: [withSummary] });
    const onSummaryReady = vi.fn().mockResolvedValue(false);
    const h0 = document.createElement('div');
    document.body.appendChild(h0);
    const pollApp = createApp({
      setup() {
        useTeamPolling(() => 'th-retry', { enabled: () => true, onSummaryReady, intervalMs: 1500 });
        return () => h('div');
      }
    });
    pollApp.mount(h0);
    try {
      await flush(12);
      expect(onSummaryReady).toHaveBeenCalledTimes(1);
      await vi.advanceTimersByTimeAsync(1500);
      await flush(12);
      expect(onSummaryReady).toHaveBeenCalledTimes(2);
      await vi.advanceTimersByTimeAsync(1500);
      await flush(12);
      expect(onSummaryReady).toHaveBeenCalledTimes(3);
      const calls = listRunsMock.mock.calls.length;
      await vi.advanceTimersByTimeAsync(6000);
      await flush(12);
      expect(listRunsMock.mock.calls.length).toBe(calls);
      expect(onSummaryReady).toHaveBeenCalledTimes(3);
    } finally {
      pollApp.unmount();
      h0.remove();
      vi.useRealTimers();
    }
  });
});

/* ===== 成员目录按本次开团过滤 ===== */

describe('SubagentDirectoryPane：按 teamRunId 过滤成员（siderTabs.teamFilter）', () => {
  function dirRun(runId: string, over: Partial<RunVo> = {}): RunVo {
    return {
      runId,
      defId: 1,
      slug: 'general-purpose',
      name: `成员-${runId}`,
      color: 'green',
      parentThreadId: 'th1',
      parentRunId: 'p1',
      status: 'running',
      taskText: '任务',
      latestAction: '',
      resultSummary: null,
      errorMessage: null,
      todoItems: [],
      editedFiles: [],
      startedAt: Date.now() - 4_000,
      endedAt: null,
      elapsedMs: 0,
      updatedAt: 1_000,
      ...over
    };
  }

  it('只显示本次开团记录（teamRunId 逐字匹配）的成员；切换/清空过滤立即恢复', async () => {
    const running = [
      dirRun('r-in', { status: 'running', teamRunId: 'tr-team1' }),
      dirRun('r-other', { status: 'running', teamRunId: 'tr-team2' })
    ];
    const ended = [
      dirRun('e-in', { status: 'completed', teamRunId: 'tr-team1', elapsedMs: 12_000 }),
      dirRun('e-other', { status: 'failed', teamRunId: 'tr-team2' })
    ];
    // 服务端按团过滤后 endedTotal 即该团总数；这里模拟过滤态下服务端返回 1
    const root = mount(SubagentDirectoryPane, { running, ended, endedTotal: 1 });
    await flush();
    expect(Array.from(root.querySelectorAll('.sd-row')).map((b) => (b as HTMLElement).dataset.runId)).toEqual([
      'r-in',
      'r-other',
      'e-in',
      'e-other'
    ]);

    siderTabs.setTeamFilter('tr-team1');
    await flush();
    expect(Array.from(root.querySelectorAll('.sd-row')).map((b) => (b as HTMLElement).dataset.runId)).toEqual([
      'r-in',
      'e-in'
    ]);
    const heads = Array.from(root.querySelectorAll('.sd-sec-hd')).map((h) => (h.textContent ?? '').replace(/\s+/g, ' ').trim());
    expect(heads).toEqual(['正在运行 · 1', '已结束 · 1']);
    expect(root.querySelector('.sd-more')).toBeNull();

    siderTabs.setTeamFilter(null);
    await flush();
    expect(root.querySelectorAll('.sd-row')).toHaveLength(4);
  });

  it('显式 teamRunId prop 优先于 siderTabs 状态', async () => {
    siderTabs.setTeamFilter('tr-team2');
    const running = [
      dirRun('r-in', { status: 'running', teamRunId: 'tr-team1' }),
      dirRun('r-other', { status: 'running', teamRunId: 'tr-team2' })
    ];
    const root = mount(SubagentDirectoryPane, { running, ended: [], teamRunId: 'tr-team1' });
    await flush();
    expect(Array.from(root.querySelectorAll('.sd-row')).map((b) => (b as HTMLElement).dataset.runId)).toEqual(['r-in']);
  });

  it('服务端按团过滤时：已结束总数与「再显示」读服务端总数/是否还有下一页', async () => {
    const ended = [dirRun('e-in', { status: 'completed', teamRunId: 'tr-team1', elapsedMs: 1_000 })];
    const root = mount(SubagentDirectoryPane, {
      running: [],
      ended,
      endedTotal: 25,
      hasMoreEnded: true,
      teamRunId: 'tr-team1'
    });
    await flush();
    const head = (root.querySelector('.sd-sec-hd')?.textContent ?? '').replace(/\s+/g, ' ').trim();
    expect(head).toBe('已结束 · 25');
    expect(root.querySelector('.sd-more')).not.toBeNull();
  });
});

/* ===== TeamMemberDrawer ===== */

describe('TeamMemberDrawer：390 全屏成员过程抽屉', () => {
  function liveRun(runId: string, over: Partial<RunVo> = {}): RunVo {
    return {
      runId,
      defId: 1,
      slug: 'general-purpose',
      name: '成员甲',
      color: 'green',
      parentThreadId: 'th1',
      parentRunId: 'p1',
      status: 'running',
      taskText: '核对条款',
      latestAction: '',
      resultSummary: null,
      errorMessage: null,
      todoItems: [],
      editedFiles: [],
      startedAt: Date.now() - 5_000,
      endedAt: null,
      elapsedMs: 0,
      updatedAt: 1_000,
      ...over
    };
  }

  it('全屏 dialog：返回按钮 + 成员名/状态 + 复用只读 SubagentChildView + 底部「返回会话看汇总」触发 close', async () => {
    subagentStore.upsertRun(liveRun('r1'));
    const emitted: Record<string, unknown[]> = { close: [] };
    const root = mount(TeamMemberDrawer, { runId: 'r1' }, emitted);
    await flush();
    const dialog = root.querySelector('.tm-drawer')!;
    expect(dialog.getAttribute('role')).toBe('dialog');
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(dialog.getAttribute('aria-label')).toBe('成员过程');
    expect(root.querySelector('.tm-name')?.textContent).toBe('成员甲');
    expect(root.querySelector('.tm-lamp')?.textContent?.trim()).toBe('执行中');
    expect(root.querySelector('[data-testid="subagent-child-view"]')).not.toBeNull();
    const back = root.querySelector<HTMLButtonElement>('.tm-back')!;
    expect(back.getAttribute('aria-label')).toBe('返回');
    back.click();
    await flush();
    expect(emitted.close).toHaveLength(1);
    const ret = root.querySelector<HTMLButtonElement>('.tm-return')!;
    expect(ret.textContent?.trim()).toBe('返回会话看汇总');
    ret.click();
    await flush();
    expect(emitted.close).toHaveLength(2);
  });

  it('详情未回显示「正在加载子会话…」，失败显示原因', async () => {
    const emitted: Record<string, unknown[]> = { close: [] };
    const root = mount(TeamMemberDrawer, { runId: 'ghost-detail' }, emitted);
    await flush();
    try {
      const loading = root.querySelector('.sc-state');
      expect(loading?.getAttribute('data-state')).toBe('loading');
      expect(loading?.textContent).toContain('正在加载子会话…');

      subagentStore.setDetailError('ghost-detail', '网络错误');
      await flush();
      const err = root.querySelector('.sc-state');
      expect(err?.getAttribute('data-state')).toBe('error');
      expect(err?.textContent).toContain('子会话加载失败：网络错误');
    } finally {
      unmount();
    }
  });

  it('没有实时 run：头名回落「成员」、状态「等待中」，仍渲染子过程视图与返回按钮', async () => {
    const emitted: Record<string, unknown[]> = { close: [] };
    const root = mount(TeamMemberDrawer, { runId: 'missing' }, emitted);
    await flush();
    expect(root.querySelector('.tm-name')?.textContent).toBe('成员');
    expect(root.querySelector('.tm-lamp')?.textContent?.trim()).toBe('等待中');
    expect(root.querySelector('[data-testid="subagent-child-view"]')).not.toBeNull();
    expect(root.querySelector('.tm-return')?.textContent?.trim()).toBe('返回会话看汇总');
  });
});
