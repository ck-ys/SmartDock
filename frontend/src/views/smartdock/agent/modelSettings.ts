/**
 * 「模型设置」节的纯函数（2026-12-16 业务走向板 Q2-1）。
 * 只做分组/展示口径/初始选中这些确定性判断，便于纯函数单测。
 */
import type { AiConfigVO, AiProviderPresetVO } from '@/api/smartdock/ai/types';

export interface ProviderGroups {
  builtin: AiProviderPresetVO[];
  custom: AiProviderPresetVO[];
}

export interface ProviderNavItem {
  provider: string;
  providerName: string;
  configured: boolean;
  preset: AiProviderPresetVO;
}

export interface ProviderNav {
  builtin: ProviderNavItem[];
  custom: ProviderNavItem[];
}

export function splitProviderGroups(presets: AiProviderPresetVO[]): ProviderGroups {
  const builtin: AiProviderPresetVO[] = [];
  const custom: AiProviderPresetVO[] = [];
  for (const p of presets) {
    if (p.provider === 'CUSTOM') custom.push(p);
    else builtin.push(p);
  }
  return { builtin, custom };
}

/**
 * WS-11 厂商导航：已接入的排前面并标「已接入」，未接入排后（组内保持原顺序）；
 * 自定义里两个同名「自定义」合并成一条（只要其中任一条已接入就算已接入），保留展示名。
 */
export function buildProviderNav(
  presets: AiProviderPresetVO[],
  isConfigured: (provider: string) => boolean
): ProviderNav {
  const all = presets.map((preset) => ({
    provider: preset.provider,
    providerName: preset.providerName || preset.provider,
    configured: isConfigured(preset.provider),
    preset
  }));
  const sortConfigured = (items: ProviderNavItem[]) =>
    items.map((item, idx) => ({ item, idx })).sort((a, b) => {
      const diff = Number(b.item.configured) - Number(a.item.configured);
      return diff || a.idx - b.idx;
    }).map((x) => x.item);

  const builtinRaw = all.filter((x) => !isCustomPreset(x.preset));
  const customRaw = all.filter((x) => isCustomPreset(x.preset));

  const mergedCustom = new Map<string, ProviderNavItem[]>();
  for (const item of customRaw) {
    const key = item.providerName || item.provider;
    const list = mergedCustom.get(key) || [];
    list.push(item);
    mergedCustom.set(key, list);
  }
  const custom = [...mergedCustom.values()].map((list) => {
    const configuredList = list.filter((x) => x.configured);
    const picked = configuredList[0] || list[0];
    return {
      provider: picked.provider,
      providerName: picked.providerName,
      configured: configuredList.length > 0,
      preset: picked.preset
    };
  });

  return { builtin: sortConfigured(builtinRaw), custom: sortConfigured(custom) };
}

function isCustomPreset(p: AiProviderPresetVO): boolean {
  return p.provider === 'CUSTOM' || p.providerName === '自定义';
}

/** 上下文窗口人话格式：1M/128K；空/0/负数=未设置（不编默认值） */
export function formatContextWindow(n?: number | string | null): string {
  if (n == null || n === '') return '未设置上下文';
  const v = Number(n);
  if (!Number.isFinite(v) || v <= 0) return '未设置上下文';
  if (v >= 1_000_000) {
    const m = v / 1_000_000;
    return `${Number.isInteger(m) ? m : m.toFixed(1)}M 上下文`;
  }
  if (v >= 1000) return `${Math.round(v / 1000)}K 上下文`;
  return `${v} 上下文`;
}

export function useTypeText(t?: string): string {
  if (t === 'EMBEDDING') return '向量化';
  if (t === 'CHAT') return 'AI 调用';
  return 'AI 调用';
}

/** 某厂商算不算「已接入」：有启用中的钥匙，或已有挂在该厂商下且带钥匙/接入的模型行 */
export function providerConfigured(
  provider: string,
  models: readonly Pick<AiConfigVO, 'provider' | 'accessConfigured' | 'apiKey' | 'apiKeyMask'>[],
  enabledKeysByProvider: Record<string, number> = {}
): boolean {
  if ((enabledKeysByProvider[provider] || 0) > 0) return true;
  return models.some(
    (m) => m.provider === provider && (m.accessConfigured === true || m.apiKey === '****' || !!m.apiKeyMask)
  );
}

/** 初始选中厂商：先挑已经有模型的，否则 DEEPSEEK（常见），再否则第一家 */
export function pickInitialProvider(presets: AiProviderPresetVO[], models: AiConfigVO[]): string {
  const names = presets.map((p) => p.provider);
  for (const p of names) {
    if (models.some((m) => m.provider === p)) return p;
  }
  if (names.includes('DEEPSEEK')) return 'DEEPSEEK';
  return names[0] || '';
}
