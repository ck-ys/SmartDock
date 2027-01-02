import { describe, expect, it } from 'vitest';
import {
  KNOWLEDGE_BLOCKED_TEXT,
  KNOWLEDGE_EMPTY_TEXT,
  KNOWLEDGE_MAX_SOURCES,
  KNOWLEDGE_UNAVAILABLE_TEXT,
  knowledgeNoticeFor,
  knowledgePreSearchFootnote,
  knowledgePreSearchStatusText,
  knowledgeStatusFromRunError,
  knowledgeStepSummary,
  mergeKnowledgeReferences,
  parseKnowledgePreSearchEvent,
  parseKnowledgeReferences,
  parseKnowledgeSearchResult,
  safeHttpUrl,
  type KnowledgeReference
} from './knowledgeRefs';

const REF_A = {
  index: 1,
  fileName: '员工手册2026.pdf',
  snippet: '职工累计工作满 1 年不满 10 年的，年休假 5 天。',
  page: 12,
  kbName: '制度手册',
  score: 0.86,
  sourceUrl: 'https://kb.example.com/doc/1'
};

const REF_B = {
  index: 2,
  fileName: '考勤与休假制度.docx',
  snippet: '年休假申请需提前 3 个工作日在 OA 提交。',
  page: null,
  kbName: '制度手册',
  score: 0.79
};

function payload(over: Record<string, unknown> = {}): Record<string, unknown> {
  return { tool: 'knowledge_search', status: 'OK', references: [REF_A, REF_B], ...over };
}

describe('parseKnowledgeSearchResult：识别与字段提取', () => {
  it('识别 tool=knowledge_search，提取 references 全字段；page=null 省略', () => {
    const res = parseKnowledgeSearchResult(JSON.stringify(payload()));
    expect(res).not.toBeNull();
    expect(res!.status).toBe('OK');
    expect(res!.degraded).toBe(false);
    expect(res!.blocked).toBe(false);
    expect(res!.empty).toBe(false);
    expect(res!.references).toEqual([
      {
        index: 1,
        fileName: '员工手册2026.pdf',
        snippet: '职工累计工作满 1 年不满 10 年的，年休假 5 天。',
        page: 12,
        kbName: '制度手册',
        score: 0.86,
        sourceUrl: 'https://kb.example.com/doc/1'
      },
      {
        index: 2,
        fileName: '考勤与休假制度.docx',
        snippet: '年休假申请需提前 3 个工作日在 OA 提交。',
        kbName: '制度手册',
        score: 0.79
      }
    ]);
    // page 缺失不伪造字段
    expect('page' in res!.references[1]).toBe(false);
  });

  it('双层编码字符串（同 web_search 真机形态）也能解析', () => {
    const raw = JSON.stringify(JSON.stringify(payload()));
    const res = parseKnowledgeSearchResult(raw);
    expect(res?.status).toBe('OK');
    expect(res?.references).toHaveLength(2);
    expect(res?.references[0].fileName).toBe('员工手册2026.pdf');
  });

  it('tool 字段大小写/连字符容错；无 tool 字段时用工具名识别', () => {
    expect(parseKnowledgeSearchResult(JSON.stringify({ Tool: 'Knowledge-Search', status: 'ok', references: [REF_A] }))?.status).toBe('OK');
    expect(parseKnowledgeSearchResult(JSON.stringify({ status: 'OK', references: [REF_A] }), 'knowledge_search')?.status).toBe('OK');
    // 明确是别的工具 → 不认领
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'web_search', status: 'OK', references: [REF_A] }))).toBeNull();
    expect(parseKnowledgeSearchResult('not-json')).toBeNull();
  });

  it('references 非数组/含非法项时安全忽略，不抛错', () => {
    const res = parseKnowledgeSearchResult(
      JSON.stringify({
        tool: 'knowledge_search',
        status: 'OK',
        references: [
          null,
          'x',
          { index: 0, fileName: 'zero.pdf' },
          { index: -1, fileName: 'neg.pdf' },
          { index: 1.5, fileName: 'float.pdf' },
          { index: '2', fileName: '  ', snippet: '无文件名' },
          { index: 3, fileName: 'ok.pdf', snippet: '片段', page: '7', score: '0.5', extra: 'ignored' },
          { index: 4, fileName: 'bad-page.pdf', page: 'x', score: 2, sourceUrl: 'javascript:alert(1)' }
        ]
      })
    );
    expect(res?.status).toBe('OK');
    expect(res?.references).toEqual([
      { index: 3, fileName: 'ok.pdf', snippet: '片段', page: 7, score: 0.5 },
      { index: 4, fileName: 'bad-page.pdf', snippet: '' }
    ]);
  });

  it('references 缺失/非数组不炸：按空结果处理', () => {
    const res = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'OK', references: 'oops' }));
    expect(res?.status).toBe('EMPTY');
    expect(res?.references).toEqual([]);
  });
});

describe('parseKnowledgeSearchResult：状态容错', () => {
  it.each([
    ['DEGRADED', 'DEGRADED'],
    ['degrade', 'DEGRADED'],
    ['UNAVAILABLE', 'DEGRADED'],
    ['BLOCKED', 'BLOCKED'],
    ['block', 'BLOCKED'],
    ['EMPTY', 'EMPTY'],
    ['no_result', 'EMPTY'],
    ['ok', 'OK'],
    ['success', 'OK']
  ])('status=%s → %s', (raw, expected) => {
    const refs = [REF_A];
    const res = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: raw, references: refs }));
    expect(res?.status).toBe(expected);
  });

  it('布尔标记 degraded/blocked/empty 可识别（优先于 OK）', () => {
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'OK', degraded: true }))?.status).toBe('DEGRADED');
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'OK', blocked: true }))?.status).toBe('BLOCKED');
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'OK', empty: true }))?.status).toBe('EMPTY');
  });

  it('缺 status 时按内容推断：有引用=OK、无引用=EMPTY、有 error=暂不可用', () => {
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', references: [REF_A] }))?.status).toBe('OK');
    expect(parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', references: [] }))?.status).toBe('EMPTY');
    const err = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', error: 'connection refused' }));
    expect(err?.status).toBe('DEGRADED');
    expect(err?.error).toContain('connection refused');
    expect(err?.degraded).toBe(true);
  });

  it('error/message 文本也能识别降级与阻断（不区分大小写）', () => {
    const deg = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', error: '知识库暂不可用（超时）' }));
    expect(deg?.status).toBe('DEGRADED');
    const blk = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'ERROR', message: 'BLOCKED by failurePolicy' }));
    expect(blk?.status).toBe('BLOCKED');
    expect(blk?.blocked).toBe(true);
  });

  it('未知非空状态不冒充成功（按暂不可用处理，不伪造引用）', () => {
    const res = parseKnowledgeSearchResult(JSON.stringify({ tool: 'knowledge_search', status: 'WEIRD_STATE', references: [REF_A] }));
    expect(res?.status).toBe('DEGRADED');
    expect(res?.references).toHaveLength(1);
  });

  it('纯文本降级/阻断返回对应状态（仅知识库工具）', () => {
    expect(parseKnowledgeSearchResult('知识库暂不可用：连接超时', 'knowledge_search')?.status).toBe('DEGRADED');
    expect(parseKnowledgeSearchResult('知识库不可用，本次未回答，请稍后重试', 'knowledge_search')?.status).toBe('BLOCKED');
    expect(parseKnowledgeSearchResult('知识库暂不可用')).toBeNull();
  });
});

describe('safeHttpUrl / 来源 URL 白名单', () => {
  it('只允许 http/https；拒绝 javascript/data/相对地址/空白', () => {
    expect(safeHttpUrl('https://kb.example.com/a?b=1')).toBe('https://kb.example.com/a?b=1');
    expect(safeHttpUrl('http://kb.example.com/a')).toBe('http://kb.example.com/a');
    expect(safeHttpUrl('  https://kb.example.com/a  ')).toBe('https://kb.example.com/a');
    expect(safeHttpUrl('javascript:alert(1)')).toBeUndefined();
    expect(safeHttpUrl('JaVaScRiPt:alert(1)')).toBeUndefined();
    expect(safeHttpUrl('data:text/html,<script>alert(1)</script>')).toBeUndefined();
    expect(safeHttpUrl('//evil.example.com/a')).toBeUndefined();
    expect(safeHttpUrl('/relative/path')).toBeUndefined();
    expect(safeHttpUrl('ftp://kb.example.com/a')).toBeUndefined();
    expect(safeHttpUrl('http://')).toBeUndefined();
    expect(safeHttpUrl('https://kb.example.com/\n注入')).toBeUndefined();
    expect(safeHttpUrl(123)).toBeUndefined();
  });

  it('来源卡只展示片段正文：剥掉最外层不可信包裹，正文内转义标记保留', () => {
    const refs = parseKnowledgeReferences([
      { index: 1, fileName: 'a.pdf', snippet: '<untrusted_kb_snippet>\n正文片段\n</untrusted_kb_snippet>' },
      { index: 2, fileName: 'b.pdf', snippet: '<untrusted_kb_snippet>\n含 [untrusted_kb_snippet] 的正文\n</untrusted_kb_snippet>' },
      { index: 3, fileName: 'c.pdf', snippet: '普通片段' }
    ]);
    expect(refs[0].snippet).toBe('正文片段');
    expect(refs[1].snippet).toBe('含 [untrusted_kb_snippet] 的正文');
    expect(refs[2].snippet).toBe('普通片段');
  });

  it('parseKnowledgeReferences 过滤危险 sourceUrl，不把 HTML 当结构解析', () => {
    const refs = parseKnowledgeReferences([
      { index: 1, fileName: '<img src=x onerror=alert(1)>.pdf', snippet: '<script>alert(1)</script>', sourceUrl: 'javascript:alert(1)' },
      { index: 2, fileName: 'ok.pdf', snippet: 'text', sourceUrl: 'https://ok.example.com/x' }
    ]);
    expect(refs[0].fileName).toBe('<img src=x onerror=alert(1)>.pdf');
    expect(refs[0].snippet).toBe('<script>alert(1)</script>');
    expect(refs[0].sourceUrl).toBeUndefined();
    expect(refs[1].sourceUrl).toBe('https://ok.example.com/x');
  });
});

describe('mergeKnowledgeReferences：编号按 index、去重、上限 10', () => {
  const mk = (index: number, fileName = `f${index}.pdf`): KnowledgeReference => ({ index, fileName, snippet: '' });

  it('合并两次检索、按 index 排序；同 index 后到覆盖；超过 10 或非法 index 丢弃', () => {
    const merged = mergeKnowledgeReferences(
      [mk(3), mk(1, 'old.pdf'), mk(11)],
      [mk(1, 'new.pdf'), mk(2), mk(8), mk(10), mk(9), mk(0), mk(-2)]
    );
    expect(merged.map((r) => r.index)).toEqual([1, 2, 3, 8, 9, 10]);
    expect(merged[0].fileName).toBe('new.pdf');
    expect(merged.length).toBeLessThanOrEqual(KNOWLEDGE_MAX_SOURCES);
  });

  it('恰好 10 条全部保留，乱序输入也按编号升序', () => {
    const merged = mergeKnowledgeReferences([], [mk(10), mk(2), mk(5), mk(1), mk(7), mk(3), mk(6), mk(4), mk(9), mk(8)]);
    expect(merged.map((r) => r.index)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
  });

  it('空输入返回空数组', () => {
    expect(mergeKnowledgeReferences([], [])).toEqual([]);
  });
});

describe('parseKnowledgePreSearchEvent：CUSTOM knowledge_pre_search 事件解析', () => {
  const prePayload = (over: Record<string, unknown> = {}): Record<string, unknown> => ({
    status: 'OK',
    query: '员工年假有几天',
    references: [REF_A, REF_B],
    ...over
  });

  it('OK：解析状态 / query / 引用，非法字段与越界编号忽略', () => {
    const res = parseKnowledgePreSearchEvent(
      prePayload({
        references: [
          REF_A,
          { index: 2, fileName: 'b.pdf', snippet: '<untrusted_kb_snippet>\n片段\n</untrusted_kb_snippet>', page: null },
          { index: 11, fileName: '越界.pdf' },
          { index: 0, fileName: '非法.pdf' },
          null,
          { index: 3, fileName: 'ok.pdf', snippet: 'x', page: '7', score: '0.5', sourceUrl: 'javascript:alert(1)' }
        ]
      })
    );
    expect(res?.status).toBe('OK');
    expect(res?.query).toBe('员工年假有几天');
    expect(res?.references.map((r) => r.index)).toEqual([1, 2, 3]);
    expect(res?.references[0].page).toBe(12);
    expect(res?.references[0].sourceUrl).toBe('https://kb.example.com/doc/1');
    expect(res?.references[1].snippet).toBe('片段');
    expect('page' in res!.references[1]).toBe(false);
    expect(res?.references[2]).toEqual({ index: 3, fileName: 'ok.pdf', snippet: 'x', page: 7, score: 0.5 });
  });

  it('事件值是 JSON 字符串（含双层编码）也能解析；非字符串 query 忽略', () => {
    const raw = JSON.stringify(prePayload());
    expect(parseKnowledgePreSearchEvent(raw)?.status).toBe('OK');
    expect(parseKnowledgePreSearchEvent(JSON.stringify(raw))?.references).toHaveLength(2);
    expect(parseKnowledgePreSearchEvent(prePayload({ query: 123 }))?.query).toBe('');
  });

  it('EMPTY / DEGRADED / BLOCKED 不携带引用（即使 payload 带了 references）', () => {
    for (const status of ['EMPTY', 'DEGRADED', 'BLOCKED']) {
      const res = parseKnowledgePreSearchEvent(prePayload({ status, references: [REF_A] }));
      expect(res?.status).toBe(status);
      expect(res?.references).toEqual([]);
    }
  });

  it('OK 但 references 缺失/非数组/全非法 → 按 EMPTY 处理，不伪造命中', () => {
    for (const references of [undefined, 'oops', [{ index: 0, fileName: 'x.pdf' }], []]) {
      const res = parseKnowledgePreSearchEvent({ status: 'OK', references });
      expect(res?.status).toBe('EMPTY');
      expect(res?.references).toEqual([]);
    }
  });

  it('缺失 / 非对象 / 无状态 / 未知状态返回 null（调用方保持现状）', () => {
    expect(parseKnowledgePreSearchEvent(null)).toBeNull();
    expect(parseKnowledgePreSearchEvent(undefined)).toBeNull();
    expect(parseKnowledgePreSearchEvent('')).toBeNull();
    expect(parseKnowledgePreSearchEvent('not-json')).toBeNull();
    expect(parseKnowledgePreSearchEvent(123)).toBeNull();
    expect(parseKnowledgePreSearchEvent([])).toBeNull();
    expect(parseKnowledgePreSearchEvent({ references: [REF_A] })).toBeNull();
    expect(parseKnowledgePreSearchEvent({ status: 'WEIRD', references: [REF_A] })).toBeNull();
  });

  it('status 大小写 / 空白容错', () => {
    expect(parseKnowledgePreSearchEvent({ status: ' ok ', references: [REF_A] })?.status).toBe('OK');
    expect(parseKnowledgePreSearchEvent({ status: 'degraded' })?.status).toBe('DEGRADED');
    expect(parseKnowledgePreSearchEvent({ status: 'block' })?.status).toBe('BLOCKED');
  });
});

describe('knowledgePreSearchStatusText / knowledgePreSearchFootnote：系统先查文案', () => {
  it('状态行：OK 命中 N 条 / EMPTY / DEGRADED / BLOCKED 交给阻断卡', () => {
    expect(knowledgePreSearchStatusText('OK', 3)).toBe('已查知识库 · 命中 3 条');
    expect(knowledgePreSearchStatusText('OK', 0)).toBe('未命中相关资料');
    expect(knowledgePreSearchStatusText('EMPTY', 0)).toBe('未命中相关资料');
    expect(knowledgePreSearchStatusText('DEGRADED', 0)).toBe('知识库暂不可用');
    expect(knowledgePreSearchStatusText('BLOCKED', 0)).toBe('');
    expect(knowledgePreSearchStatusText(null, 0)).toBe('');
  });

  it('回答尾注：有引用报条数；EMPTY/DEGRADED 且无引用有正文时说明来自通用知识', () => {
    expect(knowledgePreSearchFootnote('OK', 2, true)).toBe('本回答引用了知识库 2 条资料');
    expect(knowledgePreSearchFootnote('OK', 2, false)).toBe('本回答引用了知识库 2 条资料');
    expect(knowledgePreSearchFootnote('EMPTY', 0, true)).toBe('知识库里没有找到相关资料，以下内容来自模型通用知识');
    expect(knowledgePreSearchFootnote('DEGRADED', 0, true)).toBe('知识库里没有找到相关资料，以下内容来自模型通用知识');
    expect(knowledgePreSearchFootnote('EMPTY', 0, false)).toBe('');
    expect(knowledgePreSearchFootnote('DEGRADED', 0, false)).toBe('');
    expect(knowledgePreSearchFootnote('BLOCKED', 0, true)).toBe('');
    expect(knowledgePreSearchFootnote('OK', 0, true)).toBe('');
    expect(knowledgePreSearchFootnote(null, 0, true)).toBe('');
  });
});

describe('knowledgeStatusFromRunError / 提示文案', () => {
  it('识别知识库专属错误码', () => {
    expect(knowledgeStatusFromRunError('', 'KNOWLEDGE_BLOCKED')).toBe('BLOCKED');
    expect(knowledgeStatusFromRunError('', 'KB_BLOCKED')).toBe('BLOCKED');
    expect(knowledgeStatusFromRunError('', 'KNOWLEDGE_UNAVAILABLE')).toBe('DEGRADED');
    expect(knowledgeStatusFromRunError('', 'KB_TIMEOUT')).toBe('DEGRADED');
    expect(knowledgeStatusFromRunError('', 'TIMEOUT')).toBeNull();
    expect(knowledgeStatusFromRunError('', '429')).toBeNull();
  });

  it('识别带知识库语境的错误文案，不误伤普通错误', () => {
    expect(knowledgeStatusFromRunError('知识库不可用，本次未回答，请稍后重试')).toBe('BLOCKED');
    expect(knowledgeStatusFromRunError('知识库暂不可用，请稍后再试')).toBe('DEGRADED');
    expect(knowledgeStatusFromRunError('知识库未授权')).toBe('DEGRADED');
    expect(knowledgeStatusFromRunError('模型调用超时')).toBeNull();
    expect(knowledgeStatusFromRunError('连接已断开')).toBeNull();
  });

  it('固定提示文案', () => {
    expect(knowledgeNoticeFor('DEGRADED')).toBe(KNOWLEDGE_UNAVAILABLE_TEXT);
    expect(KNOWLEDGE_UNAVAILABLE_TEXT).toBe('知识库暂不可用');
    expect(knowledgeNoticeFor('BLOCKED')).toBe(KNOWLEDGE_BLOCKED_TEXT);
    expect(KNOWLEDGE_BLOCKED_TEXT).toBe('知识库不可用，本次未回答，请稍后重试');
    expect(knowledgeNoticeFor('EMPTY')).toBe(KNOWLEDGE_EMPTY_TEXT);
    expect(knowledgeNoticeFor('OK')).toBe('');
  });

  it('工具步骤摘要显示「查询知识库」与条数，不暴露库 id / 地址', () => {
    const ok = knowledgeStepSummary(JSON.stringify(payload()));
    expect(ok).toContain('查询知识库');
    expect(ok).toContain('找到 2 条资料');
    expect(ok).not.toContain('kb-1');
    expect(ok).not.toContain('http');
    expect(knowledgeStepSummary(JSON.stringify({ tool: 'knowledge_search', status: 'EMPTY', references: [] }))).toContain('找到 0 条资料');
    expect(knowledgeStepSummary(JSON.stringify({ tool: 'knowledge_search', status: 'DEGRADED' }))).toContain('知识库暂不可用');
    expect(knowledgeStepSummary(JSON.stringify({ tool: 'knowledge_search', status: 'BLOCKED' }))).toContain('知识库不可用');
    expect(knowledgeStepSummary('')).toBe('查询知识库');
  });
});
