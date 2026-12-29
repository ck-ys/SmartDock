import type { ModuleBreakerItem, ModuleCatalog, ModuleKey, ModuleRestorePoint, ModuleVo } from '@/api/smartdock/module';
import { MODULE_META, MODULE_ORDER, moduleMetaOf, requestText } from '@/api/smartdock/module/moduleMeta';

// 申请话术全站内联空态也要用，定义挪去了模块域目录；这里转出去，目录页与旧测试的引用不用改
export { requestText };

/** 业务模块默认开关口径：新装库五行 status='1' 全关；老库升级迁移按已有超管/角色菜单授权置开 */
export const MODULE_DEFAULT_DESC = '新装默认全关，老库升级按原有授权开启';

interface RouteLike {
  path: string;
  children?: RouteLike[];
}

function joinRoutePath(parent: string, child: string): string {
  if (child.startsWith('/')) return child.replace(/\/+$/, '') || '/';
  const joined = `${parent.replace(/\/+$/, '')}/${child}`.replace(/\/+/g, '/');
  return joined.replace(/\/+$/, '') || '/';
}

/** 目标路径是否在当前账号已下发的路由树里（同时兼容绝对与相对子路径） */
export function hasReachableRoute(routes: readonly RouteLike[], targetPath: string): boolean {
  const target = String(targetPath || '').split(/[?#]/)[0].replace(/\/+$/, '') || '/';
  if (target === '/' || !target.startsWith('/') || target.includes('*')) return false;
  const walk = (list: readonly RouteLike[], parent: string): boolean =>
    (list || []).some((r) => {
      if (!r || typeof r.path !== 'string' || !r.path) return false;
      const full = joinRoutePath(parent, r.path);
      if (full === target) return true;
      return Array.isArray(r.children) ? walk(r.children, full) : false;
    });
  return walk(routes, '');
}

/** 「去使用」只在模块开着且入口路由当前账号可达时渲染 */
export function canGoUseModule(
  module: Pick<ModuleVo, 'enabled' | 'entryPath'>,
  routes: readonly RouteLike[]
): boolean {
  if (!module.enabled || !module.entryPath) return false;
  return hasReachableRoute(routes, module.entryPath);
}

/**
 * 业务模块目录的纯逻辑（工单 F1 §5）：排序、五个确认框的文案、默认原因、状态徽标。
 * 全部纯函数，可直接单测；不碰 DOM / 路由 / store。
 */
export interface ModuleDialogItem {
  key: ModuleKey;
  label: string;
  note: string;
  /** 恢复弹框里「上次未开」的灰项：不编号、不参与确认数 */
  muted?: boolean;
}

export interface ModuleDialog {
  title: string;
  message: string;
  items: ModuleDialogItem[];
  confirmText: string;
}

/** 关模块顺序：先下游、后上游（文件安全 → 任务 → 风控 → 计费 → 画像） */
const CLOSE_SEQUENCE: ModuleKey[] = ['file_security', 'mission', 'risk', 'billing', 'profile'];

type ModuleListSource = { modules: ModuleVo[] } | null | undefined;

export function closeOrder(keys: ModuleKey[]): ModuleKey[] {
  return CLOSE_SEQUENCE.filter((key) => keys.includes(key));
}

export function openOrder(keys: ModuleKey[]): ModuleKey[] {
  return closeOrder(keys).reverse();
}

function labelOf(key: ModuleKey): string {
  return MODULE_META[key]?.label ?? key;
}

function shortOf(key: ModuleKey): string {
  return MODULE_META[key]?.shortLabel ?? key;
}

function noteOf(key: ModuleKey): string {
  return MODULE_META[key]?.closeNote ?? '';
}

function itemOf(key: ModuleKey, note = ''): ModuleDialogItem {
  return { key, label: labelOf(key), note };
}

function isEnabledIn(source: ModuleListSource, key: ModuleKey): boolean {
  return (source?.modules || []).some((m) => m.moduleKey === key && m.enabled);
}

/** 关闭全部业务：列出当前开着的模块，按依赖倒序 */
export function buildCloseAllDialog(catalog: ModuleListSource): ModuleDialog {
  const enabled = (catalog?.modules || []).filter((m) => m.enabled).map((m) => m.moduleKey);
  const items = closeOrder(enabled).map((key) => itemOf(key, noteOf(key)));
  return {
    title: '关闭全部业务？',
    message: '按硬依赖倒序关闭。不删表、不删授权；画像保留期清理在关闭期间暂停，重开后按保留期继续。',
    items,
    confirmText: `确认关闭 ${items.length} 个`
  };
}

/** 关一个模块但它被别的开着的模块依赖：先下游、再上游逐项列出 */
export function buildCascadeCloseDialog(module: ModuleVo, catalog: ModuleListSource): ModuleDialog {
  const meta = moduleMetaOf(module?.moduleKey);
  const label = meta?.label ?? module?.label ?? String(module?.moduleKey ?? '');
  const blocked = (module?.disableBlockedBy || []).filter((key) => isEnabledIn(catalog, key));
  const keys = closeOrder([...blocked, module.moduleKey]);
  const items = keys.map((key) => itemOf(key, noteOf(key)));
  return {
    title: `关闭「${label}」？这些依赖它的模块会一起关`,
    message: '按先下游、再上游的顺序关。不删表、不删授权；重开后数据还在。',
    items,
    confirmText: `连带关闭（${items.length} 个）`
  };
}

/** 开一个模块但硬依赖关着：按上游→下游列出要一起打开的 */
export function buildCascadeOpenDialog(module: ModuleVo, catalog: ModuleListSource): ModuleDialog {
  const meta = moduleMetaOf(module?.moduleKey);
  const label = meta?.label ?? module?.label ?? String(module?.moduleKey ?? '');
  const off = (module?.dependsOn || []).filter((key) => !isEnabledIn(catalog, key));
  const items = openOrder(off).map((key) => itemOf(key, '硬依赖，必须先开'));
  const depLabels = items.map((it) => it.label).join('、');
  return {
    title: items.length ? `打开「${label}」要先打开「${depLabels}」` : `打开「${label}」`,
    message: items.length ? '点「连带打开」，会按顺序一起补齐。' : '',
    items,
    confirmText: `连带打开（${items.length} 个）`
  };
}

/** 恢复上次组合：会打开的按上游→下游编号；没开过的灰色放最后，不恢复 */
export function buildRestoreDialog(restorePoint: ModuleRestorePoint): ModuleDialog {
  const on = restorePoint?.modules ?? [];
  const restoreKeys = openOrder(MODULE_ORDER.filter((key) => on.includes(key)));
  const offKeys = openOrder(MODULE_ORDER.filter((key) => !on.includes(key)));

  const items: ModuleDialogItem[] = restoreKeys.map((key, index) => {
    const dependents = restoreKeys.filter((other) => (MODULE_META[other]?.dependsOn || []).includes(key));
    let note = '';
    if (dependents.length) {
      const text = `${dependents.map(shortOf).join('、')}依赖它`;
      note = index === 0 ? `先开 · ${text}` : text;
    } else {
      const deps = (MODULE_META[key]?.dependsOn || []).filter((dep) => restoreKeys.includes(dep));
      if (deps.length) note = `硬依赖${deps.map(shortOf).join('、')}`;
    }
    return itemOf(key, note);
  });
  for (const key of offKeys) {
    items.push({ ...itemOf(key, '上次未开，不恢复'), muted: true });
  }

  const offShort = offKeys.map(shortOf);
  return {
    title: '恢复上次组合',
    message: offShort.length
      ? `恢复后菜单立即出现；${offShort.join('、')}当时没开，不会替你多开。数据与授权都保留。`
      : '恢复后菜单立即出现。数据与授权都保留。',
    items,
    confirmText: `恢复这 ${restoreKeys.length} 个`
  };
}

/** 套用「最小可用」= 画像 + 任务 */
export function buildMinimalDialog(): ModuleDialog {
  return {
    title: '套用「最小可用」组合？',
    message: '套用后只开「画像」「任务」，其余全部关闭。',
    items: [itemOf('profile'), itemOf('mission', '硬依赖画像')],
    confirmText: '套用最小可用'
  };
}

/** 原因框默认值（拍板原话）；label 预留给以后按模块定制 */
export function defaultReason(open: boolean, label: string): string {
  void label;
  return open ? '需要使用这个模块' : '暂时不用这个模块';
}

export const REASON_QUICK_OPEN = ['这个模块要用起来', '先开起来试试', '团队需要用这个功能'];

export const REASON_QUICK_CLOSE = ['暂时不用，先关掉', '想换成别的工具', '排查问题，先停一下'];

/** 状态徽标：文字表意，文件安全关着时有专门说法 */
export function statusBadge(module: Pick<ModuleVo, 'moduleKey' | 'enabled'>): string {
  if (!module) return '已关闭';
  if (module.moduleKey === 'file_security' && !module.enabled) return '管理页关 · 审查开';
  return module.enabled ? '已开启' : '已关闭';
}

/** 状态徽标旁的附加徽标：只挑要人注意的，悬停有一句解释 */
export interface ModuleExtraBadge {
  text: '降级' | '部署级熔断';
  tone: 'warn';
  title: string;
}

/** 可选集成里此刻关着的那些——模块开着但缺这些，就是「降级运行」 */
export function degradedBy(module: Pick<ModuleVo, 'optionalIntegrations'> | null | undefined, catalog: ModuleListSource): ModuleKey[] {
  return (module?.optionalIntegrations || []).filter((key) => !isEnabledIn(catalog, key));
}

/** 关着的部署级熔断项（运维开关）：模块虽开着，这几项功能不生效 */
export function breakerOff(module: Pick<ModuleVo, 'breakers'> | null | undefined): ModuleBreakerItem[] {
  return (module?.breakers || []).filter((b) => !b.on);
}

/** 开着的模块才挂附加徽标：先「降级」后「部署级熔断」 */
export function extraBadges(module: ModuleVo | null | undefined, catalog: ModuleListSource): ModuleExtraBadge[] {
  if (!module?.enabled) return [];
  const badges: ModuleExtraBadge[] = [];
  const degraded = degradedBy(module, catalog);
  if (degraded.length) {
    badges.push({
      text: '降级',
      tone: 'warn',
      title: `与${degraded.map((key) => `「${labelOf(key)}」`).join('、')}的可选集成暂时不可用（对方关着）；打开后自动恢复`
    });
  }
  const off = breakerOff(module);
  if (off.length) {
    badges.push({
      text: '部署级熔断',
      tone: 'warn',
      title: `运维停了：${off.map((b) => b.label).join('、')}。模块开着，但这几项功能不生效`
    });
  }
  return badges;
}

/** 能不能看开关记录：后端两个条件都查——能改开关（owner / 平台管理员），且角色带权限点 */
export function canViewAudit(catalog: Pick<ModuleCatalog, 'canEdit' | 'hasEditPermission'> | null | undefined): boolean {
  return catalog?.canEdit === true && catalog?.hasEditPermission === true;
}
