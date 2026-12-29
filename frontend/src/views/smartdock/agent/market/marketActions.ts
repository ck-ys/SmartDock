import type { MarketItem, MarketKind } from '@/api/smartdock/market';

/**
 * 扩展市场目录页的纯逻辑（工单 F3 §4）：卡片动作、更新条、筛选、确认文案、空态提示。
 * 全部纯函数，可直接单测；不碰 DOM / 路由 / 请求。页面只负责把它们摆出来。
 */

/** 卡片 / 抽屉底部按钮的动作名，页面据此调对应 API */
export type MarketAction = 'install' | 'update' | 'toggle-on' | 'toggle-off' | 'uninstall';

/** 筛选段的三档（§3.1：官方精选 / 全部扩展 / 已安装） */
export type MarketTab = 'official' | 'all' | 'installed';

export interface CardActionPrimary {
  label: string;
  action: MarketAction;
  disabled: boolean;
  /** 按钮下一行的人话：不兼容原因 / 权限提示 / 「已装 x → 新版 y」 */
  reason?: string;
}

export interface CardActionSecondary {
  label: string;
  action: MarketAction;
  /** 没写权限时整枚禁用（目前只有「卸载」） */
  disabled?: boolean;
}

export interface CardActionResult {
  primary?: CardActionPrimary;
  secondary: CardActionSecondary[];
  /** 状态一律文字徽标：已启用 / 已停用 / 可更新 / 不兼容 / 来源已删除 */
  badge?: string;
  /** 卡片级的人话说明（来源已删那一档用） */
  note?: string;
}

/** 类型的人话（§3.3 标签行的类型徽标） */
export function kindLabel(kind: MarketKind): string {
  if (kind === 'SKILL_PACK') return '技能包';
  if (kind === 'CONNECTOR') return '连接器';
  return '主题';
}

/** 类型图标——名字必须已在 icons.ts 里，不许编造 */
export function kindIcon(kind: MarketKind): string {
  if (kind === 'SKILL_PACK') return 'sparkles';
  if (kind === 'CONNECTOR') return 'plug';
  return 'layers';
}

/**
 * 卡片动作（§3.4），按优先级合成一枚主按钮 + 次按钮 + 徽标 + 说明。
 *
 * 优先级判断（工单 §5 点名要写明的）：**已装优先于不兼容**。
 * 工单 §3.4 的 1 号规则（不兼容 → 安装禁用）只对「还没装」的卡片生效；装都装上了，
 * 再给一枚点不了的「安装」只会让人困惑，有写权限时启停 / 更新 / 卸载照常可用（没写权限则按钮禁用），
 * 版本差距在详情抽屉的「要求」一行里警示（§3.6）。
 */
export function cardAction(item: MarketItem): CardActionResult {
  // 主题外观不在扩展市场维护（统一在设置 → 外观管理），本市场不再提供主题安装/启停入口
  if (item.kind === 'THEME') return { secondary: [] };
  // 已装但没写权限：主 / 次按钮一律禁用（徽标照常显示真实状态）；已装项看 canManage，不看 canInstall
  const locked = item.installed && !item.canManage;
  const lockReason = locked ? permissionHintText(item.permissionHint, '没有管理权限') : undefined;
  const uninstall: CardActionSecondary = locked
    ? { label: '卸载', action: 'uninstall', disabled: true }
    : { label: '卸载', action: 'uninstall' };

  if (item.installed) {
    // 来源已删：不能再从它更新，但卸载前照常可用（优先于「有更新」，更新没有来路）
    if (item.sourceMissing) {
      return { secondary: [uninstall], badge: '来源已删除', note: '来源已删除，不能再更新；卸载前照常可用' };
    }
    if (item.updateAvailable) {
      return {
        primary: {
          label: '更新',
          action: 'update',
          disabled: locked,
          reason: locked ? lockReason : `已装 ${item.installedVersion || item.version} → 新版 ${item.version}`
        },
        secondary: [uninstall],
        badge: '可更新'
      };
    }
    if (item.enabled) {
      return { primary: { label: '停用', action: 'toggle-off', disabled: locked, reason: lockReason }, secondary: [uninstall], badge: '已启用' };
    }
    return { primary: { label: '启用', action: 'toggle-on', disabled: locked, reason: lockReason }, secondary: [uninstall], badge: '已停用' };
  }

  // 没装：来源已删 → 安装禁用（后端也会把 canInstall 置 false，这里是双保险）；不兼容 → 安装禁用 + 原因；没权限 → 安装禁用 + 人话；其余可装
  if (item.sourceMissing) {
    return {
      primary: { label: '安装', action: 'install', disabled: true, reason: '来源已删除，不能再安装' },
      secondary: [],
      badge: '来源已删除'
    };
  }
  if (!item.compatible) {
    return {
      primary: { label: '安装', action: 'install', disabled: true, reason: item.incompatibleReason || '当前 SmartDock 版本不满足它的要求' },
      secondary: [],
      badge: '不兼容'
    };
  }
  if (!item.canInstall) {
    return { primary: { label: '安装', action: 'install', disabled: true, reason: permissionHintText(item.permissionHint, '没有安装权限') }, secondary: [] };
  }
  return { primary: { label: '安装', action: 'install', disabled: false }, secondary: [] };
}

export interface UpdateBar {
  /** 有更新的扩展个数（0 = 不出条） */
  count: number;
  /** 条上的人话：≤3 个全列名字 + 版本，>3 个列前 3 个再加「等 N 个」 */
  text: string;
}

/** 当前市场展示的条目：主题卡本批下架，只保留技能包与连接器 */
export function marketVisibleItems(items: MarketItem[]): MarketItem[] {
  return (items || []).filter((i) => i.kind !== 'THEME');
}

/** 权限提示去权限编码：去掉括号里的 smartdock:* 与裸写的权限码，只留人话 */
export function permissionHintText(raw: string | undefined, fallback: string): string {
  if (!raw) return fallback;
  const cleaned = raw
    .replace(/[（(]\s*(?:smartdock:[\w:-]+\s*[、,，]?\s*)+[）)]/g, '')
    .replace(/smartdock:[\w:-]+/g, '')
    .replace(/\s{2,}/g, ' ')
    .replace(/[（(]\s*[）)]/g, '')
    .trim();
  return cleaned || fallback;
}

/** 更新条（§3.2）：已装 + 有更新的才进条；来源已删的进不了更新（cardAction 同一口径） */
export function buildUpdateBar(items: MarketItem[]): UpdateBar {
  const pending = marketVisibleItems(items).filter((i) => i.installed && i.updateAvailable && !i.sourceMissing);
  const count = pending.length;
  if (count === 0) return { count: 0, text: '' };
  const shown = pending.slice(0, 3).map((i) => `${i.name} ${i.version}`);
  const tail = count > 3 ? ` 等 ${count} 个` : '';
  return { count, text: `${count} 个扩展有更新：${shown.join('、')}${tail}` };
}

/** 目录筛选（§3.1）：官方精选 = official 源；已安装 = installed；全部原样（保序） */
export function filterTab(items: MarketItem[], tab: MarketTab): MarketItem[] {
  const visible = marketVisibleItems(items);
  if (tab === 'official') return visible.filter((i) => i.sourceKey === 'official');
  if (tab === 'installed') return visible.filter((i) => i.installed === true);
  return visible;
}

export interface MarketConfirm {
  /** ElMessageBox.confirm 的标题 + 一句后果 */
  title: string;
  /** 卸载类确认按钮标红（confirmButtonClass: 'el-button--danger'） */
  danger?: boolean;
}

/**
 * 确认文案（§3.5）：动作前都要确认，标题 + 一句后果。
 * skillCount = 技能包里带几个技能——目录条目上没有这个数，页面装 / 卸技能包前先拉一次详情补上；
 * 真没拿到就写「若干个技能」，不编数字。
 */
export function confirmText(action: MarketAction, item: MarketItem, skillCount?: number): MarketConfirm {
  const name = item.name;
  // 工单原文「N 个技能」带空格；拿不到数字就写「若干个技能」，不编数字
  const skillN = skillCount == null ? '若干个技能' : `${skillCount} 个技能`;

  if (action === 'install') {
    if (item.kind === 'CONNECTOR') {
      return {
        title: `安装连接器「${name}」？装好后是停用状态：到「设置 → MCP」填好地址和钥匙再启用。连接器由平台统一配置，对所有单位生效。`
      };
    }
    if (item.kind === 'THEME') {
      return { title: `安装主题「${name}」？主题已统一在设置 → 外观管理，扩展市场不再提供主题安装。` };
    }
    return { title: `安装「${name}」？会往本单位的技能库里加 ${skillN}，装上即可用。` };
  }
  if (action === 'update') {
    if (item.kind === 'CONNECTOR') {
      return { title: `更新连接器「${name}」？只更新版本记录，你配好的地址和钥匙保持不变。` };
    }
    return { title: `更新「${name}」？${item.installedVersion || ''} → ${item.version}` };
  }
  if (action === 'toggle-off') {
    if (item.kind === 'CONNECTOR') {
      return {
        title: `停用连接器「${name}」？对应的外部服务会从助手的工具里卸下；调用审计保留。连接器由平台统一配置，对所有单位生效。`
      };
    }
    if (item.kind === 'THEME') {
      return { title: `停用主题「${name}」？主题外观请到「设置 → 外观管理」管理。` };
    }
    return { title: `停用「${name}」？技能库里的这些技能会隐藏，使用记录保留。` };
  }
  if (action === 'toggle-on') {
    if (item.kind === 'CONNECTOR') {
      return {
        title: `启用连接器「${name}」？对应的外部服务会挂进助手的工具面，对所有单位生效。启用前请确认地址和钥匙已在「设置 → MCP」配好。`
      };
    }
    if (item.kind === 'THEME') {
      return { title: `启用主题「${name}」？主题外观请到「设置 → 外观管理」管理。` };
    }
    return { title: `启用「${name}」？` };
  }
  // 卸载按类型分三种，确认按钮标红
  if (item.kind === 'CONNECTOR') {
    return { title: `卸载连接器「${name}」？会删除对应的 MCP 服务行；调用审计保留。`, danger: true };
  }
  if (item.kind === 'THEME') {
    return { title: `卸载主题「${name}」？主题外观统一在设置 → 外观管理，扩展市场不再提供主题卸载。`, danger: true };
  }
  return { title: `卸载「${name}」？会从技能库里移除它的 ${skillN}；使用记录保留。`, danger: true };
}

/** 空态提示（§3.8）：有搜索词劝换词，没有劝换筛选；两句都把业务模块指回企业后台「平台运营 → 业务模块」 */
export function emptyHint(q: string): string {
  if (q && q.trim()) return '换个词试试；业务模块请到企业后台「平台运营 → 业务模块」';
  return '换个分类或筛选试试；业务模块请到企业后台「平台运营 → 业务模块」';
}
