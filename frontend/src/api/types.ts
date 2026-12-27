/**
 * 注册
 * 批3(2026-09-26) 邀请注册扩展：phonenumber/nickName 必填、email 选填、inviteCode 由链接 ?invite= 带入
 */
export type RegisterForm = {
  tenantId: string;
  username: string;
  password: string;
  confirmPassword?: string;
  code?: string;
  uuid?: string;
  userType?: string;
  phonenumber?: string;
  nickName?: string;
  email?: string;
  inviteCode?: string;
};

/**
 * 登录请求
 */
export interface LoginData {
  tenantId?: string;
  username?: string;
  password?: string;
  rememberMe?: boolean;
  socialCode?: string;
  socialState?: string;
  source?: string;
  code?: string;
  uuid?: string;
  clientId: string;
  grantType: string;
}

/**
 * 登录响应
 */
export interface LoginResult {
  access_token: string;
}

/**
 * 演示模式（演示模式板 Q1，2026-12-24）：登录页用的演示配置。
 * 后端开关关着时只有 enabled=false；开关开着时只下发登录名，永不包含密码（访客一键进入不验密码）
 */
export interface DemoConfig {
  enabled: boolean;
  username?: string;
}

/**
 * 验证码返回
 */
export interface VerifyCodeResult {
  captchaEnabled: boolean;
  uuid?: string;
  img?: string;
}

/**
 * 租户
 */
export interface TenantVO {
  companyName: string;
  domain: any;
  tenantId: string;
}

export interface TenantInfo {
  tenantEnabled: boolean;
  voList: TenantVO[];
}

/**
 * 邀请链接信息（匿名 GET /auth/invite/info?code=）
 * 无效/过期/已撤销统一返回 valid=false，不区分原因防打探。
 */
export interface InviteInfoVO {
  valid: boolean;
  tenantName: string;
  roleName: string;
  expireAt: string | null;
}
