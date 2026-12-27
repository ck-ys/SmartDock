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
import { clearFullAccessTicket } from '@/components/Assistant/fullAccessTicket';
import { useSettingsStore } from '@/store/modules/settings';
import { resetScopeSession } from '@/utils/scopeContext';

/** 默认密码软提示：本次登录不再提醒（sessionStorage，值为用户 id）与以后不再提醒（localStorage，键带用户 id） */
const PWD_PROMPT_DISMISSED_KEY = 'smartdock:pwd-prompt-dismissed';
const PWD_PROMPT_NEVER_PREFIX = 'smartdock:pwd-prompt-never:';
/** 旧版单槽键（值为用户 id）：只读兼容，恢复/写入时不再使用 */
const PWD_PROMPT_NEVER_LEGACY_KEY = 'smartdock:pwd-prompt-never';
function pwdPromptNeverKey(uid: string): string {
  return `${PWD_PROMPT_NEVER_PREFIX}${uid}`;
}
function readPwdPromptDismissed(): string {
  try {
    return sessionStorage.getItem(PWD_PROMPT_DISMISSED_KEY) ?? '';
  } catch {
    return '';
  }
}
function readPwdPromptNever(uid: string): boolean {
  if (!uid) return false;
  try {
    if (localStorage.getItem(pwdPromptNeverKey(uid)) === '1') return true;
    return localStorage.getItem(PWD_PROMPT_NEVER_LEGACY_KEY) === uid;
  } catch {
    return false;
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
  /** 本次登录已点过「不再提醒」（sessionStorage）或「以后不再提醒」（localStorage）；强制改密门开着时软提示不出现。
   *  两个存储值都是「点过的那个用户 id」，拿到用户信息后按「是不是本人」换算（见 getInfo） */
  const defaultPwdDismissed = ref(false);
  /** 是否勾过「以后不再提醒」（设置页「默认密码提醒」开关据此显示开 / 关） */
  const defaultPwdPermanentlyDismissed = ref(false);
  /** 演示模式板 Q7（2026-12-24）：true = 当前登录人是演示账号（后端按账号判定），界面显示顶部演示细条 */
  const demoAccount = ref(false);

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

  /**
   * 演示模式板 Q1（2026-12-24）：凭证已由演示登录接口拿到，这里只落本地登录态。
   * 不写「记住的账号」——演示账号不该覆盖用户记住的正式账号。之后与普通登录同路：路由守卫会去取登录人信息。
   */
  const acceptToken = (accessToken: string): void => {
    setToken(accessToken);
    token.value = accessToken;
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
      // 平台转向 Q4：服务端偏好（用户选择 → 租户默认 → 固定 ZCode）覆盖本机缓存；
      // 两个字段都在 getInfo 顶层下发（本人偏好不再挂在 user 上，多审回修 2026-12-14）
      if (data.themePalette !== undefined || data.themePaletteDefault !== undefined) {
        useSettingsStore().applyServerPalette(data.themePalette, data.themePaletteDefault);
      }
      // 后端没给这两个字段时按 false（旧版后端 / 字段还没上），门不生效
      pwdChangeRequired.value = data.pwdChangeRequired === true;
      defaultPwdPrompt.value = data.defaultPwdPrompt === true;
      // 演示模式板 Q7：后端说 true 才算演示账号；旧版后端没这个字段时按 false（细条不出现）
      demoAccount.value = data.demoAccount === true;
      // 「不再提醒」按人记：换了账号就不算数；本次登录与永久关闭分开存
      const uid = String(user.userId ?? '');
      defaultPwdPermanentlyDismissed.value = readPwdPromptNever(uid);
      defaultPwdDismissed.value = defaultPwdPermanentlyDismissed.value || (!!uid && readPwdPromptDismissed() === uid);
      return Promise.resolve();
    }
    return Promise.reject(err);
  };

  /** 只清本地登录态，不发登出请求。会话已被服务端踢掉时用（改密成功 / 顶号）：
   *  此时再调登出接口会先撞 401，触发全局「登录状态已过期」确认框。 */
  const clearSession = (): void => {
    const uid = String(userId.value || '');
    // 服务端登出会清动态租户，本地镜像在这统一清（覆盖 401 自动登出等所有退出路径）
    clearTenantMirror(uid);
    // 登出/切换账号：重置作用域运行态并清本人本机缓存（含草稿），同标签页下一账号不继承旧作用域/身份
    clearFullAccessTicket();
    try {
      resetScopeSession({ identity: { tenantId: String(tenantId.value || ''), userId: uid } });
    } catch {
      /* 作用域重置失败不阻断登出清理 */
    }
    // 请求头 X-Active-Tenant 会回退读 userStore.tenantId：清掉租户，B 账号不继承 A 的租户头
    // （userId 保留：401 重登跳转需要它给 redirect 盖「原登录者」归属章，见 request.ts）
    tenantId.value = '';
    token.value = '';
    roles.value = [];
    permissions.value = [];
    pwdChangeRequired.value = false;
    defaultPwdPrompt.value = false;
    defaultPwdDismissed.value = false;
    defaultPwdPermanentlyDismissed.value = false;
    // 换账号不继承演示身份：A 的演示细条不能挂到下一个登录的正式账号上
    demoAccount.value = false;
    try {
      sessionStorage.removeItem(PWD_PROMPT_DISMISSED_KEY);
    } catch {
      /* 隐私模式下写不了：不影响退出清理 */
    }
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

  /** 默认密码软提示：点 × 后的默认结果——只对本次登录的这个人生效，下次登录仍提醒 */
  const dismissDefaultPwdPrompt = () => {
    defaultPwdDismissed.value = true;
    const uid = String(userId.value ?? '');
    if (!uid) return;
    try {
      sessionStorage.setItem(PWD_PROMPT_DISMISSED_KEY, uid);
    } catch {
      /* 隐私模式下写不了：至少本次页面内不再显示 */
    }
  };

  /** 「以后不再提醒」：写入 localStorage，按用户 id 永久关闭；设置页可恢复 */
  const dismissDefaultPwdPromptForever = () => {
    defaultPwdDismissed.value = true;
    defaultPwdPermanentlyDismissed.value = true;
    const uid = String(userId.value ?? '');
    if (!uid) return;
    try {
      localStorage.setItem(pwdPromptNeverKey(uid), '1');
      if (localStorage.getItem(PWD_PROMPT_NEVER_LEGACY_KEY) === uid) {
        localStorage.removeItem(PWD_PROMPT_NEVER_LEGACY_KEY);
      }
    } catch {
      /* 隐私模式下写不了：至少本次页面内不再显示 */
    }
  };

  /** 设置页「默认密码提醒」开关恢复：清掉本次登录与当前用户的永久关闭记录（不动其他用户） */
  const restoreDefaultPwdPrompt = () => {
    defaultPwdDismissed.value = false;
    defaultPwdPermanentlyDismissed.value = false;
    const uid = String(userId.value ?? '');
    try {
      sessionStorage.removeItem(PWD_PROMPT_DISMISSED_KEY);
      if (uid) {
        localStorage.removeItem(pwdPromptNeverKey(uid));
        if (localStorage.getItem(PWD_PROMPT_NEVER_LEGACY_KEY) === uid) {
          localStorage.removeItem(PWD_PROMPT_NEVER_LEGACY_KEY);
        }
      }
    } catch {
      /* 隐私模式下写不了：至少本次页面内恢复显示 */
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
    defaultPwdPermanentlyDismissed,
    demoAccount,
    dismissDefaultPwdPrompt,
    dismissDefaultPwdPromptForever,
    restoreDefaultPwdPrompt,
    login,
    acceptToken,
    getInfo,
    logout,
    clearSession,
    setAvatar
  };
});
