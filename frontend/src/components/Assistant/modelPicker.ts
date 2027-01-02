/**
 * 模型选择器纯逻辑（2026-12-09 Q2-1，ZCode 同构；Q5-1 补跨任务沿用标签与提示）。
 *
 * <p>从 Composer.vue 抽出便于单测：模型过滤（Q3 拍板后只搜当前厂商，与 ZCode 同款）、
 * 强度滑杆按 x 取档、厂商首字母标、入口文案（关闭=模型·档位，打开=选择模型）、视觉徽标只认 yes，
 * 以及 Q5 行标签 / pin 计算 / 提示行文案。</p>
 *
 * @author smartdock
 */

export interface PickerOptionLike {
  provider?: unknown;
  modelName?: unknown;
}

/** 模型过滤：只搜当前视图厂商（Q3 已拍「只搜当前供应商」）；名称包含，忽略大小写 */
export function filterPickerModels<T extends PickerOptionLike>(options: T[], query: string, viewProvider: string): T[] {
  const q = String(query || '').trim().toLowerCase();
  const provider = String(viewProvider ?? '');
  const scoped = options.filter((o) => String(o.provider ?? '') === provider);
  if (!q) {
    return scoped;
  }
  return scoped.filter((o) => String(o.modelName ?? '').toLowerCase().includes(q));
}

/**
 * 强度滑杆点按位置 → 档位下标（三档=0/1/2）。
 * 轨道左右各留 14px（白钮半径），超出两端夹到首/末档。
 */
export function effortIndexFromPointer(clientX: number, rectLeft: number, rectWidth: number, stops: number): number {
  const n = Math.max(2, Math.floor(stops));
  const inner = Math.max(1, rectWidth - 28);
  const ratio = Math.min(1, Math.max(0, (clientX - rectLeft - 14) / inner));
  return Math.round(ratio * (n - 1));
}

/** 厂商行 logo 字：取名称首字符（中文取首字，英文转大写） */
export function initialOf(name: string): string {
  const s = String(name || '').trim();
  return s ? s.slice(0, 1).toUpperCase() : '·';
}

/** 入口 pill 文案：打开时固定「选择模型」（源码行为），关闭时回模型名·档位 */
export function pickerTriggerLabel(open: boolean, comboLabel: string): string {
  return open ? '选择模型' : comboLabel;
}

/** 视觉徽标只在能力目录明确 supportsImage=true 时显示（未知/失败一律不显示，不猜） */
export function visionBadgeOn(state: 'yes' | 'no' | undefined): boolean {
  return state === 'yes';
}

export interface DefaultOutsideScopeInput {
  /** 本会话是否钉了具体模型 */
  hasPin: boolean;
  /** 租户默认模型 config_id（model-choice.assistantDefaultConfigId） */
  defId: string | null;
  /** 当前选项清单里的 config_id（已按自选范围过滤） */
  optionIds: readonly string[];
  /** model-choice.defaultSelectable：默认行按【未过滤】可用池判真伪 */
  defaultSelectable: boolean | undefined;
  /** model-choice.defaultModelName：默认行真名（options 不含它时仍下发） */
  defaultModelName: string;
}

/**
 * 药丸显示名兜底：管理员把默认行裁出自选白名单（switch_scope 不含它）但调用链仍直通时，
 * effectiveRow 会落到「上次/首行」——药丸必须写默认真名，否则显示与实际调用的不是同一个模型。
 * 其余情形返回 null，调用方保持原回退链（pin → 默认 → 上次 → 首行）。
 */
export function defaultOutsideScopeName(input: DefaultOutsideScopeInput): string | null {
  if (input.hasPin || !input.defId) {
    return null;
  }
  if (input.optionIds.includes(String(input.defId))) {
    return null;
  }
  if (input.defaultSelectable === false) {
    return null; // 真不可用走「默认模型不可用」
  }
  return input.defaultModelName || null;
}

/** 模型行标签：默认行永远只显示「默认」；手选的非默认 pin 行显示「上次使用」；其余无标签 */
export type ModelRowTag = '' | 'default' | 'last';

export function modelRowTag(
  configId: string | number | null | undefined,
  defaultConfigId: string | null,
  pin: string | null
): ModelRowTag {
  if (configId == null || configId === '') {
    return '';
  }
  const id = String(configId);
  if (defaultConfigId && id === String(defaultConfigId)) {
    return 'default';
  }
  if (pin && id === pin) {
    return 'last';
  }
  return '';
}

export function modelRowTagLabel(tag: ModelRowTag): string {
  if (tag === 'default') {
    return '默认';
  }
  if (tag === 'last') {
    return '上次使用';
  }
  return '';
}

/** 点选一行后的新 pin：选中的是默认行就清 pin（恢复跟随管理员默认），否则钉住所选模型 */
export function nextModelPin(picked: string | null, defaultConfigId: string | null): string | null {
  if (!picked) {
    return null;
  }
  if (defaultConfigId && picked === String(defaultConfigId)) {
    return null;
  }
  return picked;
}

/** 旧 pin 自愈：选项未加载（空清单）时不误删；已加载但命中不到（下线/无权限）就清空回落默认 */
export function healModelPin(pin: string | null, optionIds: readonly string[]): string | null {
  if (!pin) {
    return null;
  }
  if (!optionIds.length) {
    return pin;
  }
  return optionIds.includes(pin) ? pin : null;
}

export interface LegacyModelPinStorage {
  readonly length: number;
  key(index: number): string | null;
  getItem(key: string): string | null;
}

/**
 * 升级兼容（Q5-1 键从「每任务」收敛为「按账号」）：新键为空时，
 * 从旧键（新键前缀 + `:<threadId>`）里收回最近一条非空 pin，并返回旧键清单供清理。
 */
export function adoptLegacyModelPin(
  baseKey: string,
  storage: LegacyModelPinStorage
): { pin: string; legacyKeys: string[] } | null {
  const prefix = `${baseKey}:`;
  const legacyKeys: string[] = [];
  let pin: string | null = null;
  for (let i = 0; i < storage.length; i += 1) {
    const key = storage.key(i);
    if (!key || !key.startsWith(prefix) || key.length === prefix.length) {
      continue;
    }
    legacyKeys.push(key);
    const value = storage.getItem(key);
    if (value) {
      pin = value;
    }
  }
  return pin ? { pin, legacyKeys } : null;
}

export interface ModelPickerHintInput {
  /** switch = 从 Q4 卡片「换一个模型」打开；normal = 平时点开选择器 */
  mode: 'switch' | 'normal';
  hasPin: boolean;
  defaultProviderLabel?: string;
  /** 默认模型那一行是否就在当前视图厂商里（是则用「点它就回到默认」句式） */
  defaultInView?: boolean;
  /** 当前视图厂商显示名（用于内嵌在提示句里） */
  viewProviderLabel?: string;
}

/** 选择器底部说明行：Q4 切换模式只讲切换不自动重发；普通模式讲 Q5 沿用「上次使用」 */
export function modelPickerHint(input: ModelPickerHintInput): string {
  if (input.mode === 'switch') {
    return '选中只切换模型，不自动重发；回到卡片点「再问一次」';
  }
  if (!input.hasPin) {
    return '新任务会跟随管理员设的默认模型';
  }
  if (input.defaultInView) {
    const view = String(input.viewProviderLabel || '').trim();
    const where = view ? `你在 ${view} 里` : '当前厂商里';
    return `这一行是管理员设的默认模型。点它就回到默认；不点的话，新任务会沿用${where}「上次使用」的那一行。`;
  }
  const provider = String(input.defaultProviderLabel || '').trim();
  if (provider) {
    return `新任务会沿用「上次使用」这一行。想回到管理员设的默认模型：在厂商里切回 ${provider}，选带「默认」标签的那一行。`;
  }
  return '新任务会沿用「上次使用」这一行。想回到管理员设的默认模型：在厂商里切到默认模型所在厂商，选带「默认」标签的那一行。';
}
