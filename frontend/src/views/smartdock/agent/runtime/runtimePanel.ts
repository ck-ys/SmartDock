/**
 * 设置壳「环境与运行」Q17 纯函数：
 * - 固定后端契约 config / metrics 的兼容解析（字段名与契约逐字一致优先，兼容轻微别名）
 * - 保存校验、5 秒轮询开关、失败保留上次值、降级只读开关
 * - 不依赖 Vue / DOM；组件只负责渲染与定时器
 */

export interface SandboxConfig {
  cpu: number;
  memoryMiB: number;
  diskWatchdogMiB: number;
}

export const DEFAULT_SANDBOX_CONFIG: SandboxConfig = {
  cpu: 1,
  memoryMiB: 512,
  diskWatchdogMiB: 1024
};

export const SANDBOX_LIMITS = {
  cpu: { min: 1, max: 64 },
  memoryMiB: { min: 128, max: 65536 },
  diskWatchdogMiB: { min: 128, max: 1048576 }
} as const;

export const METRICS_POLL_INTERVAL_MS = 5000;
export const RUNTIME_BACKEND_PATH = '/ai/assistant-admin?tab=runtime';
export const RUNTIME_LOG_PATH = '/ai/assistant-audit';

export interface SandboxMetricItem {
  sandboxId: string;
  jobId: string;
  kind: string;
  cpuCount: number | null;
  cpuUsedPercentage: number | null;
  memoryTotalInMiB: number | null;
  memoryUsedInMiB: number | null;
  timestamp: string | number | null;
  diskUsedMiB: number | null;
  diskLimitMiB: number | null;
  diskSource: string;
  diskLimitNote: string;
  error: string;
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === 'object' && !Array.isArray(v);
}

function unwrapData(raw: unknown): unknown {
  let cur = raw;
  for (let i = 0; i < 2; i += 1) {
    if (isRecord(cur) && 'data' in cur && cur.data !== undefined) {
      cur = cur.data;
    } else {
      break;
    }
  }
  return cur;
}

function firstValue(record: Record<string, unknown>, keys: string[]): unknown {
  for (const key of keys) {
    const v = record[key];
    if (v !== undefined && v !== null && v !== '') return v;
  }
  return undefined;
}

/** 解析带可选单位后缀的数字（Ki/KiB -> /1024；Mi/MiB/MB -> MB；Gi/GiB/GB -> *1024） */
function parseSizeMiB(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null;
  if (typeof value !== 'string') return null;
  const s = value.trim();
  if (!s) return null;
  const m = s.match(/^(-?\d+(?:\.\d+)?)\s*(ki|kib|mi|mib|mb|gi|gib|gb)?$/i);
  if (!m) {
    const n = Number(s);
    return Number.isFinite(n) ? n : null;
  }
  const n = Number(m[1]);
  const unit = (m[2] || '').toLowerCase();
  if (unit === 'gi' || unit === 'gib' || unit === 'gb') return n * 1024;
  if (unit === 'ki' || unit === 'kib') return n / 1024;
  return n;
}

function parseNumber(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null;
  if (typeof value === 'string') {
    const s = value.trim();
    if (!s) return null;
    const n = Number(s);
    return Number.isFinite(n) ? n : null;
  }
  return null;
}

/** 固定契约 {cpu,memoryMiB,diskWatchdogMiB}；兼容 data 包装、config 嵌套与常见别名 */
export function normalizeSandboxConfig(raw: unknown): SandboxConfig {
  let cur = unwrapData(raw);
  if (isRecord(cur) && isRecord(cur.config)) cur = cur.config;
  if (!isRecord(cur)) return { ...DEFAULT_SANDBOX_CONFIG };
  const cpu =
    parseNumber(firstValue(cur, ['cpu', 'cpuCores', 'cpuCoresLimit', 'cpuCount'])) ?? DEFAULT_SANDBOX_CONFIG.cpu;
  const memory =
    parseSizeMiB(firstValue(cur, ['memoryMiB', 'memoryLimitMiB', 'memory', 'memoryMb', 'memorySizeMiB'])) ??
    DEFAULT_SANDBOX_CONFIG.memoryMiB;
  const disk =
    parseSizeMiB(
      firstValue(cur, [
        'diskWatchdogMiB',
        'diskSoftLimitMiB',
        'workspaceDiskMiB',
        'scriptDiskLimitMb',
        'diskLimitMiB',
        'diskMiB'
      ])
    ) ?? DEFAULT_SANDBOX_CONFIG.diskWatchdogMiB;
  return { cpu, memoryMiB: memory, diskWatchdogMiB: disk };
}

export function validateSandboxConfig(input: {
  cpu?: unknown;
  memoryMiB?: unknown;
  diskWatchdogMiB?: unknown;
}): { ok: boolean; errors: string[]; value: SandboxConfig } {
  const errors: string[] = [];
  const cpu = parseNumber(input.cpu);
  const memory = parseSizeMiB(input.memoryMiB);
  const disk = parseSizeMiB(input.diskWatchdogMiB);

  if (cpu == null || !Number.isInteger(cpu) || cpu < SANDBOX_LIMITS.cpu.min || cpu > SANDBOX_LIMITS.cpu.max) {
    errors.push(`CPU 需为 ${SANDBOX_LIMITS.cpu.min}–${SANDBOX_LIMITS.cpu.max} 的整数（核）`);
  }
  if (
    memory == null ||
    memory < SANDBOX_LIMITS.memoryMiB.min ||
    memory > SANDBOX_LIMITS.memoryMiB.max
  ) {
    errors.push(`内存需在 ${SANDBOX_LIMITS.memoryMiB.min}–${SANDBOX_LIMITS.memoryMiB.max} MiB 之间`);
  }
  if (
    disk == null ||
    disk < SANDBOX_LIMITS.diskWatchdogMiB.min ||
    disk > SANDBOX_LIMITS.diskWatchdogMiB.max
  ) {
    errors.push(`磁盘软上限需在 ${SANDBOX_LIMITS.diskWatchdogMiB.min}–${SANDBOX_LIMITS.diskWatchdogMiB.max} MiB 之间`);
  }

  return {
    ok: errors.length === 0,
    errors,
    value: {
      cpu: cpu ?? DEFAULT_SANDBOX_CONFIG.cpu,
      memoryMiB: memory ?? DEFAULT_SANDBOX_CONFIG.memoryMiB,
      diskWatchdogMiB: disk ?? DEFAULT_SANDBOX_CONFIG.diskWatchdogMiB
    }
  };
}

function normalizeMetricItem(raw: Record<string, unknown>, index: number): SandboxMetricItem | null {
  const inner = isRecord(raw.metrics) ? { ...raw, ...raw.metrics } : raw;
  const idValue = firstValue(inner, ['sandboxId', 'id', 'name', 'sandboxName']);
  const sandboxId = idValue != null && String(idValue).trim() ? String(idValue).trim() : `sandbox-${index + 1}`;
  const jobIdRaw = firstValue(inner, ['jobId']);
  const jobId = jobIdRaw != null ? String(jobIdRaw) : '';
  const kindRaw = firstValue(inner, ['kind']);
  const kind = kindRaw != null ? String(kindRaw) : '';

  const cpuCount = parseNumber(firstValue(inner, ['cpuCount', 'cpuCores', 'cpu']));
  const cpuUsed = parseNumber(
    firstValue(inner, ['cpuUsedPercentage', 'cpuPercent', 'cpuUsagePercent', 'cpuUsedPercent'])
  );
  const memTotal = parseSizeMiB(
    firstValue(inner, ['memoryTotalInMiB', 'memoryTotalMiB', 'memoryTotal'])
  );
  const memUsed = parseSizeMiB(firstValue(inner, ['memoryUsedInMiB', 'memoryUsedMiB', 'memoryUsed']));
  const diskUsed = parseSizeMiB(firstValue(inner, ['diskUsedMiB', 'diskUsedMb', 'diskUsed']));
  const diskLimit = parseSizeMiB(firstValue(inner, ['diskLimitMiB', 'diskLimitMb', 'diskLimit']));
  const diskSourceRaw = firstValue(inner, ['diskSource', 'diskSourceLabel']);
  const diskSource = diskSourceRaw != null ? String(diskSourceRaw) : '';
  const diskLimitNoteRaw = firstValue(inner, ['diskLimitNote']);
  const diskLimitNote = diskLimitNoteRaw != null ? String(diskLimitNoteRaw) : '';
  const errorRaw = firstValue(inner, ['error', 'message']);
  const error = typeof errorRaw === 'string' ? errorRaw.trim() : '';

  const tsRaw = firstValue(inner, ['timestamp', 'sampledAt', 'time']);
  const timestamp =
    typeof tsRaw === 'number' || typeof tsRaw === 'string' ? tsRaw : null;

  const hasAny =
    cpuCount != null ||
    cpuUsed != null ||
    memTotal != null ||
    memUsed != null ||
    diskUsed != null ||
    diskLimit != null ||
    timestamp != null ||
    error !== '';
  if (!hasAny) return null;

  return {
    sandboxId,
    jobId,
    kind,
    cpuCount,
    cpuUsedPercentage: cpuUsed,
    memoryTotalInMiB: memTotal,
    memoryUsedInMiB: memUsed,
    timestamp,
    diskUsedMiB: diskUsed,
    diskLimitMiB: diskLimit,
    diskSource,
    diskLimitNote,
    error
  };
}

export interface SandboxMetricsState {
  items: SandboxMetricItem[];
  /** 顶层结构化错误（未配置沙箱 / 整体采样失败）；空串表示整体采样成功 */
  error: string;
  configured: boolean;
  available: boolean;
}

/** 固定契约解析：保留顶层 error/configured/available 与单台 error，不再降级成「无运行沙箱」 */
export function parseSandboxMetrics(raw: unknown): SandboxMetricsState {
  const payload = unwrapData(raw);
  let list: unknown[] = [];
  let topError = '';
  let configured = true;
  let available = true;
  if (Array.isArray(payload)) {
    list = payload;
  } else if (isRecord(payload)) {
    if (payload.configured === false) configured = false;
    if (payload.available === false) available = false;
    const errRaw = payload.error;
    if (typeof errRaw === 'string' && errRaw.trim()) {
      topError = errRaw.trim();
    } else if (!available) {
      topError = configured ? '实时指标当前不可用' : '未配置沙箱服务，实时指标不可用';
    }
    const collection = firstValue(payload, ['items', 'sandboxes', 'list', 'rows', 'metrics']);
    if (Array.isArray(collection)) list = collection;
    else if (isRecord(collection)) list = [collection];
    else if (collection === undefined) {
      // 只有 error/available 的纯错误响应不是一条指标
      list = topError ? [] : [payload];
    } else list = [];
  }
  const items: SandboxMetricItem[] = [];
  for (let i = 0; i < list.length; i += 1) {
    const item = list[i];
    if (!isRecord(item)) continue;
    const normalized = normalizeMetricItem(item, i);
    if (normalized) items.push(normalized);
  }
  return { items, error: topError, configured, available };
}

/** 固定契约单条或列表；兼容 data 包装 / items / sandboxes / list 与轻微字段别名 */
export function normalizeSandboxMetrics(raw: unknown): SandboxMetricItem[] {
  return parseSandboxMetrics(raw).items;
}

export function metricsErrorMessage(error: unknown): string {
  if (error instanceof Error && error.message) return error.message;
  if (typeof error === 'string' && error.trim()) return error;
  if (isRecord(error)) {
    const m = error.message ?? error.msg;
    if (typeof m === 'string' && m.trim()) return m;
  }
  return '实时监控获取失败';
}

/** 失败时保留上次值并显示错误，不清零成 0 */
export function applyMetricsFailure(
  previous: SandboxMetricItem[],
  error: unknown
): { items: SandboxMetricItem[]; error: string } {
  return {
    items: previous.map((item) => ({ ...item })),
    error: metricsErrorMessage(error)
  };
}

/** 页面隐藏或失焦暂停轮询；可见且聚焦才轮询 */
export function shouldPollMetrics(input: { hidden?: boolean; focused?: boolean }): boolean {
  if (input.hidden === true) return false;
  if (input.focused === false) return false;
  return true;
}

/**
 * 抽取超 2 天降级只读：显式 prop 或 VITE_RUNTIME_PANEL_DEGRADED 功能开关。
 * 注意：没有后端自动判据（不会按抽取时长自动降级），只能由运维在 .env 手动置 true/1；
 * frontend 暂无 .env.example，开关说明见 src/types/env.d.ts。
 */
export function resolveRuntimeDegraded(propValue?: boolean, envValue?: unknown): boolean {
  if (propValue === true) return true;
  if (envValue === true) return true;
  if (typeof envValue === 'string') {
    const v = envValue.trim().toLowerCase();
    return v === 'true' || v === '1';
  }
  return false;
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

export function formatMetricTime(timestamp: string | number | null | undefined): string {
  if (timestamp == null || timestamp === '') return '—';
  let ms: number;
  if (typeof timestamp === 'number') {
    ms = timestamp < 1e11 ? timestamp * 1000 : timestamp;
  } else {
    ms = Date.parse(timestamp);
  }
  if (!Number.isFinite(ms)) return '—';
  const d = new Date(ms);
  if (Number.isNaN(d.getTime())) return '—';
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`;
}

export function formatMiB(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  return `${Number(value)} MiB`;
}

export function formatPercent(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  return `${Number(value)}%`;
}

/** 磁盘采样来源展示：后端原值 workspace-watchdog-sample 属内部词，展示层换成人话（WS-07） */
export function diskSourceText(source: string | null | undefined): string {
  const s = String(source ?? '').trim();
  if (!s) return '';
  return /watchdog/i.test(s) ? '工作区定时采样' : s;
}
