/**
 * 专家包卡片图标（按 packageId 固定映射，取不到回落 Box）。
 *
 * 用 `@element-plus/icons-vue` 现成图标；图标只作识别辅助，不承载业务含义。
 */
import type { Component } from 'vue';
import {
  Box,
  Calendar,
  ChatDotRound,
  CopyDocument,
  Document,
  FirstAidKit,
  OfficeBuilding,
  Promotion,
  Reading,
  Search,
  Tools,
  User,
  Wallet
} from '@element-plus/icons-vue';

export type PackIconKey =
  | 'Tools'
  | 'ChatDotRound'
  | 'Promotion'
  | 'CopyDocument'
  | 'Reading'
  | 'Search'
  | 'FirstAidKit'
  | 'User'
  | 'Wallet'
  | 'OfficeBuilding'
  | 'Document'
  | 'Calendar'
  | 'Box';

const ICON_BY_PACKAGE: Record<string, PackIconKey> = {
  'software-engineering': 'Tools',
  'product-requirements': 'ChatDotRound',
  'marketing-content': 'Promotion',
  'thinking-decision': 'CopyDocument',
  'academic-paper': 'Reading',
  'research-insight': 'Search',
  'health-medical': 'FirstAidKit',
  'social-casework': 'User',
  'finance-accounting': 'Wallet',
  'enterprise-management': 'OfficeBuilding',
  'document-office': 'Document',
  'project-management': 'Calendar'
};

const COMPONENTS: Record<PackIconKey, Component> = {
  Tools,
  ChatDotRound,
  Promotion,
  CopyDocument,
  Reading,
  Search,
  FirstAidKit,
  User,
  Wallet,
  OfficeBuilding,
  Document,
  Calendar,
  Box
};

/** 纯函数：packageId → 图标键名（固定映射，未知回落 Box） */
export function packIconKey(packageId: string | null | undefined): PackIconKey {
  const id = String(packageId ?? '').trim();
  return (id && ICON_BY_PACKAGE[id]) || 'Box';
}

/** 纯函数：packageId → 可直接给 `<component :is>` 的图标组件 */
export function packIconComponent(packageId: string | null | undefined): Component {
  return COMPONENTS[packIconKey(packageId)];
}
