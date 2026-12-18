import type { DeployMode } from '@/api/smartdock/deployment';

/**
 * 首启向导文案（工单 F2 §3.1）：全部逐字来自设计稿
 * `mocks/claude-ui.html?setup=1`，组件只引用，不在模板里另写。
 */
export interface SetupModeCopy {
  mode: DeployMode;
  shortLabel: 'Solo' | 'Shared' | 'Org';
  /** 卡头图标（Lucide 线性图标名，走 IconSpan）。设计稿画的是 ◐ / ◑ / ◕ 三个文字符号，
   *  不同系统的字体把它们画得大小不一（2026-12-14 真机目检），换成与工作台其余图标同一套线框 */
  icon: string;
  title: string;
  tag: string;
  desc: string;
  init: string;
  keepBadge: string;
  /** 当前形态那张卡的按钮 */
  keepText: string;
  /** 另外两张卡的按钮 */
  switchText: string;
  /** 提交成功的一句短话 */
  successText: string;
}

export const SETUP_COPY = {
  kicker: '首次启动 · 可选',
  lede: '第一个账号就是 owner（负责人），首次登录强制改密。先按「一个人用」开始，不想改就直接继续；以后加人、加客户前都能改，不用重装。',
  hint: '三种用法，一个安装包；不想改就直接继续',
  footerNote:
    '所有形态都保留登录、写操作确认和审计；区别只在智能体是否显示成员 / 角色 / 租户入口，成员与账号始终在「企业后台 → 用户管理」维护。选择只改智能体管理入口与初始化种子，不建演示数据、不迁移数据；以后可在「设置 → 部署形态」升级，降级只在还没有多成员 / 多租户前可用。',
  steps: ['建 owner · 强制改密', '接一个模型（可跳过）', '开始对话'],
  stepsHint: '（没配模型时聊天页用空状态引导，不挡着看业务模块和设置）'
};

export const SETUP_MODES: SetupModeCopy[] = [
  {
    mode: 'solo',
    shortLabel: 'Solo',
    icon: 'user',
    title: '就我一个人用',
    tag: 'Solo · 一个人 · 建议先用',
    desc: '一个工作空间、一个账号；不用配角色和权限，打开就能用。',
    init: '初始化：owner + 默认租户；智能体不显示成员/角色入口（成员仍在「企业后台 → 用户管理」维护）',
    keepBadge: '✓ 登录 · 确认 · 审计保留',
    keepText: '保持不变，继续',
    switchText: '改成 Solo',
    successText: '已按「一个人用」初始化'
  },
  {
    mode: 'shared',
    shortLabel: 'Shared',
    icon: 'briefcase',
    title: '一个团队一起用',
    tag: 'Shared · 小团队',
    desc: '一个工作空间、多人；只分负责人和成员；成员直接用，负责人管配置。',
    init: '初始化：member 角色；成员在「企业后台 → 用户管理」邀请或新增（邀请链接 24 小时一次性）；不建演示成员',
    keepBadge: '✓ 登录 · 确认 · 审计保留',
    keepText: '保持不变，继续',
    switchText: '改成 Shared',
    successText: '已按「一个团队一起用」初始化'
  },
  {
    mode: 'org',
    shortLabel: 'Org',
    icon: 'layers',
    title: '多个团队或客户',
    tag: 'Org · 多组织',
    desc: '多个工作空间、完整角色与权限；每个客户的数据互相隔离。',
    init: '初始化：platform_admin + 智能体租户 / 套餐页；不自动建演示租户',
    keepBadge: '✓ 登录 · 确认 · 审计保留',
    keepText: '保持不变，继续',
    switchText: '改成 Org',
    successText: '已按「多个团队或客户」初始化'
  }
];

/** 标题随当前（或已选）形态变：使用规模：已选 Solo */
export function setupTitle(mode: DeployMode): string {
  const card = SETUP_MODES.find((c) => c.mode === mode);
  return `使用规模：已选 ${card?.shortLabel ?? 'Solo'}`;
}

export function setupModeCopy(mode: DeployMode): SetupModeCopy {
  return SETUP_MODES.find((c) => c.mode === mode) ?? SETUP_MODES[0];
}
