/**
 * 工作台 ↔ 设置页 的一次性交接（2026-11-05 拍板 A3 / 题2 丙）。
 *
 * 为什么不用网址参数：题 2 丙 定了「同一页内不需要网址参数」——参数会留在地址栏、
 * 刷新会再填一遍、分享链接还会把别人的草稿带过去。这里只放内存（模块级单例）：
 * 刷新即忘、跨标签页不串；取用即清空（take*）。
 *
 * - pendingSkill：能力中心 / 设置页点「试一句」写入；/agent 挂载时取走并填进输入框（5 分钟过期：
 *   导航失败或被权限拦下时，不把一句旧话留到很久以后再冒出来）。
 * - workspaceSnapshot：离开工作台去设置页时记下当前会话与草稿；回来时接上（30 分钟过期，
 *   避免隔很久再进工作台被一个旧快照拉到旧会话；没快照时 /agent 另有单例兜底）。
 *
 * 2026-12-21 专家模式一期（工单 C）：专家页「召唤」→ pendingExpert → /agent 新任务并选中；
 * selectedExpert / expertInConversation 是输入框两个挂载件（ExpertPicker / ExpertChip）共用的当前选中态。
 * 同样只放内存，不写 localStorage。
 *
 * 2026-12-24 专家团第三期（W4）：TeamPicker 写入 selectedTeam / teamInConversation；
 * 新任务首条消息带 teamId 与会话恢复共用同一份内存单例（不写 localStorage）。
 */
import { ref } from 'vue';
import type { ExpertVo } from '@/api/smartdock/assistant/expert';
import type { ExpertTeamVo } from '@/api/smartdock/assistant/expertTeam';

export interface SkillTry {
  id: string;
  name: string;
  desc: string;
}

export interface WorkspaceSnapshot {
  threadId: string;
  draft: string;
  /** 离开时会话的显示标题（题7②：首屏 50 条外的旧会话回来时列表找不到行，靠它把标题接上） */
  title: string;
  at: number;
}

const TTL_MS = 30 * 60_000;
/** 一句话的交接活不过 5 分钟：它只在「点完立刻回工作台」这一跳里有意义 */
const PENDING_TTL_MS = 5 * 60_000;

let pendingSkill: SkillTry | null = null;
let pendingAt = 0;
let snapshot: WorkspaceSnapshot | null = null;

export function setPendingSkill(s: SkillTry): void {
  pendingSkill = s;
  pendingAt = Date.now();
}

/** 取走即清空：同一次「试一句」只会填一遍 */
export function takePendingSkill(): SkillTry | null {
  const s = pendingSkill;
  pendingSkill = null;
  if (!s || Date.now() - pendingAt > PENDING_TTL_MS) {
    return null;
  }
  return s;
}

export function setWorkspaceSnapshot(s: Omit<WorkspaceSnapshot, 'at'>): void {
  snapshot = { ...s, at: Date.now() };
}

/** 取走即清空；超过 30 分钟当作没有（不把很久以前的旧会话硬拉回来） */
export function takeWorkspaceSnapshot(): WorkspaceSnapshot | null {
  const s = snapshot;
  snapshot = null;
  if (!s || Date.now() - s.at > TTL_MS) {
    return null;
  }
  return s;
}

/* ===== 专家模式一期（工单 C）：预填通道与输入区选中态（内存单例） ===== */

/** 专家头像 / 名称所需最小子集（可安全在组件与预填之间传递） */
export interface ExpertPick {
  id: number | string;
  name: string;
  color: string | null;
  /** 专家图标（表情或 lucide:<name>）；null = 无图标（输入框标签回落色块 + 首字） */
  icon?: string | null;
  /** 审慎专家元数据（W6 F1；普通专家不带这两个键） */
  cautious?: boolean;
  disclaimer?: string | null;
  prohibited?: string[];
}

export function toExpertPick(
  e: Pick<ExpertVo, 'id' | 'name' | 'color' | 'icon'> & Partial<Pick<ExpertVo, 'cautious' | 'disclaimer' | 'prohibited'>>
): ExpertPick {
  const pick: ExpertPick = { id: e.id, name: e.name, color: e.color ?? null };
  // 无图标时不带 icon 字段（保持既有 toExpertPick 形状；输入框标签按无图标回落首字）
  // 空串 / 纯空白也按无图标处理（2026-12-22 WP5 审计：'' 不得混进 icon 键）
  const icon = typeof e.icon === 'string' ? e.icon.trim() : e.icon;
  if (icon !== null && icon !== undefined && icon !== '') {
    pick.icon = icon;
  }
  // 审慎元数据：只在源对象真的带这些键时透传（旧调用方 / 测试的精确形状不变）
  if (e.cautious !== undefined) pick.cautious = e.cautious === true;
  if (typeof e.disclaimer === 'string' && e.disclaimer.trim()) pick.disclaimer = e.disclaimer.trim();
  if (Array.isArray(e.prohibited) && e.prohibited.length) {
    pick.prohibited = e.prohibited.filter((x) => typeof x === 'string' && x.trim()).map((x) => x.trim());
  }
  return pick;
}

/** 待取用的专家：专家页「召唤」写入，/agent 切回新任务时取走（取走即清空） */
let pendingExpert: ExpertPick | null = null;
let pendingExpertAt = 0;

export function setPendingExpert(e: ExpertPick): void {
  pendingExpert = { ...e };
  pendingExpertAt = Date.now();
}

export function takePendingExpert(): ExpertPick | null {
  const e = pendingExpert;
  pendingExpert = null;
  if (!e || Date.now() - pendingExpertAt > PENDING_TTL_MS) {
    return null;
  }
  return e;
}

/** 输入区当前选中的专家（ExpertPicker 写入 / ExpertChip 显示与清除 / 宿主组装首条 fwd 共用） */
export const selectedExpert = ref<ExpertPick | null>(null);

/** 当前是否停在已有会话（换 / 清专家要先确认并新开任务；新任务草稿=false） */
export const expertInConversation = ref(false);

export function selectExpert(e: ExpertPick | null): void {
  selectedExpert.value = e ? { ...e } : null;
}

export function setExpertInConversation(v: boolean): void {
  expertInConversation.value = v;
}

/** 专家团（第三期）：输入区选中态的完整形状（专家团徽标 / 计划卡 / 权益恢复共用） */
export interface TeamPick {
  id: string;
  name: string;
  color: string | null;
  /** 主理人图标（色块回退首字） */
  icon?: string | null;
  /** 主理人专家 id */
  leadExpertId?: string | null;
  /** 主理人名（头部副行「主理人 <名> · N 位成员」） */
  leadName?: string | null;
  /** 成员数（不含主理人） */
  memberCount?: number;
  /** 成员名（弹层副行 / 头部兜底） */
  memberNames?: string[];
}

export function toTeamPick(t: ExpertTeamVo): TeamPick {
  const leadId = t.leadExpertId ?? t.lead?.expertId ?? null;
  const pick: TeamPick = {
    id: String(t.id),
    name: t.name,
    color: t.lead?.color ?? null,
    leadExpertId: leadId === null ? null : String(leadId),
    leadName: t.lead?.name ?? null,
    memberCount: typeof t.memberCount === 'number' ? t.memberCount : (t.members?.length ?? 0),
    memberNames: (t.members ?? []).map((m) => m.name).filter(Boolean)
  };
  const icon = typeof t.lead?.icon === 'string' ? t.lead.icon.trim() : t.lead?.icon;
  if (icon !== null && icon !== undefined && icon !== '') {
    pick.icon = icon;
  }
  return pick;
}

/** 待取用的专家团：预填通道（与 pendingExpert 同 TTL；取走即清空） */
let pendingTeam: TeamPick | null = null;
let pendingTeamAt = 0;

export function setPendingTeam(t: TeamPick): void {
  pendingTeam = { ...t };
  pendingTeamAt = Date.now();
}

export function takePendingTeam(): TeamPick | null {
  const t = pendingTeam;
  pendingTeam = null;
  if (!t || Date.now() - pendingTeamAt > PENDING_TTL_MS) {
    return null;
  }
  return t;
}

/** 输入区当前选中的专家团（TeamPicker 写入 / Workspace 头部与首条 fwd 共用） */
export const selectedTeam = ref<TeamPick | null>(null);

/** 当前会话是否已绑定专家团（已开跑 = 只读徽标，不可换团；新任务草稿=false） */
export const teamInConversation = ref(false);

export function selectTeam(t: TeamPick | null): void {
  selectedTeam.value = t ? { ...t } : null;
}

export function setTeamInConversation(v: boolean): void {
  teamInConversation.value = v;
}

/** 测试 / 新任务用：清空专家团相关内存态（pending / 选中 / 会话标志） */
export function resetTeamBridge(): void {
  pendingTeam = null;
  pendingTeamAt = 0;
  selectedTeam.value = null;
  teamInConversation.value = false;
}

/**
 * 已有会话里换 / 清专家确认后「回到新任务」的入口。
 * 由 AssistantWorkspace 挂载时注册（调它自己的 onNewSession，含草稿保护 / 中断确认），
 * ExpertChip / ExpertPicker 只负责确认框，不直接依赖宿主组件。
 */
export type NewTaskRunner = () => Promise<boolean> | boolean;
let newTaskRunners: NewTaskRunner[] = [];

/** 测试用：清空专家相关内存态（pending / 选中 / 会话标志 / 新任务回调），并同步清空专家团态 */
export function resetExpertBridge(): void {
  pendingExpert = null;
  pendingExpertAt = 0;
  selectedExpert.value = null;
  expertInConversation.value = false;
  newTaskRunners = [];
  resetTeamBridge();
}

export function registerNewTaskRunner(fn: NewTaskRunner): () => void {
  newTaskRunners.push(fn);
  return () => {
    newTaskRunners = newTaskRunners.filter((x) => x !== fn);
  };
}

export function runNewTask(): Promise<boolean> {
  const list = [...newTaskRunners].reverse();
  return (async () => {
    for (const fn of list) {
      try {
        if (await fn()) {
          return true;
        }
      } catch {
        /* 单个宿主失败继续试下一个 */
      }
    }
    return false;
  })();
}
