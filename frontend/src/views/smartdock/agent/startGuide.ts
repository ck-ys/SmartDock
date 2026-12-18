/**
 * 企业后台首页「开始使用」4 步（2026-12-16 业务走向板 Q3-1）。
 * 每步按真实菜单权限串收放：有权限给按钮，没权限只显示「找管理员 / 联系 owner」，不产生死链。
 */
export interface StartGuideStep {
  key: 'modules' | 'ai' | 'members' | 'settings';
  title: string;
  desc: string;
  action: string;
  to: string;
  permission: string;
}

export const START_GUIDE_STEPS: readonly StartGuideStep[] = [
  {
    key: 'modules',
    title: '打开需要的业务模块',
    desc: '按需开启画像、任务、账单等能力；默认全关，随时可再关',
    action: '去业务模块',
    to: '/tenant/business-modules',
    permission: 'smartdock:module:edit'
  },
  {
    key: 'ai',
    title: '接入模型与钥匙',
    desc: '选厂商、填 API 钥匙、拉取或添加模型，保存即生效',
    action: '去 AI 模型与钥匙',
    to: '/tenant/ai-config',
    permission: 'smartdock:ai:list'
  },
  {
    key: 'members',
    title: '邀请或管理成员',
    desc: '给同事发 24 小时一次性邀请链接，或管理账号与角色',
    action: '去用户管理',
    to: '/system/user',
    permission: 'system:user:list'
  },
  {
    key: 'settings',
    title: '部署形态',
    desc: '当前是个人用、团队共用还是多人组织；平台级部署与运行环境在这里查看',
    action: '去部署形态',
    to: '/agent/deployment',
    permission: 'agentws:workspace:use'
  }
];

export function resolveStartGuide(perms: readonly string[]): Array<StartGuideStep & { allowed: boolean }> {
  const all = perms.includes('*:*:*');
  return START_GUIDE_STEPS.map((step) => ({ ...step, allowed: all || perms.includes(step.permission) }));
}
