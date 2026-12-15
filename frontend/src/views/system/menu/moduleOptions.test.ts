import { describe, expect, it } from 'vitest';
import { MODULE_KEY_OPTIONS, moduleKeyLabel } from './moduleOptions';

describe('菜单所属模块选项', () => {
  it('六个选项，值域与后端 module_key 一致', () => {
    expect(MODULE_KEY_OPTIONS.map((o) => o.value)).toEqual(['core', 'profile', 'billing', 'risk', 'mission', 'file_security']);
    expect(MODULE_KEY_OPTIONS.every((o) => o.label.trim().length > 0)).toBe(true);
  });

  it('空值按 core 显示为「核心」', () => {
    expect(moduleKeyLabel('')).toBe('核心');
    expect(moduleKeyLabel(undefined)).toBe('核心');
    expect(moduleKeyLabel(null)).toBe('核心');
  });

  it('已知模块显示短名，未知值原样返回', () => {
    expect(moduleKeyLabel('core')).toBe('核心');
    expect(moduleKeyLabel('profile')).toBe('画像');
    expect(moduleKeyLabel('file_security')).toBe('文件安全');
    expect(moduleKeyLabel('unknown_key')).toBe('unknown_key');
  });
});
