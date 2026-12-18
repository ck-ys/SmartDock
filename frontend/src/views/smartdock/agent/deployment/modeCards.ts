import type { DeployMode } from '@/api/smartdock/deployment';

/**
 * 部署形态页（工单 F2 §3.2）的三张卡文案，逐字来自设计稿
 * `mocks/claude-ui.html?form=` 的卡片文案；只做引用，不在组件里另写一套。
 */
export interface ModeCard {
  mode: DeployMode;
  /** 徽标用的短名：Solo / Shared / Org */
  shortLabel: 'Solo' | 'Shared' | 'Org';
  title: string;
  /** 一句话人话（卡片正文第一段） */
  human: string;
  /** 当前形态的初始化说明 */
  init: string;
  /** 比当前高一级时的说明 */
  upgradeNote: string;
  /** 比当前低一级时的说明 */
  downgradeNote: string;
}

export const MODE_ORDER: DeployMode[] = ['solo', 'shared', 'org'];

export const MODE_CARDS: Record<DeployMode, ModeCard> = {
  solo: {
    mode: 'solo',
    shortLabel: 'Solo',
    title: '就我一个人用',
    human: 'Solo · 1 个租户 / 1 个人。管理组只留模型与钥匙、用量、系统设置；不显示成员、角色、租户。',
    init: '首启已建：owner + 默认租户 + 助手配置 + 钱包 + 5 行模块状态 + 文件审查默认行。',
    upgradeNote: '升级到 Shared 会补：member 角色 + 「企业后台 → 用户管理」中的成员维护能力；不建演示成员。',
    downgradeNote: '降级后只影响入口，不删数据；成员 / 租户入口会消失。'
  },
  shared: {
    mode: 'shared',
    shortLabel: 'Shared',
    title: '一个团队一起用',
    human: 'Shared · 1 个租户 / 多人。在「企业后台 → 用户管理」邀请或新增成员；owner 管配置，member 只管用。',
    init: '当前：member 角色；成员在「企业后台 → 用户管理」维护；不建演示成员。',
    upgradeNote: '升级会补：member 角色 + 「企业后台 → 用户管理」邀请入口；不建演示成员。',
    downgradeNote: '降级后只影响入口，不删成员数据；租户 / 套餐页会消失。'
  },
  org: {
    mode: 'org',
    shortLabel: 'Org',
    title: '多个团队或客户',
    human: 'Org · 多租户。启用角色、租户、套餐、权限矩阵；平台管理员跨租户管理。',
    init: '当前：platform_admin + 租户 / 套餐页；不自动建第二个租户。',
    upgradeNote: '升级会补：platform_admin 角色 + 租户 / 套餐页；不自动建第二个租户。',
    downgradeNote: 'Org 已是最高一级。'
  }
};

/** 下一级（升级方向）；Org 没有下一级，返回 null */
export function nextMode(mode: DeployMode): DeployMode | null {
  const idx = MODE_ORDER.indexOf(mode);
  return idx >= 0 && idx < MODE_ORDER.length - 1 ? MODE_ORDER[idx + 1] : null;
}

/** 上一级（降级方向）；Solo 没有上一级，返回 null */
export function prevMode(mode: DeployMode): DeployMode | null {
  const idx = MODE_ORDER.indexOf(mode);
  return idx > 0 ? MODE_ORDER[idx - 1] : null;
}
