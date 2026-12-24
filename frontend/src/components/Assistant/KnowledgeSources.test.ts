/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import KnowledgeSources from './KnowledgeSources.vue';
import type { KnowledgeReference } from './knowledgeRefs';

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 4): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(sources: KnowledgeReference[], hotRef = 0): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(KnowledgeSources, { sources, hotRef })
  });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

const REF_A: KnowledgeReference = {
  index: 1,
  fileName: '员工手册2026.pdf',
  snippet: '职工累计工作满 1 年不满 10 年的，年休假 5 天。',
  page: 12,
  kbName: '制度手册',
  score: 0.86,
  sourceUrl: 'https://kb.example.com/doc/1'
};

const REF_B: KnowledgeReference = {
  index: 2,
  fileName: '考勤与休假制度.docx',
  snippet: '年休假申请需提前 3 个工作日在 OA 提交。',
  kbName: '制度手册',
  score: 0.79
};

describe('KnowledgeSources：来源卡渲染', () => {
  it('渲染编号、文件名、片段、页码（有才显示）、知识库名、相关度与查看原文链接', async () => {
    const root = await mount([REF_A, REF_B]);
    const cards = root.querySelectorAll('.ks-card');
    expect(cards.length).toBe(2);
    expect(root.textContent).toContain('参考资料');
    const a = cards[0] as HTMLElement;
    expect(a.getAttribute('data-ref')).toBe('1');
    expect(a.querySelector('.ks-num')?.textContent?.trim()).toBe('1');
    expect(a.querySelector('.ks-name')?.textContent).toContain('员工手册2026.pdf');
    expect(a.querySelector('.ks-page')?.textContent).toContain('第 12 页');
    expect(a.querySelector('.ks-snippet')?.textContent).toContain('年休假 5 天');
    expect(a.querySelector('.ks-kb')?.textContent).toBe('制度手册');
    expect(a.querySelector('.ks-score')?.textContent).toContain('0.86');
    const link = a.querySelector('a.ks-link') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toBe('https://kb.example.com/doc/1');
    expect(link.getAttribute('target')).toBe('_blank');
    expect(link.getAttribute('rel')).toContain('noopener');
    expect(link.textContent).toContain('查看原文');

    const b = cards[1] as HTMLElement;
    expect(b.querySelector('.ks-page')).toBeNull();
    expect(b.querySelector('a.ks-link')).toBeNull();
    expect(b.textContent).not.toContain('第 12 页');
  });

  it('危险 sourceUrl（javascript:）绝不渲染成链接', async () => {
    const root = await mount([{ ...REF_A, sourceUrl: 'javascript:alert(1)' }]);
    expect(root.querySelector('a.ks-link')).toBeNull();
    expect(root.querySelector('a')).toBeNull();
  });

  it('片段按纯文本展示，不解析 HTML、不执行脚本', async () => {
    const root = await mount([
      { index: 1, fileName: '<img src=x onerror=alert(1)>.pdf', snippet: '<script>alert(1)</script><b>加粗</b>' }
    ]);
    expect(root.querySelector('img')).toBeNull();
    expect(root.querySelector('script')).toBeNull();
    expect(root.querySelector('b')).toBeNull();
    expect(root.textContent).toContain('<script>alert(1)</script>');
    expect(root.querySelector('.ks-name')?.textContent).toContain('<img src=x onerror=alert(1)>.pdf');
  });

  it('长片段默认截断，点展开看全文、再点收起；短片段不出展开钮', async () => {
    const long = '这是一段很长的知识库片段。'.repeat(20);
    const root = await mount([
      { index: 1, fileName: 'long.pdf', snippet: long },
      { index: 2, fileName: 'short.pdf', snippet: '很短' }
    ]);
    const cards = root.querySelectorAll('.ks-card');
    const longCard = cards[0] as HTMLElement;
    const shortCard = cards[1] as HTMLElement;
    const btn = longCard.querySelector('button.ks-more') as HTMLButtonElement;
    expect(btn).toBeTruthy();
    expect(btn.getAttribute('aria-expanded')).toBe('false');
    expect(longCard.querySelector('.ks-snippet')?.textContent).toContain('…');
    expect(longCard.querySelector('.ks-snippet')?.textContent?.length).toBeLessThan(long.length);
    expect(shortCard.querySelector('button.ks-more')).toBeNull();

    btn.click();
    await flush();
    expect(btn.getAttribute('aria-expanded')).toBe('true');
    expect(longCard.querySelector('.ks-snippet')?.textContent).toBe(long);
    expect(btn.textContent).toContain('收起');

    btn.click();
    await flush();
    expect(btn.getAttribute('aria-expanded')).toBe('false');
    expect(longCard.querySelector('.ks-snippet')?.textContent).toContain('…');
  });

  it('hotRef 高亮对应编号卡片；空列表整块不渲染', async () => {
    const root = await mount([REF_A, REF_B], 2);
    const cards = root.querySelectorAll('.ks-card');
    expect(cards[0].classList.contains('hot')).toBe(false);
    expect(cards[1].classList.contains('hot')).toBe(true);

    const empty = await mount([]);
    expect(empty.querySelector('.ks')).toBeNull();
    expect(empty.textContent).toBe('');
  });
});
