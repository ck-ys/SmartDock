/**
 * 设置页「沙箱环境」管理员只读资源摘要（2026-12-17 三张板并行 · Q2-1 / Q5-1 / 07 STEP 3）。
 *
 * - 读取 GET /assistant/runtime/sandbox/config，字段与后端 AssistantSandboxVo.ConfigVo 逐字一致；
 * - 只读展示已返回的核心项：CPU 核数 / 内存 MiB / 磁盘上限（不编造超时等后端没有的字段）；
 * - 缺核心字段或接口失败统一返回「暂时读不到资源参数」，不套默认值、不阻塞状态卡与试跑；
 * - 仅管理员视图调用（getSandboxConfig 对非平台管理员可能返回 403，非管理员分支不得调用）。
 */
import type { SandboxConfigVo } from '@/api/smartdock/assistant/runtime';

export const RESOURCE_SUMMARY_UNAVAILABLE = '暂时读不到资源参数';

/** 后端 diskNote 带开发黑话（watchdog / 非硬配额 / issue 号），展示层统一换成人话（WS-07） */
export const DISK_NOTE_HUMAN = '以上是软上限：容器环境可能另有更严的限制。';

export interface SandboxResourceSummaryItem {
  key: 'cpu' | 'memory' | 'disk';
  label: string;
  value: string;
}

export interface SandboxResourceSummaryView {
  ok: boolean;
  items: SandboxResourceSummaryItem[];
  diskNote: string;
  appliesToNewOnly: boolean;
  error: string;
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === 'object' && !Array.isArray(v);
}

function unwrapData(raw: unknown): unknown {
  let cur = raw;
  for (let i = 0; i < 2; i += 1) {
    if (isRecord(cur) && 'data' in cur && cur.data !== undefined) cur = cur.data;
    else break;
  }
  return cur;
}

function toFiniteNumber(v: unknown): number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() && Number.isFinite(Number(v))) return Number(v);
  return null;
}

function emptySummary(): SandboxResourceSummaryView {
  return {
    ok: false,
    items: [],
    diskNote: '',
    appliesToNewOnly: false,
    error: RESOURCE_SUMMARY_UNAVAILABLE
  };
}

/** 解析资源摘要；缺任一核心字段即视为读不到（不用默认值冒充后端已返回） */
export function parseSandboxResourceSummary(raw: unknown): SandboxResourceSummaryView {
  let cur = unwrapData(raw);
  if (isRecord(cur) && isRecord(cur.config)) cur = cur.config;
  if (!isRecord(cur)) return emptySummary();
  const cpu = toFiniteNumber(cur.cpu);
  const memoryMiB = toFiniteNumber(cur.memoryMiB);
  const diskWatchdogMiB = toFiniteNumber(cur.diskWatchdogMiB);
  if (cpu == null || memoryMiB == null || diskWatchdogMiB == null) return emptySummary();
  return {
    ok: true,
    items: [
      { key: 'cpu', label: 'CPU 核数', value: `${cpu} 核` },
      { key: 'memory', label: '内存', value: `${memoryMiB} MiB` },
      { key: 'disk', label: '磁盘上限', value: `${diskWatchdogMiB} MiB` }
    ],
    diskNote: typeof cur.diskNote === 'string' && cur.diskNote.trim() ? DISK_NOTE_HUMAN : '',
    appliesToNewOnly: cur.appliesToNewSandboxesOnly === true,
    error: ''
  };
}

/**
 * 读只读资源摘要；任何失败都收敛成「暂时读不到资源参数」，由页面给重试。
 * 请求走现有 runtime.ts 的 getSandboxConfig 封装（动态载入：单测环境没有浏览器对象，
 * 模块顶层不拉起 request 依赖链）。
 */
export async function fetchSandboxResourceSummary(): Promise<SandboxResourceSummaryView> {
  try {
    const { getSandboxConfig } = await import('@/api/smartdock/assistant/runtime');
    const raw: SandboxConfigVo = await getSandboxConfig();
    return parseSandboxResourceSummary(raw);
  } catch {
    return emptySummary();
  }
}
