/**
 * AI 助手管理页人话文案纯函数（2026-12-29 页面缺陷审查 Q2.6 / Q2.8）。
 *
 * 把内部档位码（low / high / max）、上下文缩写（200K / 179K）、历史价换算术语与模型原始 ID
 * 统一换成用户看得懂的说法；未识别的模型 ID 去掉 `auto/`、`openrouter/` 这类接入前缀后给易读名称。
 */
import type { SubagentModelOptionVo } from '@/api/smartdock/assistant/subagent';

export const THINKING_TIER_LABELS: Readonly<Record<string, string>> = {
  low: '轻量',
  medium: '标准',
  high: '深度',
  max: '最高',
  minimal: '极简',
  none: '关闭',
  enabled: '开启',
  disabled: '关闭'
};

/** 思考档位码 → 中文名；未收录保留原文 */
export function thinkingTierLabel(code?: string | null): string {
  const raw = String(code ?? '').trim();
  if (!raw) return '（不可用）';
  return THINKING_TIER_LABELS[raw.toLowerCase()] || raw;
}

/** 「该模型能力 · 思考档位」一句人话：只写「快速：轻量 · 平衡：标准 · 深入：最高」，不拼 low/high/max */
export function thinkingTierSummary(
  semanticMap: Record<string, string> | null | undefined,
  semanticDefs: readonly { key: string; label: string }[]
): string {
  const parts = semanticDefs.map((s) => `${s.label}：${thinkingTierLabel(semanticMap?.[s.key])}`);
  return parts.join(' · ');
}

/** token 数 → 中文量级（200,000 → 「20 万」、179,000 → 「约 17.9 万」、1,000,000 → 「100 万」） */
export function tokenCountText(n?: number | null): string {
  const v = Number(n ?? 0);
  if (!Number.isFinite(v) || v <= 0) return '—';
  if (v % 10_000 === 0) {
    const w = v / 10_000;
    return `${Number.isInteger(w) ? w : Number(w.toFixed(1))} 万`;
  }
  if (v >= 10_000) {
    const w = Math.round((v / 10_000) * 10) / 10;
    return `约 ${w} 万`;
  }
  return v.toLocaleString('zh-CN');
}

export interface ModelPriceLike {
  billingMode?: string | null;
  currency?: string | null;
  unitPricePerCall?: number | null;
  inputPricePerMillion?: number | null;
  outputPricePerMillion?: number | null;
  creditPricingMode?: string | null;
  creditPerCall?: number | string | null;
  creditInputPerMillion?: number | string | null;
  creditOutputPerMillion?: number | string | null;
  creditCachedInputPerMillion?: number | string | null;
}

export function isLegacyFreeModel(o: Pick<ModelPriceLike, 'billingMode' | 'unitPricePerCall'>): boolean {
  return o.billingMode === 'FIXED_PER_CALL' && Number(o.unitPricePerCall ?? 1) === 0;
}

function num(v: number | string | null | undefined): string {
  if (v == null) return '';
  const n = Number(v);
  return Number.isFinite(n) ? String(n) : String(v);
}

/** 积分价主文案（不出现「历史价换算 / CNY」） */
export function creditPriceText(o: ModelPriceLike): { main: string; sub: string } {
  if (o.creditPricingMode === 'FREE' || isLegacyFreeModel(o)) {
    return { main: '免费', sub: o.creditPricingMode === 'FREE' ? '明确免费，不耗积分' : '旧按次 0 元，不耗积分' };
  }
  if (o.creditPricingMode === 'PER_CALL' && o.creditPerCall != null) {
    return { main: `按次 ${num(o.creditPerCall)} 积分/次`, sub: '每次调用扣' };
  }
  if (o.creditPricingMode === 'TOKEN' && o.creditInputPerMillion != null && o.creditOutputPerMillion != null) {
    const cached = o.creditCachedInputPerMillion != null ? ` / 缓存 ${num(o.creditCachedInputPerMillion)}` : '';
    return {
      main: '按量扣积分',
      sub: `每百万输入 ${num(o.creditInputPerMillion)} / 输出 ${num(o.creditOutputPerMillion)}${cached} 积分`
    };
  }
  if (o.currency === 'CNY') {
    return { main: '按人民币价折算', sub: '按 1 元 = 100 积分折算（沿用原人民币价）' };
  }
  return { main: '未配置', sub: '没填积分价，也没有人民币价' };
}

/** 人民币价主文案（统一写「¥x / ¥y」，去掉 CNY 前缀；非人民币币种在副句写中文名） */
export function cnyPriceText(o: ModelPriceLike): { main: string; sub: string } {
  if (o.currency === 'CNY' && o.inputPricePerMillion != null) {
    return { main: `¥${num(o.inputPricePerMillion)} / ¥${num(o.outputPricePerMillion ?? 0)}`, sub: '每百万输入 / 输出' };
  }
  if (o.billingMode === 'FIXED_PER_CALL' && o.unitPricePerCall != null) {
    return { main: `¥${Number(o.unitPricePerCall).toFixed(4)}/次`, sub: '每次调用' };
  }
  if (o.currency && o.inputPricePerMillion != null) {
    return {
      main: `${num(o.inputPricePerMillion)} / ${num(o.outputPricePerMillion ?? 0)}`,
      sub: o.currency === 'USD' ? '美元计价 · 钱包不可用' : '非人民币计价 · 钱包不可用'
    };
  }
  return { main: '无人民币价', sub: '' };
}

/**
 * 模型 ID → 界面显示名（纯展示，不改 configId 等接口值）：
 * - `auto/deepseek-v4.1-flash` → 「DeepSeek V4.1 Flash（自动路由）」
 * - `auto/hy4flash-free` → 「自动免费模型」
 * - `openrouter/free` → 「OpenRouter 免费模型」
 * - 其它带 `/` 的路由串 → 「末段易读名（厂商前缀）」
 * - 不带 `/` 的裸模型 ID（如 `deepseek-v4.1-flash`）→ 同样转成易读名
 */
export function modelIdDisplayName(modelName?: string | null): string {
  const raw = String(modelName ?? '').trim();
  if (!raw) return '';
  if (raw === 'openrouter/free') return 'OpenRouter 免费模型';
  if (raw === 'auto/hy4flash-free') return '自动免费模型';
  const slash = raw.indexOf('/');
  const prefix = slash >= 0 ? raw.slice(0, slash) : '';
  const rest = slash >= 0 ? raw.slice(slash + 1) : raw;
  const pretty = rest
    .split(/[-_\s]+/)
    .filter(Boolean)
    .map((seg) => {
      if (/^deepseek$/i.test(seg)) return 'DeepSeek';
      if (/^qwen/i.test(seg)) return seg.toUpperCase();
      if (/^glm/i.test(seg)) return seg.toUpperCase();
      if (/^v\d/i.test(seg)) return seg.toUpperCase().replace(/^V/, 'V');
      if (/^\d/.test(seg)) return seg;
      return seg.charAt(0).toUpperCase() + seg.slice(1);
    })
    .join(' ');
  if (!pretty) return raw;
  if (!prefix) return pretty;
  if (prefix === 'auto') return `${pretty}（自动路由）`;
  return `${pretty}（${prefix}）`;
}

/**
 * 子智能体模型选项显示名：有中文备注用中文备注（去掉「 · MAGPIE」这类原始模型+厂商后缀），
 * 否则用 modelIdDisplayName 转换 label/modelName 里的模型 ID。
 */
export function subagentModelDisplayLabel(
  option: Pick<SubagentModelOptionVo, 'label' | 'modelName' | 'provider'> | { label?: string; modelName?: string; provider?: string }
): string {
  const label = String(option.label ?? '').trim();
  if (label && /[一-龥]/.test(label)) {
    // 中文别名形如「深度求索 · DeepSeek」，保留中文首段
    const head = label.split(' · ')[0].trim();
    if (/[一-龥]/.test(head)) return head;
  }
  const base = modelIdDisplayName(option.modelName) || modelIdDisplayName(label);
  if (!base) return '模型';
  const provider = String(option.provider ?? '').trim();
  if (provider && provider.toUpperCase() === 'MAGPIE') return `${base} · 聚合通道`;
  if (provider && !label.includes(provider)) return `${base} · ${provider}`;
  return base;
}

/* ===== Q2.9 运行与存储：主视图只留人话，技术细节进「检测详情」 ===== */
import type { RuntimeLayerVo, RuntimeRowVo } from '@/api/smartdock/assistant/runtime';

const TECHNICAL_ROW_KEYS = new Set(['image', 'host-workspace', 'reason', 'no-direct-docker']);
const TECHNICAL_VALUE_RE = /(sha256:|\/opt\/|[A-Za-z]:[\\/]|\bdocker\b|docs\/sandbox\.md)/i;

/** 主视图里逐行的人话投影：技术行丢掉，路径类行换成不含具体路径的人话 */
function mainRow(r: RuntimeRowVo): RuntimeRowVo | null {
  if (TECHNICAL_ROW_KEYS.has(r.key)) return null;
  if (r.key === 'workspace-mapping') {
    const human =
      r.state === 'pass'
        ? '会话文件夹能原样带进小房间（内容一致）'
        : r.state === 'fail'
          ? '会话文件夹没能带进小房间——怎么修见下面「怎么接上」或检测详情'
          : '还没验到会话文件夹映射';
    return { ...r, value: human };
  }
  if (r.key === 'sandbox-reachable' && r.state === 'pass') {
    return { ...r, value: '已配置好，跑脚本由沙箱服务执行' };
  }
  if (TECHNICAL_VALUE_RE.test(String(r.label ?? '') + ' ' + String(r.value ?? ''))) return null;
  return r;
}

/** 沙箱路线一栏在主视图的人话投影（镜像摘要 / 宿主路径 / 原始报错 / docker 说明不进主卡） */
export function runtimeMainLayer(layer?: RuntimeLayerVo | null): RuntimeLayerVo | null {
  if (!layer) return null;
  const isProcess = layer.key === 'process';
  const rows = (layer.rows ?? []).map(mainRow).filter((r): r is RuntimeRowVo => !!r);
  if (isProcess) {
    return {
      ...layer,
      title: '运行助手的服务',
      badge: rows.some((r) => r.state === 'fail') ? '需注意' : '正常',
      note: '助手本身不直接操作容器，跑命令统一交给隔离沙箱。',
      rows
    };
  }
  return {
    ...layer,
    title: layer.title || '沙箱服务',
    badge: layer.badge || '在应答',
    note: '由独立沙箱服务报告；助手的脚本都在隔离小房间里运行。',
    rows
  };
}

/** 「检测详情」折叠区里给排障用的完整原始行（保留路径 / 摘要 / 进程说明） */
export function runtimeDetailRows(layer?: RuntimeLayerVo | null, _includeAll = true): RuntimeRowVo[] {
  return (layer?.rows ?? []).map((r) => ({ ...r }));
}
