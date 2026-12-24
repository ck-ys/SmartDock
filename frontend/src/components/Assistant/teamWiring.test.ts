/**
 * 专家团（第三期 W4）会话流接线守卫（node 环境读源码断言，不依赖浏览器）。
 *
 * 防「组件写了没挂载 / 首条消息没带 teamId / 改计划误发请求 / 390 仍开桌面右栏 /
 * 目录没按本次开团过滤 / 轮询写错间隔或重试」这类静默失效。
 * 真实交互见 teamPicker.test.ts / teamRunCard.test.ts，真机视觉见验收。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const tplOf = (src: string) => src.slice(src.indexOf('<template>'), src.lastIndexOf('</template>'));

const composer = read('./Composer.vue');
const workspace = read('./AssistantWorkspace.vue');
const picker = read('./TeamPicker.vue');
const planCard = read('./TeamPlanCard.vue');
const runCard = read('./TeamRunCard.vue');
const usageCard = read('./TeamUsageCard.vue');
const memberDrawer = read('./TeamMemberDrawer.vue');
const teamPolling = read('./useTeamPolling.ts');
const teamView = read('./teamView.ts');
const bridge = read('../../views/smartdock/agent/bridge.ts');
const useAssistant = read('./useAssistant.ts');
const siderTabs = read('./subagent/siderTabs.ts');
const directoryPane = read('./subagent/SubagentDirectoryPane.vue');
const indexApi = read('../../api/smartdock/assistant/index.ts');
const subagentApi = read('../../api/smartdock/assistant/subagent.ts');

const fnOf = (src: string, decl: string): string => {
  const start = src.indexOf(decl);
  expect(start).toBeGreaterThan(-1);
  return src.slice(start, src.indexOf('\n}', start) + 2);
};

describe('专家团契约字段：会话 teamId / 子运行 teamRunId', () => {
  it('AssistantConversation 带 teamId；AssistantForwardedProps 带 teamId（fwd 透传用）', () => {
    const convStart = indexApi.indexOf('export interface AssistantConversation');
    const conv = indexApi.slice(convStart, indexApi.indexOf('\n}', convStart));
    expect(conv).toContain('teamId?: number | string | null');
    const fwdStart = indexApi.indexOf('export interface AssistantForwardedProps');
    expect(fwdStart).toBeGreaterThan(-1);
    const fwd = indexApi.slice(fwdStart, indexApi.indexOf('\n}', fwdStart));
    expect(fwd).toMatch(/teamId\?: string;/);
    expect(fwd).toMatch(/expertId\?: number \| string;/);
  });

  it('SubagentRunVo.teamRunId 与 SubagentRunQuery.teamRunId 可透传（值 run 归属）', () => {
    const voStart = subagentApi.indexOf('export interface SubagentRunVo');
    const vo = subagentApi.slice(voStart, subagentApi.indexOf('\n}', voStart));
    expect(vo).toContain('teamRunId?: string | null;');
    const qStart = subagentApi.indexOf('export interface SubagentRunQuery');
    const q = subagentApi.slice(qStart, subagentApi.indexOf('\n}', qStart));
    expect(q).toContain('teamRunId?: string;');
  });
});

describe('桥接：输入区专家团选中态（内存单例，不写 localStorage）', () => {
  it('TeamPick / selectedTeam / teamInConversation / selectTeam / setTeamInConversation / resetTeamBridge 齐备', () => {
    expect(bridge).toContain('export interface TeamPick');
    expect(bridge).toContain('export const selectedTeam');
    expect(bridge).toContain('export const teamInConversation');
    expect(bridge).toContain('export function selectTeam');
    expect(bridge).toContain('export function setTeamInConversation');
    expect(bridge).toContain('export function toTeamPick');
    expect(bridge).toContain('export function resetTeamBridge');
    expect(bridge).not.toMatch(/localStorage\s*\.\s*setItem/);
  });

  it('resetExpertBridge 同时清空专家团内存态（切身份/退出不串会话）', () => {
    expect(fnOf(bridge, 'export function resetExpertBridge(')).toContain('resetTeamBridge()');
  });
});

describe('Composer：外层分段「专家 | 专家团」+ TeamPicker + 新任务提示', () => {
  const tpl = tplOf(composer);

  it('挂了 TeamPicker（v-if=agentWorkspace）与分段按钮；ExpertPicker 原文仍只有一处', () => {
    expect(composer).toContain("import TeamPicker from './TeamPicker.vue';");
    expect(tpl).toMatch(/<TeamPicker[\s\S]{0,700}:locked="teamLocked"/);
    expect(tpl).toMatch(/<TeamPicker[\s\S]{0,700}@pick="onTeamPick"/);
    expect(tpl).toMatch(/<TeamPicker[\s\S]{0,700}@switch-expert="chooseExpertTab"/);
    expect(tpl).toContain('class="pick-seg"');
    expect(tpl).toContain("pickMode === 'expert'");
    expect(tpl).toContain("pickMode === 'team'");
    expect(tpl).toMatch(/class="btool pick-seg-btn"[\s\S]{0,400}>\s*专家\s*<\/button>/);
    expect(tpl).toMatch(/class="btool pick-seg-btn"[\s\S]{0,400}>\s*专家团\s*<\/button>/);
    expect((tpl.match(/<ExpertPicker\b/g) ?? []).length).toBe(1);
    // 手机档：外层分段收起，避免与触发钮重复并挤掉发送键；专家团触发钮始终保留可切回
    expect(composer).toMatch(/@media \(max-width: 640px\)[\s\S]*\.pick-seg\s*\{\s*display:\s*none;/);
    expect(composer).toMatch(/@media \(max-width: 640px\)[\s\S]*\.pick-team\.pick-mode-expert\s*\{\s*display:\s*inline-flex;/);
    expect(composer).toContain('.pick-expert:not(.has-expert) :deep(.ex-pick-btn .ex-pick-lab)');
  });

  it('新任务提示原文「新任务开始后不能中途换团；需要换团时新建一条任务即可。」且只在已选团未开跑草稿显示', () => {
    expect(tpl).toContain('新任务开始后不能中途换团；需要换团时新建一条任务即可。');
    const hint = composer.slice(composer.indexOf('const showTeamNewTaskHint'), composer.indexOf('watch(selectedTeam'));
    expect(hint).toContain('!!selectedTeam.value');
    expect(hint).toContain('!teamInConversation.value');
    expect(hint).toContain('!!props.state.draftMode');
    expect(composer).toContain("if (!props.state.draftMode) {");
    expect(composer).toContain('选专家团会新开一个会话');
    expect(composer).toContain('await runNewTask()');
  });
});

describe('Workspace 模板：会话头 / 停靠卡 / 390 抽屉', () => {
  it('会话头带团名 + 「主理人 <名> · N 位成员」+ 右侧「专家团」tag，48px 高度未动', () => {
    expect(workspace).toContain('v-if="teamHeader"');
    expect(workspace).toContain('class="main-hd-team"');
    expect(workspace).toContain('teamHeader.name');
    expect(workspace).toContain('teamHeader.sub');
    expect(workspace).toContain('class="ag-team-tag"');
    expect(workspace).toContain('>专家团</span>');
    expect(workspace).toContain('主理人 ${leadName || \'—\'} · ${memberCount} 位成员');
    expect(workspace).toContain('height: 48px;');
    expect(workspace).toContain('min-height: 48px;');
  });

  it('TeamPlanCard / TeamRunCard 放在 composer 上方的停靠区，互斥渲染', () => {
    const dock = tplOf(workspace).slice(tplOf(workspace).indexOf('class="ws-team-dock"'), tplOf(workspace).indexOf('<composer'));
    expect(dock).toContain('<team-plan-card');
    expect(dock).toContain('v-if="teamPlanCard"');
    expect(dock).toContain('v-else-if="teamRunCard"');
    expect(dock).toContain('@plan-status="onTeamPlanStatus"');
    expect(dock).toContain('@adjust="onTeamPlanAdjust"');
    expect(dock).toContain('@open-subagent="onOpenSubagent"');
    expect(workspace).toContain("import TeamPlanCard from '@/components/Assistant/TeamPlanCard.vue';");
    expect(workspace).toContain("import TeamRunCard from '@/components/Assistant/TeamRunCard.vue';");
    expect(workspace).toContain("import TeamMemberDrawer from '@/components/Assistant/TeamMemberDrawer.vue';");
  });

  it('390（<768px）成员抽屉只走 TeamMemberDrawer，桌面右栏宿主数量不变', () => {
    expect(tplOf(workspace)).toContain('<team-member-drawer');
    expect(tplOf(workspace)).toContain('@close="closeMemberDrawer"');
    expect((workspace.match(/<workspace-side-pane\b/g) ?? []).length).toBe(2);
    const openSubagent = fnOf(workspace, 'function onOpenSubagent(');
    expect(openSubagent).toContain('if (isNarrowTeam.value && isTeamMemberRun(runId)) {');
    expect(openSubagent).toContain('memberDrawerRunId.value = runId;');
    expect(openSubagent).toContain('siderTabs.openChild(runId');
    const helper = fnOf(workspace, 'function isTeamMemberRun(');
    expect(helper).toContain('latestTeamRun()');
    expect(helper).toContain('m.runId');
    const narrowIdx = openSubagent.indexOf('if (isNarrowTeam.value && isTeamMemberRun(runId))');
    const paneIdx = openSubagent.indexOf('if (!filePanel.state.open)');
    expect(narrowIdx).toBeGreaterThan(-1);
    expect(paneIdx).toBeGreaterThan(narrowIdx);
    expect(openSubagent.slice(narrowIdx, paneIdx)).toContain('return;');
    expect(workspace).toContain("matchMedia('(max-width: 767px)')");
    expect(fnOf(workspace, 'function closeMemberDrawer(')).toContain('siderTabs.closeChild(id)');
  });
});

describe('Workspace 发送链路：首条 fwd.teamId / 会话恢复 / 计划事件', () => {
  it('onSend：已选团优先带 teamId（并删掉 expertId）；否则保留原专家 fwd；发送后标会话已绑团', () => {
    const fn = fnOf(workspace, 'function onSend(');
    expect(fn).toContain('if (state.draftMode && selectedTeam.value) {');
    expect(fn).toContain('teamId: String(selectedTeam.value.id)');
    expect(fn).toContain('delete nextFwd.expertId;');
    expect(fn).toContain('else if (state.draftMode && selectedExpert.value)');
    expect(fn).toContain('expertId: selectedExpert.value.id');
    expect(fn).toMatch(/send\(q, stamp, fwd, attachments\)/);
    expect(fn).toContain('setExpertInConversation(true)');
    expect(fn).toContain('if (selectedTeam.value) setTeamInConversation(true);');
  });

  it('onGateOk：须知门放行同样带 teamId 或 expertId，放行后标会话已绑团', () => {
    const fn = fnOf(workspace, 'function onGateOk(');
    expect(fn).toContain('state.draftMode && selectedTeam.value');
    expect(fn).toContain('teamId: String(selectedTeam.value.id)');
    expect(fn).toContain('state.draftMode && selectedExpert.value');
    expect(fn).toContain('expertId: selectedExpert.value.id');
    expect(fn).toMatch(/gateOk\(fwd\)/);
    expect(fn).toContain('if (selectedTeam.value) setTeamInConversation(true);');
    expect(fn).toContain('setExpertInConversation(true)');
  });

  it('onNewSession：清团队选中态 / 会话绑定 / 运行缓存 / 目录过滤', () => {
    const fn = fnOf(workspace, 'async function onNewSession(');
    expect(fn).toContain('teamSyncSeq += 1;');
    expect(fn).toContain('selectTeam(null);');
    expect(fn).toContain('setTeamInConversation(false);');
    expect(fn).toContain('resetTeamRunsState();');
    expect(fn).toContain('siderTabs.setTeamFilter(null);');
  });

  it('openConversation 调 syncConversationTeam；按 by-thread.teamId 恢复团徽标并压过专家态', () => {
    const open = fnOf(workspace, 'async function openConversation(');
    expect(open).toContain('syncConversationTeam(c.threadId)');
    // 先同步团再同步专家：避免专家同步读到上一会话遗留的 teamInConversation=true
    expect(open.indexOf('syncConversationTeam(c.threadId)')).toBeLessThan(open.indexOf('syncConversationExpert(c.threadId)'));
    const fn = fnOf(workspace, 'async function syncConversationTeam(');
    expect(fn).toContain('getConversationByThread(threadId)');
    expect(fn).toContain('res?.data?.teamId');
    expect(fn).toContain('listExpertTeams()');
    expect(fn).toContain('cacheTeams(list)');
    expect(fn).toContain('toTeamPick(hit)');
    expect(fn).toContain('setTeamInConversation(true)');
    expect(fn).toContain('setExpertInConversation(false)');
    expect(fn).toContain('selectExpert(null)');
    const expertFn = fnOf(workspace, 'async function syncConversationExpert(');
    expect(expertFn).toContain('if (teamInConversation.value)');
  });

  it('计划卡 / 运行卡数据来自 useAssistant.teamPlan + useTeamPolling；刷新用消息重放不碰草稿', () => {
    expect(workspace).toContain('useTeamPolling(() => state.threadId, {');
    expect(workspace).toContain('onSummaryReady: refreshTeamSummary');
    expect(workspace).toContain('t.teamPlan');
    expect(workspace).toContain('latestTeamRun()');
    const refresh = fnOf(workspace, 'async function refreshTeamSummary(');
    expect(refresh).toContain('listMessages(convId, { limit: 100, tail: true })');
    expect(refresh).toContain('listConversationIssues(convId)');
    expect(refresh).toContain('applyHistory(');
    expect(refresh).toContain('if (state.sending) return false;');
    expect(refresh).not.toContain('setDraft');
  });

  it('改计划只聚焦输入框并预填「请调整派工计划：」，不发请求；确认/取消/停止回写缓存并刷新', () => {
    const adjust = fnOf(workspace, 'function onTeamPlanAdjust(');
    expect(adjust).toContain('turn.teamPlan.adjustRequested = true');
    expect(adjust).toContain('if (!composerRef.value?.draftText?.trim())');
    expect(adjust).toContain("composerRef.value?.setDraft('请调整派工计划：')");
    expect(adjust).toContain('composerRef.value?.focus()');
    expect(adjust).not.toMatch(/ExpertTeamRun|request\(|fetch\(|axios/);
    const status = fnOf(workspace, 'function onTeamPlanStatus(');
    expect(status).toContain('turn.teamPlan.status = status');
    expect(status).toContain('upsertTeamRun(run)');
    expect(status).toContain('if (status === \'running\') setTeamInConversation(true)');
    expect(status).toContain('refreshTeamRuns()');
    expect(status).toContain('subagentPolling.refresh()');
    expect(workspace).toContain('siderTabs.setTeamFilter(teamInConversation.value ? (latestTeamRun()?.id ?? null) : null)');
  });

  it('useAssistant 解析 CUSTOM team_plan 到 turn.teamPlan（同会话更早 pending 置 expired）', () => {
    expect(useAssistant).toContain("const TEAM_PLAN_EVENT = 'team_plan';");
    const contract = read('../../api/smartdock/assistant/expertTeam.ts');
    expect(contract).toContain("export const TEAM_PLAN_EVENT = 'team_plan';");
    expect(useAssistant).toMatch(/teamPlan\?: AssistantTeamPlan \| null;/);
    expect(useAssistant).toContain('teamPlan: null');
    const branch = useAssistant.slice(
      useAssistant.indexOf('else if (name === TEAM_PLAN_EVENT'),
      useAssistant.indexOf("else if (name === 'model_degrade'")
    );
    expect(branch).toContain('v.teamRunId');
    expect(branch).toContain('v.teamId');
    expect(branch).toContain('v.members');
    expect(branch).toContain("status: 'pending'");
    expect(branch).toContain("t.teamPlan.status = 'expired'");
    expect(branch).toContain('turn.teamPlan = {');
  });
});

describe('TeamPicker / TeamPlanCard / TeamRunCard / TeamUsageCard / TeamMemberDrawer 文案与 API 约束', () => {
  it('TeamPicker：顶部「专家 | 专家团 N」+ 管理入口、搜索、分组、底部说明、不可用文案齐全', () => {
    const tpl = tplOf(picker);
    expect(tpl).toContain('管理专家团');
    expect(tpl).toContain('role="dialog"');
    expect(tpl).toContain('aria-label="选择专家团"');
    expect(tpl).toContain('placeholder="搜索专家团"');
    expect(tpl).toContain('搜索专家团');
    expect(tpl).toContain('常用');
    expect(tpl).toContain('其他团队');
    expect(tpl).toContain('已选');
    expect(tpl).toContain('暂不可用');
    expect(tpl).toContain('还没有可用的专家团，请联系管理员在专家页创建');
    expect(tpl).toContain('没有匹配的专家团');
    expect(tpl).toContain('共 {{ totalCount }} 个专家团；选中后在新任务里使用，主理人先出派工计划，你确认后才开始。');
    // 未选团时触发钮只留图标 + 箭头，不重复外层分段文字
    expect(picker).toContain('.team-pick-btn:not(.has-team) .team-pick-lab');
    expect(picker).toMatch(/\.team-pick-btn:not\(\.has-team\) \.team-pick-lab\s*\{\s*display:\s*none;/);
    expect(picker).toContain("router.push('/agent/experts?tab=teams')");
    // 团名前缀单独成 span：窄屏隐藏前缀，只留团名（390 底部工具条不被模型名挤出屏幕）
    expect(picker.match(/<span class="team-lab-pre">专家团：<\/span>\{\{ selected\.name \}\}/g)?.length).toBe(2);
    const narrowMediaStart = picker.lastIndexOf('@media (max-width: 640px)');
    expect(narrowMediaStart).toBeGreaterThan(-1);
    const openBrace = picker.indexOf('{', narrowMediaStart);
    let depth = 0;
    let closeBrace = -1;
    for (let i = openBrace; i < picker.length; i++) {
      if (picker[i] === '{') depth++;
      else if (picker[i] === '}') {
        depth--;
        if (depth === 0) { closeBrace = i; break; }
      }
    }
    expect(closeBrace).toBeGreaterThan(openBrace);
    const mediaBody = picker.slice(openBrace, closeBrace + 1);
    expect(mediaBody).toMatch(/\.team-lab-pre\s*\{\s*display:\s*none;\s*\}/);
    expect(picker.slice(closeBrace + 1, picker.lastIndexOf('</style>'))).not.toContain('.team-lab-pre');
    expect(picker).toContain(':disabled="!isSelectable(row.team)"');
    expect(picker).toContain('专家团加载失败，点此重试');
  });

  it('TeamPlanCard：标题/灯/两行说明/计费行/按钮原文；改计划零 API，仅「按计划开始」调 confirm、仅「取消」调 cancel', () => {
    const tpl = tplOf(planCard);
    expect(tpl).toContain('主理人 {{ leadLabel }} · 派工计划');
    expect(tpl).toContain('确认前不会启动任何成员');
    expect(tpl).toContain('多位成员会叠加消耗');
    expect(tpl).toContain('按每位成员实际用量归集，扣发起人个人额度，再消耗租户总额度');
    expect(tpl).toContain('按计划开始');
    expect(tpl).toContain('改计划');
    expect(planCard).toContain('已请你修改计划，发送后主理人会重新出一版');
    expect(planCard).toContain("'等待你确认'");
    expect(planCard).toContain('v${n} · 已锁定');
    expect(planCard).toContain("return '已锁定'");
    // 事件里的成员版本号进入 turn.teamPlan（缺失/非数字 → null，计划卡回落只写「已锁定」）
    expect(useAssistant).toContain('function parseTeamPlanVersion(raw: unknown): number | null');
    expect(useAssistant).toContain('version: parseTeamPlanVersion(m.version)');
    const onAdjust = fnOf(planCard, 'function onAdjust(');
    expect(onAdjust).toContain("emit('adjust', props.teamRunId)");
    expect(onAdjust).not.toMatch(/ExpertTeamRun|request\(|fetch\(|axios/);
    const onConfirm = fnOf(planCard, 'async function onConfirm(');
    expect(onConfirm).toContain('confirmExpertTeamRun(props.teamRunId)');
    expect(onConfirm).not.toContain('cancelExpertTeamRun');
    const onCancel = fnOf(planCard, 'async function onCancel(');
    expect(onCancel).toContain('cancelExpertTeamRun(props.teamRunId)');
    expect(onCancel).not.toContain('confirmExpertTeamRun');
    expect((planCard.match(/confirmExpertTeamRun\(/g) ?? []).length).toBe(1);
    expect((planCard.match(/cancelExpertTeamRun\(/g) ?? []).length).toBe(1);
    expect(planCard).not.toContain('stopExpertTeamRun');
  });

  it('TeamRunCard：成员行结构、排队说明、缺口横幅、停止 → stopExpertTeamRun、终态挂用量卡', () => {
    const tpl = tplOf(runCard);
    expect(tpl).toContain('按自己的专家配置执行');
    expect(tpl).toContain('停止');
    expect(tpl).toContain('TeamUsageCard');
    expect(tpl).toContain('class="tr-gap"');
    expect(runCard).toContain('queueHintText(props.run)');
    expect(runCard).toContain('teamGapView(props.run)');
    expect(runCard).toContain('stopExpertTeamRun(props.run.id)');
    expect(runCard).toContain('upsertTeamRun(');
    expect(runCard).toContain('refreshTeamRuns()');
    const onStop = fnOf(runCard, 'async function onStop(');
    expect(onStop).toContain('stopExpertTeamRun(props.run.id)');
    expect(runCard).toContain("['completed', 'partial', 'failed', 'cancelled'].includes(props.run.status)");
    expect(tpl).toContain(':key="row.member.runId || `idx-${idx}`"');
    expect(tpl).toContain(':disabled="!row.member.runId"');
    expect(teamView).toContain('第 ${n} 位不会创建第 ${n} 个运行槽，等空位后自动开始');
  });

  it('TeamUsageCard：头部口径 / 脚注原文，模板无积分、固定团费、免费、估算字样', () => {
    const tpl = tplOf(usageCard);
    expect(tpl).toContain('本轮用量');
    expect(tpl).toContain('· 按实际用量计费 · 计入发起人个人额度，并消耗租户总额度');
    expect(tpl).toContain(
      '成员用量计入发起人今日个人额度，同时消耗租户总额度；各成员独立记账，明细与现有用量页一致；未回传用量时显示「—」。'
    );
    expect(tpl).not.toMatch(/积分|固定团费|免费|估算|估价/);
    expect(teamView).toContain('主理人 · ');
    expect(teamView).toContain("return '—'");
  });

  it('TeamMemberDrawer：顶部返回 + 名/状态、中间 SubagentChildView、底部「返回会话看汇总」；无桌面右栏引用', () => {
    const tpl = tplOf(memberDrawer);
    expect(tpl).toContain('aria-modal="true"');
    expect(tpl).toContain('aria-label="成员过程"');
    expect(tpl).toContain('class="tm-back"');
    expect(tpl).toContain('<SubagentChildView :run-id="runId" />');
    expect(tpl).toContain('返回会话看汇总');
    expect(memberDrawer).not.toContain('WorkspaceSidePane');
    expect(memberDrawer).toContain('position: fixed;');
    expect(memberDrawer).toContain('overflow-x: hidden;');
  });

  it('统一走项目 API：新组件/组合函数不直接碰 axios / fetch / XHR', () => {
    for (const [name, src] of Object.entries({
      picker,
      planCard,
      runCard,
      usageCard,
      memberDrawer,
      teamPolling,
      teamView
    })) {
      expect(src, name).not.toMatch(/from ['"]axios['"]|axios\.|fetch\(|XMLHttpRequest/);
    }
    expect(picker).toContain("from '@/api/smartdock/assistant/expertTeam'");
    expect(teamPolling).toContain("from '@/api/smartdock/assistant/expertTeam'");
  });
});

describe('useTeamPolling / SubagentDirectoryPane / siderTabs：轮询与成员过滤', () => {
  it('轮询间隔 1500ms、汇总最多重试 3 次、监听 scope 回收', () => {
    expect(teamPolling).toContain('export const TEAM_POLL_INTERVAL_MS = 1500;');
    expect(teamPolling).toContain('export const TEAM_SUMMARY_MAX_RETRIES = 3;');
    expect(teamPolling).toContain('listExpertTeamRunsByThread(tid)');
    expect(teamPolling).toContain('onSummaryReady');
    expect(teamPolling).toContain('summaryAttempts');
    expect(teamPolling).toContain('onScopeDispose(stop)');
    expect(teamPolling).toContain('setTimeout(');
  });

  it('目录按本次开团记录（teamRunId）过滤：siderTabs.teamFilter + 可选 teamRunId prop', () => {
    expect(siderTabs).toContain('teamFilter: string | null;');
    expect(siderTabs).toContain('setTeamFilter(');
    const reset = fnOf(siderTabs, 'function reset(): void {');
    expect(reset).toContain('state.teamFilter = null;');
    expect(directoryPane).toContain('teamRunId?: string | null;');
    expect(directoryPane).toContain('siderTabs.state.teamFilter');
    expect(directoryPane).toContain('function byTeam(');
    expect(directoryPane).toContain('groupDirectory([');
  });
});
