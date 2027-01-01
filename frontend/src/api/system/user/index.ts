import { DeptTreeVO } from './../dept/types';
import { RoleVO } from '@/api/system/role/types';
import request from '@/utils/request';
import { AxiosPromise } from 'axios';
import {
  AvatarUploadVO,
  UserForm,
  UserQuery,
  UserVO,
  UserInfoVO,
  UserInviteCreateVO,
  UserInviteQuery,
  UserInviteRecordVO,
  TransferOwnerForm
} from './types';
import { parseStrEmpty } from '@/utils/ruoyi';

/**
 * 查询用户列表
 * @param query
 */
export const listUser = (query: UserQuery): AxiosPromise<UserVO[]> => {
  return request({
    url: '/system/user/list',
    method: 'get',
    params: query
  });
};

/**
 * 通过用户ids查询用户
 * @param userIds
 */
export const optionSelect = (userIds: (number | string)[]): AxiosPromise<UserVO[]> => {
  return request({
    url: '/system/user/optionselect?userIds=' + userIds,
    method: 'get'
  });
};

/**
 * 获取用户详情
 * @param userId
 */
export const getUser = (userId?: string | number): AxiosPromise<UserInfoVO> => {
  return request({
    url: '/system/user/' + parseStrEmpty(userId),
    method: 'get'
  });
};

/**
 * 新增用户
 */
export const addUser = (data: UserForm) => {
  return request({
    url: '/system/user',
    method: 'post',
    data: data
  });
};

/**
 * 修改用户
 */
export const updateUser = (form: UserForm) => {
  // 表单会合入详情。普通编辑只提交可编辑字段，避免回传密码、首次改密标记和只读信息。
  const { userId, userName, nickName, deptId, phonenumber, email, sex, userLevel, status, remark, postIds, roleIds } = form;
  return request({
    url: '/system/user',
    method: 'put',
    data: { userId, userName, nickName, deptId, phonenumber, email, sex, userLevel, status, remark, postIds, roleIds }
  });
};

/**
 * 删除用户
 * @param userId 用户ID
 */
export const delUser = (userId: Array<string | number> | string | number) => {
  return request({
    url: '/system/user/' + userId,
    method: 'delete'
  });
};

/**
 * 用户密码重置
 * @param userId 用户ID
 * @param password 密码
 */
export const resetUserPwd = (userId: string | number, password: string) => {
  const data = {
    userId,
    password
  };
  return request({
    url: '/system/user/resetPwd',
    method: 'put',
    headers: {
      isEncrypt: true,
      repeatSubmit: false
    },
    data: data
  });
};

/**
 * 用户状态修改
 * @param userId 用户ID
 * @param status 用户状态
 */
export const changeUserStatus = (userId: number | string, status: string) => {
  const data = {
    userId,
    status
  };
  return request({
    url: '/system/user/changeStatus',
    method: 'put',
    data: data
  });
};

/**
 * 查询用户个人信息
 */
export const getUserProfile = (): AxiosPromise<UserInfoVO> => {
  return request({
    url: '/system/user/profile',
    method: 'get'
  });
};

/**
 * 修改用户个人信息
 * @param data 用户信息
 */
export const updateUserProfile = (data: UserForm) => {
  return request({
    url: '/system/user/profile',
    method: 'put',
    data: data
  });
};

/**
 * 保存外观色板偏好（平台转向 Q4）：warm / cool，空串 = 清掉个人选择、跟随租户默认
 */
export const updateThemePalette = (themePalette: string) => {
  return request({
    url: '/system/user/profile/theme',
    method: 'put',
    data: { themePalette }
  });
};

/**
 * 发送邮箱绑定验证码（个人信息页绑定/更换邮箱，验证新邮箱所有权）
 * @param email 目标邮箱
 */
export const sendEmailBindCode = (email: string): AxiosPromise<string> => {
  return request({
    url: '/system/user/profile/email/code',
    method: 'get',
    params: { email }
  });
};

/**
 * 绑定/更换邮箱（验证码单次消费）
 * @param data 邮箱 + 验证码
 */
export const bindEmail = (data: { email: string; code: string }): AxiosPromise<string> => {
  return request({
    url: '/system/user/profile/email/bind',
    method: 'post',
    data: data
  });
};

/**
 * 用户密码重置
 * @param oldPassword 旧密码
 * @param newPassword 新密码
 */
export const updateUserPwd = (oldPassword: string, newPassword: string) => {
  const data = {
    oldPassword,
    newPassword
  };
  return request({
    url: '/system/user/profile/updatePwd',
    method: 'put',
    headers: {
      isEncrypt: true,
      repeatSubmit: false
    },
    data: data
  });
};

/**
 * 用户头像上传
 * @param data 头像文件
 */
export const uploadAvatar = (data: FormData): AxiosPromise<AvatarUploadVO> => {
  return request({
    url: '/system/user/profile/avatar',
    method: 'post',
    data: data
  });
};

/**
 * 查询授权角色
 * @param userId 用户ID
 */
export const getAuthRole = (userId: string | number): AxiosPromise<{ user: UserVO; roles: RoleVO[] }> => {
  return request({
    url: '/system/user/authRole/' + userId,
    method: 'get'
  });
};

/**
 * 保存授权角色
 * @param data 用户ID
 */
export const updateAuthRole = (data: { userId: string; roleIds: string }) => {
  return request({
    url: '/system/user/authRole',
    method: 'put',
    params: data
  });
};

/**
 * 查询当前部门的所有用户信息
 * @param deptId
 */
export const listUserByDeptId = (deptId: string | number): AxiosPromise<UserVO[]> => {
  return request({
    url: '/system/user/list/dept/' + deptId,
    method: 'get'
  });
};

/**
 * 查询部门下拉树结构
 */
export const deptTreeSelect = (): AxiosPromise<DeptTreeVO[]> => {
  return request({
    url: '/system/user/deptTree',
    method: 'get'
  });
};

/** 生成成员邀请链接（24 小时有效、仅可使用一次；token 只返回一次） */
export const createUserInvite = (): AxiosPromise<UserInviteCreateVO> => {
  return request({
    url: '/system/user/invite',
    method: 'post',
    data: {}
  });
};

/** 查询当前租户的邀请记录 */
export const listUserInvites = (query: UserInviteQuery): AxiosPromise<UserInviteRecordVO[]> => {
  return request({
    url: '/system/user/invite/list',
    method: 'get',
    params: query
  });
};

/** 撤销邀请 */
export const revokeUserInvite = (id: string | number) => {
  return request({
    url: '/system/user/invite/' + id,
    method: 'delete'
  });
};

/** 转交负责人（带版本号防并发双转；成功后旧负责人会话由服务端失效） */
export const transferOwner = (data: TransferOwnerForm) => {
  return request({
    url: '/system/user/transferOwner',
    method: 'post',
    data
  });
};

export default {
  listUser,
  getUser,
  optionSelect,
  addUser,
  updateUser,
  delUser,
  resetUserPwd,
  changeUserStatus,
  getUserProfile,
  updateUserProfile,
  updateUserPwd,
  uploadAvatar,
  getAuthRole,
  updateAuthRole,
  deptTreeSelect,
  listUserByDeptId,
  createUserInvite,
  listUserInvites,
  revokeUserInvite,
  transferOwner
};
