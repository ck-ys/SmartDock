import type { ModuleKey } from '@/api/smartdock/module';

/**
 * 业务模块静态文案（工单 F1 §5）：展示名、副标题、能力数字、可选集成、关闭后说明。
 * 放在模块域目录下：目录页（views）和全站内联空态（components）都要读，谁也不用反过来依赖谁。
 * 图标名必须已在 src/components/Assistant/icons.ts 里。
 *
 * 数字怎么来的（2026-12-14 主审回源，测试库 smartdock_pivot_test 与正式库 smartdock_shots 两边一致）：
 * - pages  = 基线里带本模块标签的页面菜单（menu_type = C）个数：7 / 5 / 7 / 4 / 1，共 24。
 *            拍板页调研期的「画像 5 页 / 风控 8 页 / 任务 5 页」是旧口径：画像把挂在别的目录下的
 *            「合规中心」「引擎运维」漏算了，任务的「我的消息」已经挪进核心。新增或挪动业务页面时连这里一起改。
 * - tools  = 助手业务工具（BizToolProvider 声明数）：画像 4 + 分析 6、任务 4；其余三个模块没有。
 * - scheduledJobs = 模块关闭时按租户跳过的定时任务：画像 5、计费 3。
 * - tables = 表归属：画像 34、计费 9（另有 8 张 AI 基础设施表属于核心）、风控 8、任务 7、文件安全 3。
 */
export const MODULE_ORDER: ModuleKey[] = ['profile', 'billing', 'risk', 'mission', 'file_security'];

export interface ModuleOptionalIntegration {
  moduleKey: ModuleKey;
  /** 缺了会怎样（一句话） */
  effect: string;
}

export interface ModuleMeta {
  moduleKey: ModuleKey;
  /** 展示名（目录页 / 弹框 / 抽屉） */
  label: string;
  /** 短名（申请话术、恢复弹框小标签） */
  shortLabel: string;
  /** 左栏「已打开」用的短名 */
  navLabel: string;
  /** 名称下一句：默认关闭 · N 张表 · N 个页面 */
  subtitle: string;
  /** 内联空态的一句话 */
  summary: string;
  /** 文件安全专用：模块关着时补充的一句 */
  disabledNote?: string;
  /** IconSpan 图标名 */
  icon: string;
  pages: number;
  tools: number;
  scheduledJobs: number;
  tables: number;
  /** 硬依赖（与后端 ModuleVo.dependsOn 同口径） */
  dependsOn: ModuleKey[];
  /** 可选集成：缺了只降级，不阻止开启 */
  optionalIntegrations: ModuleOptionalIntegration[];
  /** 目录表「说明」列 / 关闭后说明 */
  closeDesc: string;
  /** 关闭全部弹框里的小标签；空串=不显示 */
  closeNote: string;
  /** 详情抽屉「数据」那行 */
  retention: string;
}

export const MODULE_META: Record<ModuleKey, ModuleMeta> = {
  profile: {
    moduleKey: 'profile',
    label: '用户画像与分析',
    shortLabel: '画像',
    navLabel: '画像与分析',
    subtitle: '默认关闭 · 34 张表 · 7 个页面',
    summary: '用户画像、行为分析与分群都在这个模块里。',
    icon: 'user',
    pages: 7,
    tools: 10,
    scheduledJobs: 5,
    tables: 34,
    dependsOn: [],
    optionalIntegrations: [{ moduleKey: 'mission', effect: '站内触达 / 导出通知发不出去' }],
    closeDesc: '打开后出现「画像」菜单；关闭后保留期清理暂停',
    closeNote: '保留期清理暂停',
    retention: '34 张表；关闭不删表、不删授权；保留期清理暂停'
  },
  billing: {
    moduleKey: 'billing',
    label: '账户与账单',
    shortLabel: '计费',
    navLabel: '账户与账单',
    subtitle: '默认关闭 · 9 张业务表 · 5 个页面',
    summary: '钱包、积分、套餐和账单都在这个模块里。',
    icon: 'credit-card',
    pages: 5,
    tools: 0,
    scheduledJobs: 3,
    tables: 9,
    dependsOn: [],
    optionalIntegrations: [{ moduleKey: 'mission', effect: '钱包告警只落日志' }],
    closeDesc: '关闭后钱包页与账单隐藏，账单数据保留；用量照记、不扣费',
    closeNote: '用量照记·计费暂停',
    retention: '9 张业务表（另有 8 张 AI 基础设施表属于核心，不随开关）；关闭不删表、不删授权'
  },
  risk: {
    moduleKey: 'risk',
    label: '风控中心',
    shortLabel: '风控',
    navLabel: '风控中心',
    subtitle: '默认关闭 · 8 张表 · 7 个页面',
    summary: '风控规则和拦截记录都在这个模块里。',
    icon: 'warn',
    pages: 7,
    tools: 0,
    scheduledJobs: 0,
    tables: 8,
    dependsOn: [],
    optionalIntegrations: [{ moduleKey: 'profile', effect: '行为埋点不写' }],
    closeDesc: '关闭后风控菜单消失，规则数据保留',
    closeNote: '',
    retention: '8 张表；关闭不删表、不删授权'
  },
  mission: {
    moduleKey: 'mission',
    label: '任务中心',
    shortLabel: '任务',
    navLabel: '任务中心',
    subtitle: '默认关闭 · 7 张表 · 4 个页面 · 需要先开画像',
    summary: '派任务、交任务、审核都在这个模块里。',
    icon: 'check-circle',
    pages: 4,
    tools: 4,
    scheduledJobs: 0,
    tables: 7,
    dependsOn: ['profile'],
    optionalIntegrations: [],
    closeDesc: '关闭后任务入口消失，依赖画像',
    closeNote: '硬依赖画像',
    retention: '7 张表；关闭不删表、不删授权'
  },
  file_security: {
    moduleKey: 'file_security',
    label: '文件安全',
    shortLabel: '文件安全',
    navLabel: '文件安全',
    subtitle: '默认关闭 · 3 张表 · 1 个页面 · 需要先开风控',
    summary: '上传下载的安全审查在这个模块里。',
    disabledNote: '管理页已隐藏；上传 / 下载的审查闸仍然生效。',
    icon: 'file',
    pages: 1,
    tools: 0,
    scheduledJobs: 0,
    tables: 3,
    dependsOn: ['risk'],
    optionalIntegrations: [{ moduleKey: 'mission', effect: '审核人探针、驳回通知不送达' }],
    closeDesc: '关闭后管理页隐藏；审查闸与最小收件箱仍生效',
    closeNote: '先关：审查闸仍生效',
    retention: '3 张表；关闭不删表、不删授权；关闭后上传 / 下载的审查闸仍然生效'
  }
};

export const MODULE_LABELS: Record<ModuleKey, string> = {
  profile: '用户画像与分析',
  billing: '账户与账单',
  risk: '风控中心',
  mission: '任务中心',
  file_security: '文件安全'
};

/** 按 key 取 meta；未知 key 返回 null（后端新增模块时前端不炸） */
export function moduleMetaOf(key: string | null | undefined): ModuleMeta | null {
  if (!key) return null;
  return (MODULE_META as Record<string, ModuleMeta>)[key] ?? null;
}

/** 副标题跟随状态换第一个词（默认关闭 → 已打开），数字不动 */
export function subtitleFor(meta: ModuleMeta, enabled: boolean): string {
  if (!meta) return '';
  return enabled ? meta.subtitle.replace(/^默认关闭/, '已打开') : meta.subtitle;
}

/** 成员复制给 owner 的申请话术 */
export function requestText(label: string): string {
  return `你好，想申请打开「${label}」模块，用来……`;
}
