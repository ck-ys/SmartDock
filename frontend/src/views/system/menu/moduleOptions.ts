/**
 * 菜单「所属模块」（工单 F2 §3.6）：系统类菜单写 core，不随业务模块开关隐藏；
 * 其余值与后端 sys_module.module_key 同一套值域。
 */
export interface ModuleKeyOption {
  value: string;
  label: string;
}

export const MODULE_KEY_OPTIONS: ModuleKeyOption[] = [
  { value: 'core', label: '核心（不随业务模块开关）' },
  { value: 'profile', label: '画像' },
  { value: 'billing', label: '计费' },
  { value: 'risk', label: '风控' },
  { value: 'mission', label: '任务' },
  { value: 'file_security', label: '文件安全' }
];

const MODULE_KEY_SHORT: Record<string, string> = {
  core: '核心',
  profile: '画像',
  billing: '计费',
  risk: '风控',
  mission: '任务',
  file_security: '文件安全'
};

/** 列表「所属」列用短名；空值按 core 显示，未知值原样返回（不吞数据） */
export function moduleKeyLabel(key?: string | null): string {
  const value = String(key ?? '').trim() || 'core';
  return MODULE_KEY_SHORT[value] ?? value;
}
