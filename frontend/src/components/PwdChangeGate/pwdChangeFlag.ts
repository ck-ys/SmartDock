/**
 * 强制改密标记（工单 F2 §3.4）：user store 是已有文件，本批不改它；
 * 主审会给 `useUserStore()` 加 `pwdChangeRequired: boolean`。
 * 这里只放一个纯函数，方便单测「改完清标记」这条逻辑。
 */
export interface PwdFlagTarget {
  pwdChangeRequired?: boolean;
}

export function applyPwdFlag(userStore: PwdFlagTarget, flag: boolean): boolean {
  userStore.pwdChangeRequired = flag === true;
  return userStore.pwdChangeRequired;
}

/** 与 user store 里三个密码相关字段同形（只读，便于单测传字面量） */
export interface PwdNoticeState {
  pwdChangeRequired?: boolean;
  defaultPwdPrompt?: boolean;
  defaultPwdDismissed?: boolean;
}

/**
 * 默认密码软提示要不要出现（主审接线，2026-12-14）：还在用默认密码 + 没点过「不再提醒」
 * + 强制改密门没开着（门开着时弹窗已经盖住整页，再画一条提示是重复）。
 * 工作台顶栏与提示条组件共用这一份判断——顶栏要按它扣高度，两边不能各算各的。
 */
export function showDefaultPwdNotice(store: PwdNoticeState): boolean {
  return store.defaultPwdPrompt === true && store.defaultPwdDismissed !== true && store.pwdChangeRequired !== true;
}
