import type { AssistantTurn } from './useAssistant';

type UsageCharge = Pick<AssistantTurn, 'costCredits' | 'costWalletYuan'>;
type TurnUsage = UsageCharge & Pick<AssistantTurn, 'tokens' | 'costEstimated'>;
type UsageBreakdown = Pick<AssistantTurn, 'tokens' | 'costInputTokens' | 'costOutputTokens'>;
type UsageChipLabel = { prefix: string; value: string; unit: string };

const NUMERIC_TEXT = /^-?(?:\d+\.?\d*|\.\d+)$/;

function parseFiniteNumber(value: unknown): number | null {
  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : null;
  }
  if (typeof value === 'string') {
    const text = value.trim();
    if (!text || !NUMERIC_TEXT.test(text)) {
      return null;
    }
    const parsed = Number(text);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

/** cost_meta 计数入口归一：只接受有限非负安全整数，非法值返回 null（不伪装成 0）。 */
export function normalizeUsageCount(value: unknown): number | null {
  const parsed = parseFiniteNumber(value);
  return parsed != null && Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : null;
}

/** cost_meta 金额入口归一：只接受有限非负数字，避免渲染 toFixed 时抛异常。 */
export function normalizeUsageAmount(value: unknown): number | null {
  const parsed = parseFiniteNumber(value);
  return parsed != null && parsed >= 0 ? parsed : null;
}

export function formatUsageCount(tokens: number): string {
  if (Number.isFinite(tokens) && tokens >= 10_000) {
    return `${Math.round(tokens / 1_000) / 10} 万`;
  }
  return formatExactTokens(tokens);
}

export function formatExactTokens(tokens: number): string {
  return Number.isFinite(tokens) && tokens > 0 ? tokens.toLocaleString('en-US') : '0';
}

export function hasUsageCharge(turn: UsageCharge): boolean {
  return turn.costCredits > 0 || (turn.costWalletYuan ?? 0) > 0;
}

function formatWalletAmount(wallet: number): string {
  // 和明细按同一方式取四位，主行只省略分位以后的尾零。
  return Number(wallet.toFixed(4)).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 4 });
}

export function usageChipLabel(turn: TurnUsage): UsageChipLabel {
  if (turn.costCredits > 0) {
    return { prefix: '已扣', value: `${turn.costCredits}`, unit: '积分' };
  }
  const wallet = turn.costWalletYuan ?? 0;
  if (wallet > 0) {
    return { prefix: '已扣', value: `¥${formatWalletAmount(wallet)}`, unit: '' };
  }
  const tokens = turn.tokens ?? 0;
  if (tokens > 0) {
    const [value, scale] = formatUsageCount(tokens).split(' ');
    return { prefix: turn.costEstimated ? '约' : '', value, unit: scale ? `${scale} tokens` : 'tokens' };
  }
  return { prefix: '', value: '本轮明细', unit: '' };
}

export function usagePopupTitle(turn: UsageCharge): string {
  return hasUsageCharge(turn) ? '本轮扣费明细' : '本轮模型用量';
}

export function usageButtonTitle(turn: UsageCharge & Pick<AssistantTurn, 'costEstimated'>): string {
  if (hasUsageCharge(turn)) {
    return '本轮扣费明细（账本流水为准）';
  }
  return turn.costEstimated ? '本回合估算用量（模型未回传用量）；点击看明细' : '本回合模型用量（输入 + 输出，含上下文）；点击看明细';
}

export function hasUsageBreakdown(
  turn: UsageBreakdown
): turn is UsageBreakdown & { tokens: number; costInputTokens: number; costOutputTokens: number } {
  const input = turn.costInputTokens;
  const output = turn.costOutputTokens;
  const total = turn.tokens;
  if (input == null || output == null || total == null) {
    return false;
  }
  return (
    Number.isSafeInteger(input) &&
    input >= 0 &&
    Number.isSafeInteger(output) &&
    output >= 0 &&
    Number.isSafeInteger(total) &&
    total > 0 &&
    input + output === total
  );
}

export function usageNote(turn: Pick<AssistantTurn, 'costEstimated'>): string {
  return turn.costEstimated ? '模型未回传用量，数字按字数估算，仅供大概参考。' : '用量为本回合各次模型调用合计（输入含上下文与知识库资料）。';
}
