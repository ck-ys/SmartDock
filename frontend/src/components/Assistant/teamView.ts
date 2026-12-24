/**
 * 专家团（第三期，W4 会话流）展示口径纯函数 + 团信息缓存。
 *
 * 只做「接口 VO → 界面文案/结构」的确定性映射，不碰 DOM、不发请求：
 * - 选择器行 / 不可用原因 / 分组直接复用契约文件 expertTeam.ts 的 groupTeams / filterTeams；
 * - 运行卡：排队说明、缺口横幅（partial / failed）、耗时、成员失败原因；
 * - 用量卡：主理人行 + 每位成员行 + 合计（null 保留 null → 界面显示「—」，不把缺失当 0）；
 * - 团信息缓存：by-thread 只回 teamId 时，头部/计划卡需要团名与主理人名兜底。
 */
import { reactive } from 'vue';
import type {
  ExpertTeamRunMemberVo,
  ExpertTeamRunVo,
  ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import { summarizeUsage } from '@/api/smartdock/assistant/expertTeam';

/* ===== 团信息缓存（by-thread 只有 teamId 时兜底团名 / 主理人 / 成员数） ===== */

export interface TeamInfo {
  id: string;
  name: string;
  leadName: string;
  memberCount: number;
}

const teamInfoCache = reactive<Record<string, TeamInfo>>({});

export function cacheTeam(team: ExpertTeamVo): void {
  if (!team || team.id === undefined || team.id === null) return;
  const id = String(team.id);
  teamInfoCache[id] = {
    id,
    name: team.name || '专家团',
    leadName: team.lead?.name || '',
    memberCount: typeof team.memberCount === 'number' ? team.memberCount : (team.members?.length ?? 0)
  };
}

export function cacheTeams(teams: readonly ExpertTeamVo[] | null | undefined): void {
  for (const t of teams ?? []) cacheTeam(t);
}

export function getCachedTeamInfo(id: string | number | null | undefined): TeamInfo | null {
  if (id === null || id === undefined || String(id) === '') return null;
  return teamInfoCache[String(id)] ?? null;
}

/** 测试用：清空团缓存 */
export function resetTeamInfoCache(): void {
  for (const k of Object.keys(teamInfoCache)) delete teamInfoCache[k];
}

/* ===== 选择器行文案 ===== */

export function teamLeadName(team: ExpertTeamVo): string {
  return (team.lead?.name || '').trim();
}

export function teamMemberCount(team: ExpertTeamVo): number {
  if (typeof team.memberCount === 'number' && Number.isFinite(team.memberCount)) return team.memberCount;
  return team.members?.length ?? 0;
}

export function teamMemberNames(team: ExpertTeamVo): string[] {
  return (team.members ?? []).map((m) => (m.name || '').trim()).filter(Boolean);
}

/** 行副标题：主理人 <名> · N 位成员（成员名只参与搜索过滤，不在行内额外展示） */
export function teamRowMeta(team: ExpertTeamVo): string {
  const lead = teamLeadName(team) || '—';
  const count = teamMemberCount(team);
  return `主理人 ${lead} · ${count} 位成员`;
}

/** 不可用原因（可用团返回 ''）：优先后端 warnings 原话，其次点名不可用主理人 / 成员 */
export function teamUnavailableReason(team: ExpertTeamVo): string {
  if (team.available) return '';
  const warn = (team.warnings ?? []).map((w) => String(w || '').trim()).find(Boolean);
  if (warn) return warn;
  const lead = team.lead;
  if (lead && lead.available === false) {
    return `主理人「${lead.name || '主理人'}」${(lead.unavailableReason || '暂不可用').trim()}，请联系管理员`;
  }
  const bad = (team.members ?? []).find((m) => m && m.available === false);
  if (bad) {
    return `成员「${bad.name || '成员'}」${(bad.unavailableReason || '暂不可用').trim()}，请联系管理员`;
  }
  return '暂不可用，请联系管理员';
}

/** 只有 available 的团可选（不可用团置灰、不可选） */
export function teamIsSelectable(team: ExpertTeamVo): boolean {
  return !!team && team.available === true;
}

/* ===== 运行卡：排队说明 / 缺口横幅 / 耗时 ===== */

/** 排队说明：仅成员数 > 3 且存在 waiting 成员时给出；N = 首位 waiting 成员的 1-based 序号 */
export function queueHintText(run: Pick<ExpertTeamRunVo, 'members'> | null | undefined): string {
  const members = run?.members ?? [];
  if (members.length <= 3) return '';
  const idx = members.findIndex((m) => m && m.status === 'waiting');
  if (idx < 0) return '';
  const n = idx + 1;
  return `第 ${n} 位不会创建第 ${n} 个运行槽，等空位后自动开始`;
}

/** 成员未完成原因：优先后端 errorMessage 原话，其次按状态给固定人话 */
export function memberFailureReason(member: Pick<ExpertTeamRunMemberVo, 'status' | 'errorMessage'>): string {
  const raw = (member.errorMessage || '').trim();
  if (raw) return raw;
  switch (member.status) {
    case 'running':
      return '执行中未完成';
    case 'waiting':
      return '未开始';
    case 'blocked':
      return '已阻塞';
    case 'failed':
      return '执行失败';
    case 'cancelled':
      return '已取消';
    case 'lost':
      return '超时未返回';
    default:
      return '未完成';
  }
}

export interface TeamGapView {
  kind: 'none' | 'partial' | 'failed';
  title: string;
  items: string[];
  note: string;
}

/** 汇总缺口横幅：partial = 已汇总 X 位（Y 位未完成）+ 逐条点名；failed = 本次没有可用结果 + 原因 + 不编造 */
export function teamGapView(run: Pick<ExpertTeamRunVo, 'status' | 'members'> | null | undefined): TeamGapView {
  const empty: TeamGapView = { kind: 'none', title: '', items: [], note: '' };
  if (!run) return empty;
  const members = Array.isArray(run.members) ? run.members : [];
  if (run.status === 'partial') {
    const done = members.filter((m) => m.status === 'completed').length;
    const undone = members.filter((m) => m.status !== 'completed');
    return {
      kind: 'partial',
      title: `已汇总 ${done} 位（${undone.length} 位未完成）`,
      items: undone.map(
        (m) => `成员「${m.name || '成员'}」未完成：${memberFailureReason(m)}；不自动重试、不自动加成员，可重新提问`
      ),
      note: ''
    };
  }
  if (run.status === 'failed') {
    return {
      kind: 'failed',
      title: '本次没有可用结果',
      items: members.map((m) => `成员「${m.name || '成员'}」未完成：${memberFailureReason(m)}`),
      note: '不自动重试、不自动加成员，可重新提问；没有返回的结果不会编造'
    };
  }
  return empty;
}

/** 耗时文案：不足 1 分钟「N 秒」，否则「M 分 S 秒」；缺失/0 显示「0 秒」 */
export function formatTeamElapsed(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || !Number.isFinite(Number(ms)) || Number(ms) <= 0) return '0 秒';
  const totalSec = Math.floor(Number(ms) / 1000);
  if (totalSec < 60) return `${totalSec} 秒`;
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return `${m} 分 ${s} 秒`;
}

/* ===== 用量卡 ===== */

/** Token 数格式化：null → 「—」（不把缺失当 0）；有值带千分位 + tokens */
export function formatTeamTokens(n: number | null | undefined): string {
  if (n === null || n === undefined) return '—';
  const num = Number(n);
  if (!Number.isFinite(num)) return '—';
  const int = Math.max(0, Math.trunc(num));
  return `${String(int).replace(/\B(?=(\d{3})+(?!\d))/g, ',')} tokens`;
}

export interface TeamUsageRow {
  key: string;
  kind: 'lead' | 'member' | 'total';
  label: string;
  tokens: number | null;
  value: string;
}

/** 用量卡逐行：主理人 · <名> + 每位成员 + 合计；口径直接复用 summarizeUsage（null 保留） */
export function teamUsageRows(
  run: Pick<ExpertTeamRunVo, 'leadTokens' | 'members'> | null | undefined,
  leadName?: string | null
): TeamUsageRow[] {
  const sum = summarizeUsage(run);
  const leadLabel = (leadName || '').trim() ? `主理人 · ${String(leadName).trim()}` : '主理人';
  const rows: TeamUsageRow[] = [
    {
      key: 'lead',
      kind: 'lead',
      label: leadLabel,
      tokens: sum.leadTokens,
      value: formatTeamTokens(sum.leadTokens)
    }
  ];
  sum.members.forEach((m, i) => {
    rows.push({
      key: `member:${m.runId || i}`,
      kind: 'member',
      label: m.name || '成员',
      tokens: m.totalTokens,
      value: formatTeamTokens(m.totalTokens)
    });
  });
  rows.push({
    key: 'total',
    kind: 'total',
    label: '合计',
    tokens: sum.totalTokens,
    value: formatTeamTokens(sum.totalTokens)
  });
  return rows;
}
