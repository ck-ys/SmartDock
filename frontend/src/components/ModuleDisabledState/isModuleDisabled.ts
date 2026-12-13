import { getBusinessErrorCode } from '@/utils/businessError';

/**
 * 识别「模块未开启」错误（工单 F1 §3.5）：
 * 业务接口返回 code=403、data.errorCode='MODULE_DISABLED'、data.moduleKey=<模块>。
 * request.ts 会把这种错误静默 reject（不弹通用 toast），页面用本函数挑出来显示内联空态。
 */
export interface ModuleDisabledInfo {
  moduleKey: string;
}

export function isModuleDisabledError(err: unknown): ModuleDisabledInfo | null {
  if (!err || typeof err !== 'object') return null;
  const e = err as any;
  const code = getBusinessErrorCode(err);
  if (code !== 403) return null;
  const data = e.data ?? e.response?.data?.data;
  if (!data || data.errorCode !== 'MODULE_DISABLED') return null;
  return { moduleKey: data.moduleKey == null ? '' : String(data.moduleKey) };
}
