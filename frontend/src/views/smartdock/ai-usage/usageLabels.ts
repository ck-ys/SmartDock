/**
 * 用量明细展示口径（Q4.23）：
 * - 场景串分段人话映射（带 :th 后缀的会话串也识别）；
 * - 错误列在公共人话映射前补一条模型流式响应异常。
 */
import { humanizeAiError } from '@/utils/aiErrorText';

export function sceneLabel(scene?: string | null): string {
  if (!scene) return '--';
  return String(scene)
    .split('|')
    .map((seg) => {
      const m = seg.match(/^assist:chat:seq(\d+)(?::th[a-z0-9]+)?$/i);
      if (m) return `助手对话（第 ${m[1]} 轮）`;
      if (seg === 'sidecar:title') return '标题生成';
      if (seg === 'sidecar:followup') return '追问建议';
      if (seg === 'est') return '费用预估';
      return seg;
    })
    .join(' · ');
}

const USAGE_ERROR_LABELS: Array<{ re: RegExp; title: string }> = [{ re: /model stream error/i, title: '模型流式响应异常' }];

export function usageErrorTitle(msg?: string | null): string {
  const raw = String(msg ?? '').trim();
  if (!raw) return '';
  for (const rule of USAGE_ERROR_LABELS) {
    if (rule.re.test(raw)) return rule.title;
  }
  return humanizeAiError(raw).title;
}
