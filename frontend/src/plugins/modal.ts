import { MessageBoxData } from 'element-plus';
import { LoadingInstance } from 'element-plus/es/components/loading/src/loading';
let loadingInstance: LoadingInstance;

/**
 * 删除/清空类确认框（板 Q4 AI-02 / 2026-12-27）：
 * - 默认焦点放到「取消」，直接按回车不会误删；
 * - 确认按钮红字红边，文案说清楚是删除还是清空。
 * 只影响危险确认；发布、关闭任务等普通确认仍走原「确定」蓝色主按钮。
 */
export function isDestructiveConfirm(content: unknown): boolean {
  const text = String(content ?? '');
  return /删除|清空|强退|卸载|清除|覆盖/.test(text);
}

export function destructiveConfirmText(content: unknown): string {
  const text = String(content ?? '');
  if (text.includes('强退')) return '确认强退';
  if (text.includes('卸载')) return '确认卸载';
  if (text.includes('清空')) return '确认清空';
  if (text.includes('清除')) return '确认清除';
  if (text.includes('覆盖')) return '确认覆盖';
  return '确认删除';
}

export function buildConfirmOptions(content: unknown): Record<string, unknown> {
  const destructive = isDestructiveConfirm(content);
  return {
    confirmButtonText: destructive ? destructiveConfirmText(content) : '确定',
    cancelButtonText: '取消',
    type: 'warning',
    autofocus: !destructive,
    confirmButtonClass: destructive ? 'sd-msgbox-danger' : ''
  };
}

let dangerConfirmGuardInstalled = false;

/** 把焦点从确认按钮挪到「取消」：Element Plus 不暴露取消按钮 ref，等它完成首次聚焦后再挪 */
function focusConfirmCancelIfNeeded(destructive: boolean): void {
  if (!destructive) return;
  setTimeout(() => {
    const box = document.querySelector('.el-message-box');
    const cancel = box?.querySelector('.el-message-box__btns .el-button:not(.el-button--primary)');
    if (cancel instanceof HTMLElement && typeof cancel.focus === 'function') cancel.focus();
  }, 0);
}

/**
 * 直接调用 ElMessageBox.confirm 的页面（不经过 $modal.confirm）同样要防回车误删：
 * 在 Element Plus 入口统一加固——危险确认强制 autofocus=false、红字红边、焦点落到「取消」。
 * 兼容第二参数传 options / 传标题两种重载，不改调用方已有按钮文案。
 */
export function installDangerConfirmGuard(): void {
  if (dangerConfirmGuardInstalled) return;
  dangerConfirmGuardInstalled = true;
  const original = ElMessageBox.confirm.bind(ElMessageBox) as typeof ElMessageBox.confirm;
  (ElMessageBox as any).confirm = (message: any, titleOrOptions?: any, options?: any, appContext?: any) => {
    const secondIsOptions = titleOrOptions !== null && typeof titleOrOptions === 'object';
    const title = secondIsOptions ? '' : titleOrOptions;
    const callerOptions = (secondIsOptions ? titleOrOptions : options) || {};
    if (!isDestructiveConfirm(message)) {
      return secondIsOptions
        ? original(message, titleOrOptions, undefined, appContext)
        : original(message, title, options, appContext);
    }
    const callerClass = typeof callerOptions.confirmButtonClass === 'string' ? callerOptions.confirmButtonClass : '';
    const classes = new Set(callerClass.split(/\s+/).filter(Boolean));
    classes.add('sd-msgbox-danger');
    const merged = {
      ...buildConfirmOptions(message),
      ...callerOptions,
      autofocus: false,
      confirmButtonClass: Array.from(classes).join(' ')
    };
    const promise = secondIsOptions
      ? original(message, merged, undefined, appContext)
      : original(message, title, merged, appContext);
    focusConfirmCancelIfNeeded(true);
    return promise;
  };
}

export default {
  // 消息提示
  msg(content: any) {
    ElMessage.info(content);
  },
  // 错误消息
  msgError(content: any) {
    ElMessage.error(content);
  },
  // 成功消息
  msgSuccess(content: any) {
    ElMessage.success(content);
  },
  // 警告消息
  msgWarning(content: any) {
    ElMessage.warning(content);
  },
  // 弹出提示
  alert(content: any) {
    ElMessageBox.alert(content, '系统提示');
  },
  // 错误提示
  alertError(content: any) {
    ElMessageBox.alert(content, '系统提示', { type: 'error' });
  },
  // 成功提示
  alertSuccess(content: any) {
    ElMessageBox.alert(content, '系统提示', { type: 'success' });
  },
  // 警告提示
  alertWarning(content: any) {
    ElMessageBox.alert(content, '系统提示', { type: 'warning' });
  },
  // 通知提示
  notify(content: any) {
    ElNotification.info(content);
  },
  // 错误通知
  notifyError(content: any) {
    ElNotification.error(content);
  },
  // 成功通知
  notifySuccess(content: any) {
    ElNotification.success(content);
  },
  // 警告通知
  notifyWarning(content: any) {
    ElNotification.warning(content);
  },
  // 确认窗体
  confirm(content: any): Promise<MessageBoxData> {
    const destructive = isDestructiveConfirm(content);
    const promise = ElMessageBox.confirm(content, '系统提示', buildConfirmOptions(content));
    focusConfirmCancelIfNeeded(destructive);
    return promise;
  },
  // 提交内容
  prompt(content: any) {
    return ElMessageBox.prompt(content, '系统提示', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning'
    });
  },
  // 打开遮罩层
  loading(content: string) {
    loadingInstance = ElLoading.service({
      lock: true,
      text: content,
      background: 'rgba(0, 0, 0, 0.7)'
    });
  },
  // 关闭遮罩层
  closeLoading() {
    loadingInstance.close();
  }
};
