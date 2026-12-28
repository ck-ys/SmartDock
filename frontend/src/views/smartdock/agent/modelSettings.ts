/**
 * 「模型设置」节的纯函数（2026-12-16 业务走向板 Q2-1）。
 * 只做分组/展示口径/初始选中这些确定性判断，便于纯函数单测。
 */
import type { AiConfigVO, AiProviderPresetVO, AiTestResultVO } from '@/api/smartdock/ai/types';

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

/** Q4 左栏搜索：按厂商名 / provider 键不区分大小写筛选，保留分组结构 */
export function filterProviderNav(nav: ProviderNav, keyword: string): ProviderNav {
  const kw = (keyword || '').trim().toLowerCase();
  if (!kw) return nav;
  const match = (item: ProviderNavItem) =>
    item.providerName.toLowerCase().includes(kw) || item.provider.toLowerCase().includes(kw);
  return {
    builtin: nav.builtin.filter(match),
    custom: nav.custom.filter(match)
  };
}

/** Q4 搜索筛掉当前厂商时自动选首个匹配（预置优先）；无匹配时保持原详情 */
export function resolveFilteredActiveProvider(nav: ProviderNav, activeProvider: string, keyword: string): string {
  const kw = (keyword || '').trim().toLowerCase();
  if (!kw) return activeProvider;
  const filtered = filterProviderNav(nav, keyword);
  const visible = [...filtered.builtin, ...filtered.custom];
  if (visible.some((p) => p.provider === activeProvider)) return activeProvider;
  return visible[0]?.provider || activeProvider;
}

/** Q4 测试连接权限：与后台 ai-config 同口径 ownerGate && smartdock:ai:list（不是 canWrite 的 add/edit） */
export function canTestAiConnection(ownerGate: boolean, permissions?: readonly string[] | null): boolean {
  if (!ownerGate) return false;
  const p = permissions || [];
  return p.includes('*:*:*') || p.includes('smartdock:ai:list');
}

/** Q4 测试连接结果按 configId 对位（防筛选/下标错位）；老后端全无 configId 时才退回下标 */
export function mapHealthResultsByConfigId(
  models: readonly Pick<AiConfigVO, 'configId'>[],
  results: readonly AiTestResultVO[]
): Record<string, AiTestResultVO> {
  const map: Record<string, AiTestResultVO> = {};
  const missing = (r: AiTestResultVO) => r.configId == null || r.configId === '';
  for (const r of results) {
    if (r && !missing(r)) map[String(r.configId)] = r;
  }
  if (results.length > 0 && results.every((r) => r && missing(r))) {
    models.forEach((m, i) => {
      const r = results[i];
      if (r) map[String(m.configId)] = r;
    });
  }
  return map;
}

/** Q4 请求级失败（超时/网络/业务码非 200）：给本次所有目标模型写入失败结果，覆盖旧绿字并允许重试 */
export function failedHealthResultsByConfigId(
  models: readonly Pick<AiConfigVO, 'configId'>[],
  message?: string | null
): Record<string, AiTestResultVO> {
  const msg = (message || '').trim() || '测试连接失败';
  const map: Record<string, AiTestResultVO> = {};
  for (const m of models) {
    map[String(m.configId)] = { configId: m.configId, success: false, message: msg };
  }
  return map;
}

export interface HealthResultView {
  tone: 'ok' | 'fail';
  text: string;
  title: string;
}

/** Q4 行内测试结果文案：成功显示延迟、失败显示原因；完整说明进 title */
export function healthResultView(r?: AiTestResultVO | null): HealthResultView | null {
  if (!r) return null;
  if (r.success) {
    const ms = r.latencyMs != null && Number.isFinite(Number(r.latencyMs)) ? Math.round(Number(r.latencyMs)) : null;
    return {
      tone: 'ok',
      text: ms == null ? '连通' : `连通 ${ms}ms`,
      title: r.message || (ms == null ? '连通' : `连通，延迟 ${ms}ms`)
    };
  }
  const msg = (r.message || '').trim();
  return {
    tone: 'fail',
    text: msg ? `失败：${msg}` : '失败',
    title: msg || '测试连接失败'
  };
}
