/**
 * 设置壳「租户管理」分节的三个企业后台入口（2026-12-16 业务走向板 Q3-1）。
 * 固定指向真实存在的企业后台页面，权限串与后端 sys_menu 一致；没权限只显示提示，不给死链。
 */
export interface TenantAdminLink {
  key: 'ai' | 'members' | 'modules';
  title: string;
  desc: string;
  action: string;
  to: string;
  permission: string;
}

export const TENANT_ADMIN_LINKS: readonly TenantAdminLink[] = [
  {
    key: 'ai',
    title: '模型与钥匙',
    desc: '厂商、API 钥匙、模型与价格参数（企业后台「AI 模型与钥匙」）',
    action: '去企业后台管理',
    to: '/tenant/ai-config',
    permission: 'smartdock:ai:list'
  },
  {
    key: 'members',
    title: '成员与角色',
    desc: '邀请成员、分配角色、管理账号（企业后台「用户管理」）',
    action: '去企业后台管理',
    to: '/system/user',
    permission: 'system:user:list'
  },
  {
    key: 'modules',
    title: '业务模块',
    desc: '开启或关闭画像、任务、计费等业务模块（企业后台「业务模块」）',
    action: '去企业后台管理',
    to: '/tenant/business-modules',
    permission: 'smartdock:module:edit'
  }
];

export function resolveTenantAdminLinks(perms: readonly string[]): Array<TenantAdminLink & { allowed: boolean }> {
  const all = perms.includes('*:*:*');
  return TENANT_ADMIN_LINKS.map((link) => ({ ...link, allowed: all || perms.includes(link.permission) }));
}
