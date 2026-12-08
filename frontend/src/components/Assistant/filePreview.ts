/**
 * 文件预览的分类型渲染（写文件拍板板 Q13-1，2026-12-04；防线 ⑦ 前端消毒）。
 *
 * 说明文档：markdown-it 关掉原生 HTML（html:false）＋ DOMPurify 再消一遍毒；外链一律新标签页
 * 并带 rel=noopener noreferrer；图片语法不加载远程图片，只显示地址（防像素追踪与恶意图）。
 * 数据表：papaparse 拆列（引号里的逗号不切），每页 100 行。
 */
import MarkdownIt from 'markdown-it';
import DOMPurify from 'dompurify';
import Papa from 'papaparse';
import hljs from 'highlight.js';

function escapeHtml(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

// ── 代码块上色的开销上限（2026-12-06，预览上限放大到 1 MB 时补的前端优化） ─────────────────
// 「猜语言」（没写语言的围栏代码块）的开销 ≈ 字符数 × 候选语言数。原来的做法是整块 × 全部 192 种语言：
// 512K 字符的块要 11 秒，而且大块基本认错（认成 awk / prolog / smali）。改成这样：
// ① 只在开头一小段里猜、只在常见语言里猜（8K 的块从 160–680 ms 降到 4–15 ms，还认得更准：
//    json / sql / yaml 原来认成 prolog / oxygene / dts），猜出来再按这个语言给整块上色
//    （比一路猜便宜 20–60 倍：512K 的块 11 秒 → 185 ms）；
// ② 一次预览的「上色额度」用完以后，其余代码块按纯文本显示——不让「能读到」变成「点开就卡」。

/** 猜语言只看开头这么多字符（够认了；开销跟字符数成正比） */
const DETECT_SAMPLE_CHARS = 2048;
/** 猜一次语言折合多少字符的上色额度（按实测开销折算：一次 4–15 ms，约等于给 16K 字符上色） */
const DETECT_COST_CHARS = 16 * 1024;
/** 一次预览总共给这么多字符的代码上色，用完以后其余代码块按纯文本显示 */
const HIGHLIGHT_BUDGET_CHARS = 128 * 1024;
/** 没写语言时只在这些常见语言里猜；别的语言在围栏上写明即可（写了语言的一律照标的上色） */
const DETECT_LANGUAGES = [
  'javascript', 'typescript', 'python', 'java', 'json', 'bash', 'sql', 'xml', 'css', 'yaml',
  'c', 'cpp', 'csharp', 'go', 'rust', 'php', 'ruby', 'kotlin', 'dockerfile', 'ini', 'diff', 'powershell',
];
/** 本次渲染还剩多少上色额度（renderMarkdown 每次开头重置；渲染是同步的，不会被别的渲染插队） */
let highlightBudget = 0;

/** 取开头 n 个字符，落在整行上（别把一行切成半截再拿去猜语言） */
function headLines(code: string, n: number): string {
  if (code.length <= n) return code;
  const cut = code.lastIndexOf('\n', n);
  return code.slice(0, cut > n / 2 ? cut : n);
}

function highlight(code: string, lang: string): string {
  let body = escapeHtml(code);
  try {
    if (lang && hljs.getLanguage(lang)) {
      // 写了语言：照标的上色（开销只跟字符数成正比）
      if (code.length <= highlightBudget) {
        body = hljs.highlight(code, { language: lang }).value;
        highlightBudget -= code.length;
      }
    } else if (DETECT_COST_CHARS <= highlightBudget) {
      highlightBudget -= DETECT_COST_CHARS;
      const guess = hljs.highlightAuto(headLines(code, DETECT_SAMPLE_CHARS), DETECT_LANGUAGES);
      if (guess.language && code.length <= highlightBudget) {
        body = hljs.highlight(code, { language: guess.language, ignoreIllegals: true }).value;
        highlightBudget -= code.length;
      }
    }
  } catch {
    body = escapeHtml(code);
  }
  return `<pre><code class="hljs${lang ? ` language-${escapeHtml(lang)}` : ''}">${body}</code></pre>`;
}

const md = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true,
  highlight,
});

const defaultLinkOpen = md.renderer.rules.link_open
  ?? ((tokens, idx, options, _env, self) => self.renderToken(tokens, idx, options));

md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
  const token = tokens[idx];
  token.attrSet('target', '_blank');
  token.attrSet('rel', 'noopener noreferrer');
  return defaultLinkOpen(tokens, idx, options, env, self);
};

// 图片语法降级成「地址文字」：不加载远程图片（预览区不需要图，也不该向第三方发请求）
md.renderer.rules.image = (tokens, idx) => {
  const token = tokens[idx];
  const src = String(token.attrGet('src') ?? '');
  const alt = String(token.content ?? '');
  return `<span class="fp-img-alt">${alt ? `${escapeHtml(alt)}：` : ''}${escapeHtml(src)}</span>`;
};

/** markdown → 消毒后的 HTML（html:false 时原生标签已经是文字，DOMPurify 再兜一层） */
export function renderMarkdown(src: string): string {
  highlightBudget = HIGHLIGHT_BUDGET_CHARS;
  const raw = md.render(src ?? '');
  // DOMPurify 默认不放行 target（会把新标签页属性剥掉），显式加回；rel 本身在默认白名单里
  return DOMPurify.sanitize(raw, { USE_PROFILES: { html: true }, ADD_ATTR: ['target'] });
}

export interface CsvTable {
  headers: string[];
  rows: string[][];
}

/** CSV → 表头 + 数据行（第一行当表头；空内容返回空表） */
export function parseCsvTable(src: string): CsvTable {
  const text = (src ?? '').trim();
  if (!text) {
    return { headers: [], rows: [] };
  }
  const parsed = Papa.parse<string[]>(text, { skipEmptyLines: true });
  const data = (parsed.data ?? []).map((row) => row.map((cell) => (cell == null ? '' : String(cell))));
  if (data.length === 0) {
    return { headers: [], rows: [] };
  }
  const [headers, ...rows] = data;
  return { headers, rows };
}

/** 分页（页码从 1 起） */
export function paginate<T>(rows: T[], pageSize: number, page: number): { items: T[]; pages: number } {
  const size = Math.max(1, pageSize);
  const pages = Math.ceil(rows.length / size);
  const safePage = Math.min(Math.max(1, page), Math.max(1, pages));
  const from = (safePage - 1) * size;
  return { items: rows.slice(from, from + size), pages };
}

/** 分页条文案：第 1–100 行 · 共 3,208 行；没有数据 */
export function csvPagerLabel(page: number, pageSize: number, total: number): string {
  if (total <= 0) {
    return '没有数据';
  }
  // 行区间写裸数字（读的时候是「第 3201–3208 行」），只有总数带千分位（和表尾「共 3,208 行」对得上）
  const from = (page - 1) * pageSize + 1;
  const to = Math.min(page * pageSize, total);
  return `第 ${from}–${to} 行 · 共 ${total.toLocaleString('en-US')} 行`;
}

// ── 四类文档的右栏预览（写文件总板 v1.2 Q9-1，2026-12-06） ─────────────────────────
// 口径：PDF 一页一页翻；Word 按排版显示；Excel 画成表格；PPT 先在后端转成 PDF 再显示
// （PPT 的前端渲染库许可有坑，板上已定「转 PDF」，见 Q9 的四条路）。
// 文本预览的读取上限由后端配置（assistant.workspace.preview-limit-bytes，默认 1 MB）；
// 超了只给一句话、不渲染半截。四类文档按整份渲染，另设 20 MB 保险——再大就别在浏览器里画了。

export type DocKind = 'pdf' | 'word' | 'excel' | 'slides';

/**
 * 排版渲染的保险线（2026-12-06 用户要求放大预览上限时补的前端优化）：
 * Markdown 整份转 DOM、JSON 整棵建组件都是线性开销，512 KB 字符以上先按纯文本显示，
 * 下载后完整看——不让「能读到」变成「点开就卡」。
 */
export const FORMAT_RENDER_MAX_CHARS = 512 * 1024;

/** 只认这几种后缀；不认识的返回 null（按文本 / 原文显示，保持老样子） */
export function docKindOf(ext: string): DocKind | null {
  switch ((ext || '').toLowerCase()) {
    case 'pdf':
      return 'pdf';
    case 'doc':
    case 'docx':
      return 'word';
    case 'xls':
    case 'xlsx':
      return 'excel';
    case 'ppt':
    case 'pptx':
      return 'slides';
    default:
      return null;
  }
}

/** 文档预览的保险线：超过就不在右栏画了（上传本身有 10 MB 上限，转换结果可能更大） */
export const DOC_RENDER_MAX_BYTES = 20 * 1024 * 1024;

export function docTooLargeToRender(bytes: number | null | undefined): boolean {
  return typeof bytes === 'number' && bytes > DOC_RENDER_MAX_BYTES;
}

// ── 图片预览（预览页重做 Q8-3，2026-12-07）────────────────────────────────────────────

/**
 * 图片后缀：与后端 {@code WorkspacePaths.IMAGE_EXTENSIONS} 同一份白名单。
 * <b>svg 有意不收</b>——SVG 里能带 &lt;script&gt;，当附件下载没事，内联进页面就多一条注入面；
 * 本仓的图片预览只认位图。
 */
export const IMAGE_EXTS = ['png', 'jpg', 'jpeg'];

export function isImageExt(ext: string): boolean {
  return IMAGE_EXTS.includes((ext || '').toLowerCase());
}

/** 图片预览的保险线：超过就不在浏览器里解了（列图和放大层都拦） */
export const IMAGE_RENDER_MAX_BYTES = 20 * 1024 * 1024;

export function imageTooLargeToRender(bytes: number | null | undefined): boolean {
  return typeof bytes === 'number' && bytes > IMAGE_RENDER_MAX_BYTES;
}

/**
 * 文件名的倍率后缀（照 ZCode `getImagePreviewPixelRatio`）：{@code logo@2x.png} →
 * 显示的「实际大小」要按 1/2 折算，否则用户会觉得被放大了一倍。
 * 认不出来返回 1。
 */
export function imagePixelRatio(path: string): number {
  const name = (path || '').split('/').pop() ?? '';
  const m = /@(\d+(?:\.\d+)?)x\.[^.]+$/i.exec(name);
  if (!m) {
    return 1;
  }
  const ratio = Number(m[1]);
  return Number.isFinite(ratio) && ratio > 0 ? ratio : 1;
}

/** 图片尺寸说明：「1280 × 800 · 86 KB · @2x」——尺寸拿不到就给空串里那部分（不编数字） */
export function imageSizeLine(width: number | null, height: number | null, bytes: number | null, ratio = 1): string {
  const parts: string[] = [];
  if (width && height) {
    parts.push(`${width} × ${height}`);
  }
  if (typeof bytes === 'number' && bytes > 0) {
    parts.push(bytes < 1024 ? `${Math.round(bytes)} B` : `${(bytes / 1024).toFixed(1)} KB`);
  }
  if (ratio > 1) {
    parts.push(`@${ratio}x`);
  }
  return parts.join(' · ');
}
