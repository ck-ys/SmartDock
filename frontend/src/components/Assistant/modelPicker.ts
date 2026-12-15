/**
 * 模型选择器纯逻辑（2026-12-09 Q2-1，ZCode 同构）。
 *
 * <p>从 Composer.vue 抽出便于单测的五件：模型过滤（Q3 拍板后只搜当前厂商，与 ZCode 同款）、
 * 强度滑杆按 x 取档、厂商首字母标、入口文案（关闭=模型·档位，打开=选择模型）、视觉徽标只认 yes。</p>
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
