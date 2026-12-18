/**
 * 「模型设置」节的纯函数（2026-12-16 业务走向板 Q2-1）。
 * 只做分组/展示口径/初始选中这些确定性判断，便于纯函数单测。
 */
import type { AiConfigVO, AiProviderPresetVO } from '@/api/smartdock/ai/types';

export interface ProviderGroups {
  builtin: AiProviderPresetVO[];
  custom: AiProviderPresetVO[];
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
