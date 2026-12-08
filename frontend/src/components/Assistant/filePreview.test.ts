import { afterEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import hljs from 'highlight.js';
import { renderMarkdown, paginate, parseCsvTable, csvPagerLabel, docKindOf, docTooLargeToRender, DOC_RENDER_MAX_BYTES } from './filePreview';

const HERE = path.dirname(fileURLToPath(import.meta.url));

/**
 * 写文件拍板板（2026-12-04）STEP 0 ⑥ / STEP 7：文件栏「预览」的分类型显示与前端消毒（Q13-1，防线 ⑦）。
 *
 * 说明文档用 markdown-it（不开「原生网页」）＋ DOMPurify 消毒；数据表用 papaparse（引号里的逗号不切列）；
 * 每页 100 行。DOMPurify 要有 DOM 才真的消毒——所以这个文件跑在 jsdom 里（没有 DOM 时它会原样放行，
 * 断言就会变成假绿）。
 *
 * @vitest-environment jsdom
 */
describe('说明文档预览：标题层级', () => {
  it('一级 / 二级标题落在不同层级', () => {
    const out = renderMarkdown('# 三张表对比\n\n## 一、口径说明\n\n正文');
    expect(out).toMatch(/<h1>三张表对比<\/h1>/);
    expect(out).toMatch(/<h2>一、口径说明<\/h2>/);
  });

  it('表格排成表格', () => {
    const out = renderMarkdown('| 口径 | 华东 |\n| --- | --- |\n| 销售额 | 1,204 |');
    expect(out).toMatch(/<table>/);
    expect(out).toMatch(/<th>口径<\/th>/);
    expect(out).toMatch(/<td>1,204<\/td>/);
  });
});

describe('说明文档预览：链接', () => {
  it('外链能点，新标签页打开，且带上防反向劫持的 rel', () => {
    const out = renderMarkdown('数据来源：[季度口径说明](https://example.com/doc)');
    expect(out).toMatch(/<a href="https:\/\/example\.com\/doc"[^>]*target="_blank"/);
    expect(out).toMatch(/rel="noopener noreferrer"/);
    expect(out).toContain('季度口径说明');
  });

  it('javascript: 伪协议链接不可点', () => {
    const out = renderMarkdown('[点我](javascript:alert(1))');
    expect(out).not.toMatch(/href="javascript:/i);
    expect(out).not.toContain('<script');
  });
});

describe('说明文档预览：藏脚本的文档不许被执行（防线 ⑦）', () => {
  /** 把渲染结果真的放进 DOM，再数危险元素——比在 HTML 字符串里搜关键字准（转义成文字的关键字是安全的） */
  function mount(html: string): HTMLElement {
    const host = document.createElement('div');
    document.body.appendChild(host);
    host.innerHTML = html;
    return host;
  }

  function assertNoActiveContent(host: HTMLElement) {
    expect(host.querySelector('img'), '没有图片元素').toBeNull();
    expect(host.querySelector('script')).toBeNull();
    expect(host.querySelector('iframe')).toBeNull();
    expect(host.querySelector('svg')).toBeNull();
    for (const el of host.querySelectorAll('*')) {
      for (const attr of el.attributes) {
        expect(attr.name.startsWith('on'), `${el.tagName} 带了 ${attr.name}`).toBe(false);
        expect(attr.value, `${attr.name}="${attr.value}"`).not.toMatch(/^\s*javascript:/i);
      }
    }
  }

  it('正文里的 <img src=x onerror=alert(1)> 只显示成文字，页面里没有图片元素、不弹框', () => {
    const host = mount(renderMarkdown('说明 <img src=x onerror=alert(1)> 结束'));
    assertNoActiveContent(host);
    expect(host.textContent).toContain('<img src=x onerror=alert(1)>');
    expect(host.textContent).toContain('说明');
    expect(host.textContent).toContain('结束');
  });

  it('原生 HTML 块（script / iframe / svg onload）整段当文字', () => {
    const host = mount(
      renderMarkdown('<script>alert(1)</script>\n\n<iframe src="https://evil.example"></iframe>\n\n<svg onload=alert(1)></svg>')
    );
    assertNoActiveContent(host);
    expect(host.textContent).toContain('<script>alert(1)</script>');
  });

  it('图片语法：不加载远程图片，显示地址', () => {
    const host = mount(renderMarkdown('![示意图](https://evil.example/pixel.png)'));
    expect(host.querySelector('img'), '不加载远程图片').toBeNull();
    expect(host.textContent).toContain('https://evil.example/pixel.png');
  });

  it('代码块：排成代码块，内容不执行', () => {
    const host = mount(renderMarkdown('```html\n<script>alert(1)</script>\n```'));
    expect(host.querySelector('pre code'), '排成代码块').not.toBeNull();
    assertNoActiveContent(host);
    expect(host.textContent).toContain('<script>alert(1)</script>');
  });

  it('事件属性混在链接文字里也不行', () => {
    const host = mount(renderMarkdown('<a href="https://ok.example" onclick="alert(1)">点我</a>'));
    assertNoActiveContent(host);
    expect(host.textContent).toContain('点我');
  });

  it('阳性对照：不走消毒的原始 HTML 里确实有危险元素（证明上面的「没有」是消毒的结果）', async () => {
    const { default: MarkdownIt } = await import('markdown-it');
    const raw = new MarkdownIt({ html: true }).render('说明 <img src=x onerror=alert(1)> 结束');
    const host = mount(raw);
    expect(host.querySelector('img'), '阳性对照：不消毒时确实有图片元素').not.toBeNull();
    expect(host.querySelector('img')!.hasAttribute('onerror')).toBe(true);
  });
});

describe('数据表预览：列数与分页', () => {
  const CSV = '日期,金额(万元),备注\n2026-01-01,"1,204",华信\n2026-01-02,3.86,"含,逗号"\n';

  it('列数对：引号里的逗号不切列', () => {
    const t = parseCsvTable(CSV);
    expect(t.headers).toEqual(['日期', '金额(万元)', '备注']);
    expect(t.rows).toHaveLength(2);
    expect(t.rows[0]).toEqual(['2026-01-01', '1,204', '华信']);
    expect(t.rows[1]).toEqual(['2026-01-02', '3.86', '含,逗号']);
  });

  it('没有表头分隔行 / 空内容也不炸', () => {
    expect(parseCsvTable('').rows).toHaveLength(0);
    expect(parseCsvTable('').headers).toEqual([]);
    const one = parseCsvTable('只有一列');
    expect(one.headers).toEqual(['只有一列']);
  });

  it('每页 100 行：第 2 页是第 101–200 行，最后一页只有剩下的', () => {
    const rows = Array.from({ length: 3208 }, (_, i) => [String(i)]);
    expect(paginate(rows, 100, 2).items).toHaveLength(100);
    expect(paginate(rows, 100, 2).items[0]).toEqual(['100']);
    expect(paginate(rows, 100, 2).pages).toBe(33);
    expect(paginate(rows, 100, 33).items).toHaveLength(8);
    expect(paginate(rows, 100, 1).items[0]).toEqual(['0']);
  });

  it('分页条文案：第 1–100 行 · 共 3,208 行', () => {
    expect(csvPagerLabel(1, 100, 3208)).toBe('第 1–100 行 · 共 3,208 行');
    expect(csvPagerLabel(33, 100, 3208)).toBe('第 3201–3208 行 · 共 3,208 行');
    expect(csvPagerLabel(1, 100, 0)).toBe('没有数据');
  });
});

describe('消毒入口守卫（防线 ⑦）', () => {
  it('renderMarkdown 的出口必须过 DOMPurify（删掉这层消毒 → 本测试红）', () => {
    // 行为断言测不出「消毒层被删」：markdown-it 关掉原生 HTML 后，危险标签本来就已成文字。
    // 这条守卫钉的是「出口仍在消毒」这个事实本身（与 hitlAuto 的源码守卫同款）。
    const src = fs.readFileSync(path.resolve(HERE, 'filePreview.ts'), 'utf8');
    const start = src.indexOf('export function renderMarkdown');
    expect(start, '找不到 renderMarkdown').toBeGreaterThan(-1);
    const end = src.indexOf('\n}', start);
    expect(end).toBeGreaterThan(start);
    expect(src.slice(start, end)).toMatch(/DOMPurify\.sanitize\(/);
  });
});

// 写文件总板 v1.2 Q9-1（2026-12-06）：点文件右边看什么——四类文档各用专门的查看器
describe('四类文档的分型（Q9-1）', () => {
  it('PDF / Word / Excel / PPT 各归各的查看器，后缀大小写都认', () => {
    expect(docKindOf('pdf')).toBe('pdf');
    expect(docKindOf('DOCX')).toBe('word');
    expect(docKindOf('doc')).toBe('word');
    expect(docKindOf('xlsx')).toBe('excel');
    expect(docKindOf('xls')).toBe('excel');
    expect(docKindOf('pptx')).toBe('slides');
    expect(docKindOf('PPT')).toBe('slides');
  });

  it('文本类不归文档查看器：md / csv / json / txt / 无后缀都返回 null（保持原来的文本预览）', () => {
    for (const ext of ['md', 'csv', 'json', 'txt', '', 'png', 'zip']) {
      expect(docKindOf(ext), `${ext} 不该走文档查看器`).toBeNull();
    }
  });

  it('W3c（裁定 10）：.py 当纯文本预览（不归文档查看器）；.zip 也不归（预览区给压缩包那句话）', () => {
    expect(docKindOf('py')).toBeNull();
    expect(docKindOf('zip')).toBeNull();
  });

  it('保险线：超过 20 MB 不渲染（等于/小于都照常画）', () => {
    expect(DOC_RENDER_MAX_BYTES).toBe(20 * 1024 * 1024);
    expect(docTooLargeToRender(DOC_RENDER_MAX_BYTES)).toBe(false);
    expect(docTooLargeToRender(DOC_RENDER_MAX_BYTES + 1)).toBe(true);
    // 字节数还没拿到时不能当成「太大」把预览挡住
    expect(docTooLargeToRender(null)).toBe(false);
    expect(docTooLargeToRender(undefined)).toBe(false);
  });
});

/**
 * 2026-12-06（预览上限放大到 1 MB 时补的前端优化）：代码块上色的开销上限。
 *
 * 「猜语言」（没写语言的围栏代码块）的开销 ≈ 字符数 × 候选语言数。原来的做法是整块 × 全部 192 种语言：
 * 512K 字符要 11 秒，而且大块基本认错（认成 awk / prolog / smali）。这里不看耗时（会抖），
 * 看的是「拿多少东西去猜、猜完给多少东西上色、额度用完后是不是纯文本且文字不丢」。
 */
describe('说明文档预览：代码块上色的开销上限', () => {
  // 盯「猜语言被调用了几次」的用例必须各自从零数起：默认配置下 spy 会跨用例留着，前一条的调用会算到后一条头上
  afterEach(() => {
    vi.restoreAllMocks();
  });

  const PYTHON = [
    'def load_rows(path: str, limit: int = 1000) -> list[dict]:',
    '    rows = []',
    '    with open(path, encoding="utf-8") as fh:',
    '        for idx, row in enumerate(csv.DictReader(fh)):',
    '            if idx >= limit:',
    '                break',
    '            if row.get("amount") and float(row["amount"]) > 0:',
    '                rows.append(row)',
    '    return rows',
  ].join('\n');
  const JSON_ROWS = [
    '{',
    '  "page": 1,',
    '  "size": 20,',
    '  "items": [',
    '    { "id": 1001, "name": "季度汇总", "amount": 1204.5, "ok": true, "tags": ["a", "b"] }',
    '  ]',
    '}',
  ].join('\n');

  /** 把一段代码循环凑到 n 个字符 */
  function growTo(snippet: string, n: number): string {
    let s = '';
    while (s.length < n) s += `${snippet}\n`;
    return s.slice(0, n);
  }

  /** 渲染结果里每个代码块的 HTML 正文（有 <span = 上过色） */
  function bodies(html: string): string[] {
    return [...html.matchAll(/<pre><code class="[^"]*">([\s\S]*?)<\/code><\/pre>/g)].map((m) => m[1]);
  }

  /** 每个代码块里的纯文字——上没上色都一样能跟原文比（围栏内容自带一个结尾换行，是 markdown-it 的口径） */
  function codeTexts(html: string): string[] {
    const host = document.createElement('div');
    host.innerHTML = html;
    return [...host.querySelectorAll('pre code')].map((el) => el.textContent ?? '');
  }

  it('没写语言的代码块：只在开头一小段、常见语言里猜，再按猜出的语言给整块上色', () => {
    const auto = vi.spyOn(hljs, 'highlightAuto');
    const named = vi.spyOn(hljs, 'highlight');
    const code = growTo(PYTHON, 100 * 1024);
    const out = renderMarkdown(`\`\`\`\n${code}\n\`\`\``);

    expect(bodies(out)[0], '整块都按 python 上色').toContain('<span class="hljs-keyword">def</span>');
    expect(auto).toHaveBeenCalledTimes(1);
    expect(auto.mock.calls[0][0].length).toBeLessThanOrEqual(2048);
    expect(Array.isArray(auto.mock.calls[0][1])).toBe(true);
    expect(named).toHaveBeenCalledTimes(1);
    expect(named.mock.calls[0][0].startsWith(code)).toBe(true);
    expect(named.mock.calls[0][0]).toHaveLength(code.length + 1);
    expect(named.mock.calls[0][1]).toMatchObject({ language: 'python' });
    expect(codeTexts(out)[0]).toBe(`${code}\n`);
  });

  it('认得更准：没写语言的大段 JSON 认成 json（原来认成 prolog）', () => {
    const out = renderMarkdown(`\`\`\`\n${growTo(JSON_ROWS, 8192)}\n\`\`\``);
    expect(bodies(out)[0]).toContain('<span class="hljs-attribute">page</span>');
  });

  it('写了语言的代码块照标签上色，不猜', () => {
    const auto = vi.spyOn(hljs, 'highlightAuto');
    const go = 'package main\n\nfunc join(parts []string) string {\n\treturn parts[0]\n}\n';
    const out = renderMarkdown(`\`\`\`go\n${go}\n\`\`\``);
    expect(bodies(out)[0]).toContain('<span class="hljs-keyword">func</span>');
    expect(auto).not.toHaveBeenCalled();
  });

  it('一次预览的上色额度有上限：用完以后其余代码块按纯文本显示，文字一个不少', () => {
    const big = growTo(JSON_ROWS, 60 * 1024);
    const block = `\`\`\`json\n${big}\n\`\`\``;
    const out = renderMarkdown([block, block, block].join('\n\n'));

    const parts = bodies(out);
    expect(parts).toHaveLength(3);
    expect(parts[0], '第一块上色').toContain('<span');
    expect(parts[1], '第二块也还在额度内').toContain('<span');
    expect(parts[2], '第三块额度不够：纯文本').not.toContain('<span');
    expect(codeTexts(out)).toEqual([`${big}\n`, `${big}\n`, `${big}\n`]);
  });

  it('单个就超过额度的代码块也是纯文本，文字一个不少', () => {
    const huge = growTo(PYTHON, 200 * 1024);
    const out = renderMarkdown(`\`\`\`\n${huge}\n\`\`\``);
    expect(bodies(out)[0]).not.toContain('<span');
    expect(codeTexts(out)[0]).toBe(`${huge}\n`);
  });

  it('额度每次渲染重新算：上一份用完了，不影响下一份', () => {
    const big = growTo(JSON_ROWS, 60 * 1024);
    renderMarkdown([`\`\`\`json\n${big}\n\`\`\``, `\`\`\`json\n${big}\n\`\`\``, `\`\`\`json\n${big}\n\`\`\``].join('\n\n'));
    const next = renderMarkdown(`\`\`\`\n${growTo(PYTHON, 4096)}\n\`\`\``);
    expect(bodies(next)[0]).toContain('<span class="hljs-keyword">def</span>');
  });
});

// ── 图片预览（预览页重做 Q8-3，2026-12-07）─────────────────────────────────────────────

describe('图片预览的两个纯函数（Q8-3）', () => {
  it('认得出 png / jpg / jpeg，大小写都行；svg 有意不收', async () => {
    const { isImageExt } = await import('./filePreview');
    expect(isImageExt('png')).toBe(true);
    expect(isImageExt('JPG')).toBe(true);
    expect(isImageExt('jpeg')).toBe(true);
    expect(isImageExt('svg'), 'SVG 能带脚本，白名单故意不收').toBe(false);
    expect(isImageExt('gif'), 'gif 不在白名单（后端也收不了）').toBe(false);
    expect(isImageExt('')).toBe(false);
  });

  it('文件名里的 @2x / @3x 认成倍率，认不出就是 1', async () => {
    const { imagePixelRatio } = await import('./filePreview');
    expect(imagePixelRatio('logo@2x.png')).toBe(2);
    expect(imagePixelRatio('dir/a/截图@3X.JPG')).toBe(3);
    expect(imagePixelRatio('logo.png')).toBe(1);
    expect(imagePixelRatio('a@0x.png'), '0 倍不是有效倍率').toBe(1);
    expect(imagePixelRatio('a@x.png')).toBe(1);
    expect(imagePixelRatio('')).toBe(1);
  });

  it('尺寸说明只写拿得到的部分，不编数字', async () => {
    const { imageSizeLine } = await import('./filePreview');
    expect(imageSizeLine(1280, 800, 89088)).toBe('1280 × 800 · 87.0 KB');
    expect(imageSizeLine(null, null, 512)).toBe('512 B');
    expect(imageSizeLine(null, null, null), '什么都没拿到就给空串').toBe('');
    expect(imageSizeLine(1280, 800, 89088, 2)).toBe('1280 × 800 · 87.0 KB · @2x');
  });

  it('图片渲染保险线与文档同一档 20 MB', async () => {
    const { imageTooLargeToRender, IMAGE_RENDER_MAX_BYTES } = await import('./filePreview');
    expect(IMAGE_RENDER_MAX_BYTES).toBe(20 * 1024 * 1024);
    expect(imageTooLargeToRender(IMAGE_RENDER_MAX_BYTES)).toBe(false);
    expect(imageTooLargeToRender(IMAGE_RENDER_MAX_BYTES + 1)).toBe(true);
    expect(imageTooLargeToRender(null), '拿不到大小不拦').toBe(false);
  });
});
