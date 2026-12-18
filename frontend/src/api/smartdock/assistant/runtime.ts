/**
 * 运行环境（第二道门）管理接口（写文件总板 v1.2 Q4-1 / Q5-1 / Q15-1，2026-12-06）。
 *
 * 权限 smartdock:assistant:runtime 只授超级管理员；普通用户调这个接口会 403，
 * 页签本身也不渲染（见 admin/index.vue 的 canRuntime）。请求 silent：管理页自己显示错误，不弹全局红条。
 */
import request from '@/utils/request';

export interface RuntimeStepVo {
  key: string;
  label: string;
  ok: boolean;
  /** 外面那句人话 */
  detail: string;
  /** Java / Docker 的原始报错（波 A 第 12 件）：页面收进「查看原因」折叠；通过时为 null */
  reason: string | null;
}

export interface RuntimeInstallVo {
  os: string;
  command: string;
}

/** 两栏里的一行（20261208-runenv 契约 3.3）：state 决定行首字形 pass ✓ / fail ✗ / skip – / plain 无 */
export interface RuntimeRowVo {
  key: string;
  label: string;
  /** 值本身是人话句子（如「在跑（socket 正常）」），后端拼好，前端只摆 */
  value: string;
  state: 'pass' | 'fail' | 'skip' | 'plain';
}

/** 沙箱路线的一栏（key：host = 沙箱服务 / process = 这个服务进程）；本地路线不下发（null） */
export interface RuntimeLayerVo {
  key: string;
  title: string;
  badge: string;
  /** 徽章配色：ok 绿 / warn 黄 / bad 红 / muted 灰 */
  tone: 'ok' | 'warn' | 'bad' | 'muted';
  note: string;
  rows: RuntimeRowVo[];
}

/** 缺件（R9，20261208-runenv 契约 3.3）：count >= 1 时页面画缺件卡与「已经能用的」卡；没有或缺不了 null */
export interface RuntimeMissingVo {
  count: number;
  /** 缺件卡的说明（如「都是装进「工具镜像」，不动宿主机。」） */
  note: string;
  /** 缺的每一样：label = 名字，value = 缺了会怎样 */
  missing: RuntimeRowVo[];
  /** 已经能用的工具名（照 m9a 一行摆出） */
  readyTools: string[];
  /** 管理员在宿主机上跑的那一条命令（可复制） */
  command: string;
  /** 方框下面那句（如「管理员在服务器的 deploy/ 目录跑这一行，再点「重新检测」。」） */
  commandNote: string;
}

/** 加固清单一行（Q11 案 1 / 验收 A26–A27） */
export interface RuntimeHardeningVo {
  key: string;
  label: string;
  ok: boolean;
  detail: string;
  /**
   * 是否真量过（20261208-runenv 裁定 1）：false = 没量，页面画 –（弱化色），不冒充通过也不冒充失败；
   * 旧后端没这个字段 → 按 ok 画，跟今天一致。
   */
  measured?: boolean;
}

export interface RuntimeVo {
  enabled: boolean;
  ready: boolean;
  status: string;
  statusText: string;
  lastCheckAt: number | null;
  /**
   * 这一趟体检的编号（波 A 第 36 件）：本进程每记下一次结论就换一个；null = 页面上的结果来自上一个进程
   * （后端重启后还没测过），页面要标「上次检测于 …」，不能把旧结论当成刚测的。
   */
  runId: string | null;
  steps: RuntimeStepVo[];
  hint: string | null;
  /**
   * 提示的种类（hint 非空时才有）：socket = 没有控制通道，要加两行；path = 会话文件夹目录在宿主机上不是
   * 同一个位置（本地路线），要加一行；sandbox = 叫不到沙箱服务（OpenSandbox）；image = 工具镜像不在服务器上；
   * digest = 镜像没按 digest 钉死；volume = 会话文件夹在宿主机上的位置没配 / 不在沙箱服务的允许清单里。
   */
  hintKind: 'socket' | 'path' | 'sandbox' | 'image' | 'digest' | 'volume' | null;
  /**
   * 「复制这两行 / 复制这一行」复制的内容：只有要加的那几行，不带说明（和 hint 同出同没）。
   * 2026-12-06 加：以前页面把整段 hint 放进方框、复制按钮也复制它，粘进编排文件的是 5 行说明文字。
   */
  hintLines: string | null;
  installs: RuntimeInstallVo[];
  docsHint: string;
  hardening: RuntimeHardeningVo[];
  /**
   * 路线（20261208-runenv 契约 3.1 / 裁定 11；20261209 STEP 3 换沙箱）：sandbox = 走沙箱服务，页面画两栏新布局；
   * local = 本机直连 Docker，页面画现有布局。旧后端没这个字段 → 按本地路线画，前端不在本地猜。
   */
  route?: 'sandbox' | 'local' | null;
  /** 沙箱路线的两栏（host / process）；本地路线 null */
  layers?: RuntimeLayerVo[] | null;
  /** 缺件（R9）；没有或缺不了 null */
  missing?: RuntimeMissingVo | null;
}

export function getRuntime(): Promise<RuntimeVo> {
  return request({
    url: '/assistant/admin/runtime',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => r?.data as RuntimeVo);
}

/** 打开开关＝先跑三步，全绿才落库为开 */
export function toggleRuntime(enabled: boolean): Promise<RuntimeVo> {
  return request({
    url: '/assistant/admin/runtime/toggle',
    method: 'post',
    data: { enabled },
    // 三步体检最坏要几十秒（docker info 10s + 两次小房间各 20s ＋ 收尾），默认 50s 会先报网络错误
    timeout: 120000,
    custom: { silent: true }
  }).then((r: any) => r?.data as RuntimeVo);
}

/** 重新检测：不管开没开都跑一遍三步（开着且没过 → 不可用、摘掉「运行脚本」） */
export function checkRuntime(): Promise<RuntimeVo> {
  return request({
    url: '/assistant/admin/runtime/check',
    method: 'post',
    timeout: 120000,
    custom: { silent: true }
  }).then((r: any) => r?.data as RuntimeVo);
}

/**
 * Q17 设置页「环境与运行」沙箱参数与实时指标（固定后端契约）：
 * - GET  /assistant/runtime/sandbox/config
 * - POST /assistant/runtime/sandbox/config
 * - GET  /assistant/runtime/sandbox/metrics
 * 运维级接口：后端权限为准（平台超管 / Org 平台管理员可改；Solo / Shared owner 只读）。
 */
export interface SandboxConfigVo {
  cpu: number;
  memoryMiB: number;
  diskWatchdogMiB: number;
  /** 以下为后端 AssistantSandboxVo.ConfigVo 的其余只读字段（与 Java record 逐字一致，可缺省） */
  diskSoftLimit?: boolean;
  diskNote?: string;
  appliesToNewSandboxesOnly?: boolean;
  updatedBy?: number | null;
  updatedAt?: string | number | null;
}

export interface SandboxMetricsVo {
  cpuCount?: number;
  cpuUsedPercentage?: number;
  memoryTotalInMiB?: number;
  memoryUsedInMiB?: number;
  timestamp?: number | string;
  diskUsedMiB?: number;
  diskLimitMiB?: number;
  diskSource?: string;
  diskLimitNote?: string;
  sandboxId?: string;
  jobId?: string;
  kind?: string;
  id?: string;
  /** 单台沙箱采样失败时的结构化人话原因 */
  error?: string | null;
}

export interface SandboxMetricsEnvelope {
  configured?: boolean;
  available?: boolean;
  items?: SandboxMetricsVo[];
  sandboxes?: SandboxMetricsVo[];
  sampledAt?: number | string | null;
  /** 整体采样不可用 / 未配置沙箱服务时的结构化人话原因 */
  error?: string | null;
  data?: SandboxMetricsPayload;
}

export type SandboxMetricsPayload =
  | SandboxMetricsVo
  | SandboxMetricsVo[]
  | SandboxMetricsEnvelope;

export function getSandboxConfig(): Promise<SandboxConfigVo> {
  return request({
    url: '/assistant/runtime/sandbox/config',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxConfigVo);
}

export function saveSandboxConfig(data: SandboxConfigVo): Promise<SandboxConfigVo> {
  return request({
    url: '/assistant/runtime/sandbox/config',
    method: 'post',
    data,
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxConfigVo);
}

export function getSandboxMetrics(): Promise<SandboxMetricsPayload> {
  return request({
    url: '/assistant/runtime/sandbox/metrics',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxMetricsPayload);
}

/**
 * 沙箱状态 / 非破坏性试跑（2026-12-17 三张板并行 · FE-SETTINGS 小样，契约 §1-A）。
 * 字段与后端 AssistantSandboxVo 逐字一致；status 与 trial/recent 沿用
 * smartdock:assistant:runtime + SandboxAccessResolver，member-status 走 smartdock:assistant:use。
 */
export type SandboxStatusState = 'NOT_CONFIGURED' | 'DISABLED' | 'IDLE' | 'RUNNING' | 'ABNORMAL';

export type SandboxReasonCategory = 'NOT_CONFIGURED' | 'SWITCH_OFF' | 'CHECK_FAILED' | 'PROBE_FAILED' | 'NONE';

export interface SandboxStatusVo {
  state: SandboxStatusState;
  stateText: string;
  configured: boolean;
  enabled: boolean;
  ready: boolean;
  lastCheckAt: number | null;
  reasonCategory: SandboxReasonCategory;
  reasonText: string;
}

export interface SandboxTrialRunVo {
  trialId: string;
  ok: boolean;
  exitCode: number | null;
  timedOut: boolean;
  startedAt: number | null;
  durationMs: number | null;
  message: string;
  error: string | null;
  peakCpuPercent: number | null;
  peakMemoryUsedInMiB: number | null;
  diskUsedMiB: number | null;
  diskLimitMiB: number | null;
  route: string;
  destroyed: boolean;
}

export type SandboxMemberState = 'NOT_READY' | 'READY' | 'ABNORMAL';

/** 成员摘要的 reasonCategory 用 DISABLED（与 status 的 SWITCH_OFF 不同，逐字照契约 §1-A） */
export type SandboxMemberReasonCategory = 'NOT_CONFIGURED' | 'DISABLED' | 'CHECK_FAILED' | 'PROBE_FAILED' | 'NONE';

export interface SandboxMemberStatusVo {
  state: SandboxMemberState;
  canRunScripts: boolean;
  reasonCategory: SandboxMemberReasonCategory;
  title: string;
  message: string;
}

export function getSandboxStatus(): Promise<SandboxStatusVo> {
  return request({
    url: '/assistant/runtime/sandbox/status',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxStatusVo);
}

export function runSandboxTrial(): Promise<SandboxTrialRunVo> {
  return request({
    url: '/assistant/runtime/sandbox/trial',
    method: 'post',
    data: {},
    // 临时建沙箱 + 固定脚本约 5 秒 + 销毁；留足余量，失败由页面内联文案承接
    timeout: 60000,
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxTrialRunVo);
}

export function getSandboxTrialRecent(): Promise<SandboxTrialRunVo[]> {
  return request({
    url: '/assistant/runtime/sandbox/trial/recent',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => ((r?.data ?? r) as SandboxTrialRunVo[]) ?? []);
}

export function getSandboxMemberStatus(): Promise<SandboxMemberStatusVo> {
  return request({
    url: '/assistant/runtime/sandbox/member-status',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? r) as SandboxMemberStatusVo);
}
