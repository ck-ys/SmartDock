/**
 * 运行与存储页重做纯函数（2026-12-17 三张板并行 Q4-1 / Q6-1）。
 *
 * - 加固清单三组：已通过 / 未过·已知限制（sandbox-net / sandbox-readonly 且 ok=false）/ 待处理；
 * - 顶部健康概览：可用 / 未开启 / 异常一句话 + 最近检测时间 + 通过数与未过数（已知限制单独说明）；
 * - 页签与旧链接兼容：#adm-storage 或旧 ?tab=files 落「存储与转换」。
 */
import type { RuntimeHardeningVo, RuntimeVo } from '@/api/smartdock/assistant/runtime';

export const KNOWN_LIMIT_HARDENING_KEYS = ['sandbox-net', 'sandbox-readonly'] as const;

const KNOWN_LIMIT_SET = new Set<string>(KNOWN_LIMIT_HARDENING_KEYS);

export type HardeningGroupKey = 'passed' | 'known' | 'pending';

export interface HardeningChecklistGroup {
  key: HardeningGroupKey;
  label: string;
  tone: 'ok' | 'muted' | 'bad';
  rows: RuntimeHardeningVo[];
  note?: string;
  /** 本组里 measured===false（没量）的行数：页面标「没测」，不冒充通过或失败 */
  unmeasuredCount: number;
}

/**
 * 加固清单三组（契约 §1-A-5 / Q6-1）：
 * ok=true → 已通过；key 为 sandbox-net / sandbox-readonly 且 ok=false → 未过·已知限制；其余 ok=false → 待处理。
 * measured===false（没量）不冒充通过或失败：统一放待处理组，行上标「没测」与中性「–」，
 * 页面与计数单独列「没测 N」，不计入已通过 / 未过 / 待处理。
 * 未过项全部如实保留，不隐藏；已知限制用中性样式并在说明里写清不影响运行。
 */
export function groupHardeningChecklist(list: RuntimeHardeningVo[] | null | undefined): HardeningChecklistGroup[] {
  const passed: RuntimeHardeningVo[] = [];
  const known: RuntimeHardeningVo[] = [];
  const pending: RuntimeHardeningVo[] = [];
  for (const h of list ?? []) {
    if (h.measured === false) pending.push(h);
    else if (h.ok) passed.push(h);
    else if (KNOWN_LIMIT_SET.has(h.key)) known.push(h);
    else pending.push(h);
  }
  return [
    { key: 'passed', label: '已通过', tone: 'ok', rows: passed, unmeasuredCount: 0 },
    {
      key: 'known',
      label: '未过·已知限制',
      tone: 'muted',
      rows: known,
      note: 'OpenSandbox 路线当前不支持断网与只读根目录，这两条不影响运行；脚本仍受命令白名单限制，只挂本会话文件夹。',
      unmeasuredCount: 0
    },
    {
      key: 'pending',
      label: '待处理',
      tone: 'bad',
      rows: pending,
      unmeasuredCount: pending.filter((h) => h.measured === false).length
    }
  ];
}

export type RuntimeOverviewTone = 'ok' | 'warn' | 'bad' | 'muted' | 'info';

export interface RuntimeOverviewInput {
  loading?: boolean;
  error?: boolean;
  stale?: boolean;
}

export interface RuntimeOverviewView {
  tone: RuntimeOverviewTone;
  headline: string;
  summary: string;
  lastCheckText: string;
  countsText: string;
  passedCount: number;
  knownCount: number;
  pendingCount: number;
  /** measured===false 的行数：不冒充通过或失败，单独列出「没测」 */
  unmeasuredCount: number;
  totalCount: number;
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

export function formatOverviewTime(timestamp: number | null | undefined): string {
  if (timestamp == null || !Number.isFinite(Number(timestamp))) return '尚未检测';
  const d = new Date(Number(timestamp));
  if (Number.isNaN(d.getTime())) return '尚未检测';
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

export function buildRuntimeOverview(
  rt: RuntimeVo | null | undefined,
  opts: RuntimeOverviewInput = {}
): RuntimeOverviewView {
  const groups = groupHardeningChecklist(rt?.hardening);
  const allRows = groups.flatMap((g) => g.rows);
  const passedCount = groups[0].rows.length;
  const knownCount = groups[1].rows.length;
  const unmeasuredCount = groups[2].unmeasuredCount;
  const pendingCount = groups[2].rows.length - unmeasuredCount;
  const totalCount = allRows.length;
  const countsText =
    !rt || totalCount === 0
      ? '还没有加固检测数据'
      : `加固 ${totalCount} 项 · 已通过 ${passedCount} · 未过 ${knownCount + pendingCount}${
          knownCount ? `（其中已知限制 ${knownCount}）` : ''
        }${pendingCount ? ` · 待处理 ${pendingCount}` : ''}${unmeasuredCount ? ` · 没测 ${unmeasuredCount}` : ''}`;

  const lastCheckText = formatOverviewTime(rt?.lastCheckAt);

  let tone: RuntimeOverviewTone = 'muted';
  let headline = '还没检测过';
  let summary = '还没拿到运行环境检测结果，点「重新检测」跑一次。';

  if (opts.loading && !rt) {
    tone = 'info';
    headline = '正在检测';
    summary = '正在读取运行环境检测结果…';
  } else if (opts.error) {
    tone = 'bad';
    headline = '读取失败';
    summary = '没拿到检测结果；上一次的结论不能当成刚测的。';
  } else if (rt) {
    if (!rt.enabled) {
      tone = 'muted';
      headline = '未开启';
      summary = '运行环境总开关未开启；打开后才能运行脚本。';
    } else if (rt.ready) {
      tone = 'ok';
      headline = '可用';
      summary = rt.statusText?.trim() || '运行正常';
    } else {
      tone = 'bad';
      headline = '异常';
      summary = rt.statusText?.trim() || '运行环境检测未通过';
    }
  }

  return {
    tone,
    headline,
    summary,
    lastCheckText,
    countsText,
    passedCount,
    knownCount,
    pendingCount,
    unmeasuredCount,
    totalCount
  };
}

export type RuntimeSubTab = 'runtime' | 'storage';

/** 旧链接兼容：?tab=files（resolveAdminTab 给出 section=storage）/ #adm-storage / ?sub=storage 都落存储页签 */
export function resolveRuntimeSubTab(input: {
  section?: string;
  hash?: string;
  query?: Record<string, unknown>;
}): RuntimeSubTab {
  if (input.section === 'storage') return 'storage';
  if (input.hash === '#adm-storage') return 'storage';
  const sub = String(input.query?.sub ?? '').trim();
  if (sub === 'storage') return 'storage';
  return 'runtime';
}
