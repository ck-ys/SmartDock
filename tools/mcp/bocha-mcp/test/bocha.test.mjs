import test from 'node:test';
import assert from 'node:assert/strict';
import * as http from 'node:http';
import {
  buildSearchBody,
  isValidFreshness,
  parseSearchResponse,
  renderSearchText,
  searchWeb,
} from '../dist/bocha.js';

function startServer(handler) {
  return new Promise((resolve) => {
    const srv = http.createServer(handler);
    srv.listen(0, '127.0.0.1', () => {
      const addr = srv.address();
      resolve({ srv, baseUrl: `http://127.0.0.1:${addr.port}` });
    });
  });
}

function readBody(req) {
  return new Promise((resolve) => {
    let raw = '';
    req.on('data', (c) => { raw += c; });
    req.on('end', () => resolve(raw));
  });
}

test('freshness 校验：预设值 / 单日 / 区间合法，其它拒绝', () => {
  for (const v of ['noLimit', 'oneDay', 'oneWeek', 'oneMonth', 'oneYear', '2025-04-06', '2025-01-01..2025-04-06']) {
    assert.equal(isValidFreshness(v), true, v);
  }
  for (const v of ['', 'week', '2025/04/06', '2025-13-99', '2025-01-01..bad']) {
    assert.equal(isValidFreshness(v), false, v);
  }
});

test('buildSearchBody 只带出现的可选字段', () => {
  assert.deepEqual(buildSearchBody({ query: ' 高血压 ' }), { query: '高血压' });
  assert.deepEqual(
    buildSearchBody({ query: 'q', freshness: 'oneWeek', summary: true, include: 'gov.cn|nhc.gov.cn', exclude: 'spam.com', count: 20 }),
    { query: 'q', freshness: 'oneWeek', summary: true, include: 'gov.cn|nhc.gov.cn', exclude: 'spam.com', count: 20 },
  );
});

test('searchWeb 发 POST /v1/web-search、Bearer 头、解析 data 包装响应', async () => {
  let seen = null;
  const { srv, baseUrl } = await startServer(async (req, res) => {
    const raw = await readBody(req);
    seen = { method: req.method, url: req.url, auth: req.headers.authorization, ct: req.headers['content-type'], body: JSON.parse(raw) };
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      code: 200,
      log_id: 'l1',
      data: {
        _type: 'SearchResponse',
        queryContext: { originalQuery: '高血压 指南' },
        webPages: {
          webSearchUrl: 'https://bochaai.com/search',
          totalEstimatedMatches: 42,
          someResultsRemoved: false,
          value: [{
            id: '1',
            name: '高血压诊疗指南',
            url: 'https://example.org/guide',
            displayUrl: 'example.org/guide',
            snippet: '片段',
            summary: '更长的摘要',
            siteName: '示例站点',
            datePublished: '2026-01-01T08:00:00+08:00',
          }],
        },
      },
    }));
  });
  try {
    const out = await searchWeb(
      { apiKey: 'test-key', baseUrl, timeoutMs: 5000 },
      { query: '高血压 指南', count: 3, summary: true, freshness: 'oneWeek' },
    );
    assert.equal(out.ok, true);
    assert.equal(seen.method, 'POST');
    assert.equal(seen.url, '/v1/web-search');
    assert.equal(seen.auth, 'Bearer test-key');
    assert.equal(seen.ct, 'application/json');
    assert.deepEqual(seen.body, { query: '高血压 指南', freshness: 'oneWeek', summary: true, count: 3 });
    assert.equal(out.data.query, '高血压 指南');
    assert.equal(out.data.totalEstimatedMatches, 42);
    assert.equal(out.data.results.length, 1);
    assert.equal(out.data.results[0].title, '高血压诊疗指南');
    assert.equal(out.data.results[0].siteName, '示例站点');
    assert.equal(out.data.results[0].summary, '更长的摘要');
  } finally {
    srv.close();
  }
});

test('顶层 webPages 响应也能解析；缺标题/链接的条目被丢弃', () => {
  const data = parseSearchResponse({
    queryContext: { originalQuery: 'q' },
    webPages: { value: [{ name: 'A', url: 'https://a' }, { name: '无链接' }, { url: 'https://b' }] },
  }, 'fallback');
  assert.equal(data.query, 'q');
  assert.equal(data.results.length, 1);
  assert.equal(data.results[0].url, 'https://a');
});

test('HTTP 错误按文档映射成中文提示，带 log_id，不泄露 key', async () => {
  const cases = [
    [400, '400', 'Missing parameter query', /参数/],
    [401, '401', 'Invalid API KEY', /API KEY 无效/],
    [403, '403', 'You do not have enough money', /余额不足/],
    [429, '429', 'You have reached the request limit', /频率/],
    [500, '500', 'boom', /服务端异常/],
  ];
  for (const [status, code, message, pattern] of cases) {
    const { srv, baseUrl } = await startServer((req, res) => {
      res.writeHead(status, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ code, message, log_id: 'log-xyz' }));
    });
    try {
      const out = await searchWeb({ apiKey: 'secret-key', baseUrl, timeoutMs: 5000 }, { query: 'q' });
      assert.equal(out.ok, false, String(status));
      assert.equal(out.status, status);
      assert.equal(out.logId, 'log-xyz');
      assert.match(out.error, pattern);
      assert.equal(out.error.includes('secret-key'), false);
    } finally {
      srv.close();
    }
  }
});

test('HTTP 200 但 body.code 非 200 也按错误处理', async () => {
  const { srv, baseUrl } = await startServer((req, res) => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ code: 403, message: 'You do not have enough money', log_id: 'x2' }));
  });
  try {
    const out = await searchWeb({ apiKey: 'k', baseUrl, timeoutMs: 5000 }, { query: 'q' });
    assert.equal(out.ok, false);
    assert.equal(out.status, 403);
    assert.match(out.error, /余额不足/);
  } finally {
    srv.close();
  }
});

test('空 query / 非法 freshness 在发请求前被拒绝；连不上给出人话', async () => {
  const cfg = { apiKey: 'k', baseUrl: 'http://127.0.0.1:1', timeoutMs: 1000 };
  assert.equal((await searchWeb(cfg, { query: '   ' })).ok, false);
  const bad = await searchWeb(cfg, { query: 'q', freshness: 'yesterday' });
  assert.equal(bad.ok, false);
  assert.match(bad.error, /freshness/);
  const net = await searchWeb(cfg, { query: 'q' });
  assert.equal(net.ok, false);
  assert.match(net.error, /连不上博查接口/);
});

test('renderSearchText 列出标题/链接/站点/摘要', () => {
  const text = renderSearchText({
    query: '高血压',
    totalEstimatedMatches: 42,
    results: [{ title: 'A', url: 'https://a', siteName: '站点', datePublished: '2026-01-01', snippet: '片段', summary: '摘要' }],
  });
  assert.match(text, /博查搜索「高血压」返回 1 条/);
  assert.match(text, /\[1\] A/);
  assert.match(text, /https:\/\/a/);
  assert.match(text, /站点 · 发布 2026-01-01/);
  assert.match(text, /摘要：摘要/);
});
