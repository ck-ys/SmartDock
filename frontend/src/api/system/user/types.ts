import { RoleVO } from '@/api/system/role/types';
import { PostVO } from '@/api/system/post/types';

/**
 * 用户信息
 */
export interface UserInfo {
  user: UserVO;
  roles: string[];
  permissions: string[];
  avatarOssId?: string | number;
  /** 平台转向（2026-12-14）：true = 必须先改密码才能用（首装 owner 首登 / 管理员建的成员 / 重置过）；旧版后端不下发 */
  pwdChangeRequired?: boolean;
  /** 账号还在用出厂默认密码：只提示不拦人；旧版后端不下发 */
  defaultPwdPrompt?: boolean;
  /** 平台转向 Q4：本人外观色板偏好（warm / cool），空 = 跟随租户默认；只随 getInfo 下发 */
  themePalette?: string;
  /** 平台转向 Q4：租户默认外观色板（warm / cool）；没配或旧版后端不下发 */
  themePaletteDefault?: string;
  /** 演示模式板 Q7（2026-12-24）：true = 当前登录人是演示账号，界面显示顶部演示细条；旧版后端不下发 */
  demoAccount?: boolean;
}

export interface AvatarUploadVO {
  imgUrl: string;
  ossId?: string | number;
  reviewStatus?: string;
}

/**
 * 用户查询对象类型
 */
export interface UserQuery extends PageQuery {
  userName?: string;
  nickName?: string;
  phonenumber?: string;
  status?: string;
  deptId?: string | number;
  roleId?: string | number;
  userIds?: string | number | (string | number)[] | undefined;
}

/**
 * 用户返回对象
 */
export interface UserVO extends BaseEntity {
  userId: string | number;
  tenantId: string;
  deptId: number;
  userName: string;
  nickName: string;
  userType: string;
  email: string;
  phonenumber: string;
  sex: string;
  userLevel: string;
  avatar: string;
  status: string;
  delFlag: string;
  loginIp: string;
  loginDate: string;
  remark: string;
  deptName: string;
  /** 部门全路径名(父级/本级, 如 "综合管理部 / 信息技术部"), 仅个人中心接口返回 */
  deptFullName?: string;
  /** 详情返回库中的标记，普通编辑不回传。 */
  pwdChangeRequired?: '0' | '1' | null;
  roles: RoleVO[];
  roleIds: any;
  postIds: any;
  roleId: any;
  admin: boolean;
}

/**
 * 用户表单类型
 */
export interface UserForm {
  id?: string;
  userId?: string;
  deptId?: number;
  userName: string;
  nickName?: string;
  password: string;
  phonenumber?: string;
  email?: string;
  sex?: string;
  userLevel?: string;
  status: string;
  remark?: string;
  postIds: string[];
  roleIds: string[];
  /** 平台转向 B5：新增成员要求首次登录改密（创建页默认置 true） */
  pwdChangeRequired?: boolean;
}

export interface UserInfoVO {
  user: UserVO;
  roles: RoleVO[];
  roleIds: string[];
  posts: PostVO[];
  postIds: string[];
  roleGroup: string;
  postGroup: string;
}

export interface ResetPwdForm {
  oldPassword: string;
  newPassword: string;
  confirmPassword: string;
}

/** 邀请成员状态（与后端枚举逐字一致） */
export type UserInviteStatus = 'PENDING' | 'USED' | 'EXPIRED' | 'REVOKED';

/** 创建邀请返回：token 只展示一次 */
export interface UserInviteCreateVO {
  id: string | number;
  token: string;
  expireAt: string;
  invitePath: string;
}

/** 邀请记录行 */
export interface UserInviteRecordVO {
  id: string | number;
  inviterName: string;
  roleName: string;
  status: UserInviteStatus;
  expireAt: string | null;
  usedAt: string | null;
  createdAt: string | null;
}

/** 邀请记录分页查询 */
export interface UserInviteQuery extends PageQuery {
  pageNum: number;
  pageSize: number;
}

/** 转交负责人入参 */
export interface TransferOwnerForm {
  targetUserId: string | number;
  expectedVersion: number;
  confirmUserName: string;
}
