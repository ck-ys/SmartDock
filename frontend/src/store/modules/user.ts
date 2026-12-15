import { to } from 'await-to-js';
import { getToken, removeToken, setToken } from '@/utils/auth';
import { login as loginApi, logout as logoutApi, getInfo as getUserInfo } from '@/api/login';
import { LoginData } from '@/api/types';
import defAva from '@/assets/images/avatar-default.png';
import { defineStore } from 'pinia';
import { ref } from 'vue';
import { previewUrl } from '@/api/system/oss';
import { resolveOssResourceUrl } from '@/utils/ossResource';
import { clearTenantMirror } from '@/composables/tenantMirror';
import { useSettingsStore } from '@/store/modules/settings';

/** 默认密码软提示的「不再提醒」记在这个键下，值是点过的那个用户 id（只认本人、只到浏览器会话结束） */
const PWD_PROMPT_DISMISSED_KEY = 'smartdock:pwd-prompt-dismissed';
function readPwdPromptDismissed(): string {
  try {
    return sessionStorage.getItem(PWD_PROMPT_DISMISSED_KEY) ?? '';
  } catch {
    return '';
  }
}

export const useUserStore = defineStore('user', () => {
  const token = ref(getToken());
  const name = ref('');
  const nickname = ref('');
  const phonenumber = ref('');
  const userId = ref<string | number>('');
  const tenantId = ref<string>('');
  const avatar = ref('');
  const roles = ref<Array<string>>([]); // 用户角色编码集合 → 判断路由权限
  const permissions = ref<Array<string>>([]); // 用户权限编码集合 → 判断按钮权限
  /** 平台转向：true = 必须先改密码才能用（首装 owner 首登 / 管理员建的成员 / 重置过），改完前其它接口都被后端拦 */
  const pwdChangeRequired = ref(false);
  /** 账号还是出厂默认密码：只提示不挡人（老库升级不锁人） */
  const defaultPwdPrompt = ref(false);
  /** 本次登录已点过「不再提醒」（记在 sessionStorage，下次登录还会再提）；强制改密门开着时软提示不出现。
   *  存的值是「点过的那个用户 id」，拿到用户信息后按「是不是本人」换算（见 getInfo） */
  const defaultPwdDismissed = ref(false);

  /**
   * 登录
   * @param userInfo
   * @returns
   */
  const login = async (userInfo: LoginData): Promise<void> => {
    const [err, res] = await to(loginApi(userInfo));
    if (res) {
      const data = res.data;
      setToken(data.access_token);
      token.value = data.access_token;
      return Promise.resolve();
    }
    return Promise.reject(err);
  };

  // 获取用户信息
  const getInfo = async (): Promise<void> => {
    const [err, res] = await to(getUserInfo());
    if (res) {
      const data = res.data;
      const user = data.user;
      const profile = resolveOssResourceUrl(data.avatarOssId, user.avatar, previewUrl) || defAva;

      if (data.roles && data.roles.length > 0) {
        // 验证返回的roles是否是一个非空数组
        roles.value = data.roles;
        permissions.value = data.permissions;
      } else {
        roles.value = ['ROLE_DEFAULT'];
      }
      name.value = user.userName;
      nickname.value = user.nickName;
      phonenumber.value = user.phonenumber || '';
      avatar.value = profile;
      userId.value = user.userId;
      tenantId.value = user.tenantId;
      // 平台转向 Q4：服务端偏好（用户选择 → 租户默认 → 包默认暖纸）覆盖本机缓存；
      // 两个字段都在 getInfo 顶层下发（本人偏好不再挂在 user 上，多审回修 2026-12-14）
      if (data.themePalette !== undefined || data.themePaletteDefault !== undefined) {
        useSettingsStore().applyServerPalette(data.themePalette, data.themePaletteDefault);
      }
      // 后端没给这两个字段时按 false（旧版后端 / 字段还没上），门不生效
      pwdChangeRequired.value = data.pwdChangeRequired === true;
      defaultPwdPrompt.value = data.defaultPwdPrompt === true;
      // 「不再提醒」按人记：换了账号就不算数
      defaultPwdDismissed.value = readPwdPromptDismissed() === String(user.userId ?? '');
      return Promise.resolve();
    }
    return Promise.reject(err);
  };

  /** 只清本地登录态，不发登出请求。会话已被服务端踢掉时用（改密成功 / 顶号）：
   *  此时再调登出接口会先撞 401，触发全局「登录状态已过期」确认框。 */
  const clearSession = (): void => {
    // 服务端登出会清动态租户，本地镜像在这统一清（覆盖 401 自动登出等所有退出路径）
    clearTenantMirror(String(userId.value || ''));
    token.value = '';
    roles.value = [];
    permissions.value = [];
    pwdChangeRequired.value = false;
    defaultPwdPrompt.value = false;
    defaultPwdDismissed.value = false;
    removeToken();
  };

  // 注销
  const logout = async (): Promise<void> => {
    try {
      await logoutApi();
    } catch {
      // 会话已被服务端踢掉时登出接口会报错：本地清理照做，服务端那条会话反正已经不在了。
    }
    clearSession();
  };

  /** 默认密码软提示：点「不再提醒」只对本次登录的这个人生效 */
  const dismissDefaultPwdPrompt = () => {
    defaultPwdDismissed.value = true;
    try {
      sessionStorage.setItem(PWD_PROMPT_DISMISSED_KEY, String(userId.value ?? ''));
    } catch {
      /* 隐私模式下写不了：至少本次页面内不再显示 */
    }
  };

  const setAvatar = (value: string) => {
    avatar.value = value;
  };

  return {
    userId,
    tenantId,
    token,
    name,
    nickname,
    phonenumber,
    avatar,
    roles,
    permissions,
    pwdChangeRequired,
    defaultPwdPrompt,
    defaultPwdDismissed,
    dismissDefaultPwdPrompt,
    login,
    getInfo,
    logout,
    clearSession,
    setAvatar
  };
});
