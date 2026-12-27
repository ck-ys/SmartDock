/**
 * 演示模式（演示模式板 Q1-1，2026-12-24 回执）：登录页要不要出「先体验演示账号」入口。
 *
 * 只有后端明确说「开关开着」才出；没读到、出错、开关关着一律不出——正式站登录页与现在完全一致。
 * 纯函数，便于单测；只凭 enabled 决定是否显示「进入演示」横条，登录名开关关着时即便后端多带也不显示。
 */
import { DemoConfig } from '@/api/types';

export function resolveDemoEntry(config?: DemoConfig | null): DemoConfig | null {
  return config?.enabled === true ? config : null;
}
