import test from 'node:test';
import assert from 'node:assert/strict';
import * as http from 'node:http';
import * as path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function cleanEnv(extra) {
  return Object.fromEntries(
    Object.entries({ ...process.env, ...extra }).filter(([, v]) => typeof v === 'string'),
  );
}

test('MCP 冒烟：列出 web_search 工具，经本地桩服务完成一次搜索', async () => {
  const srv = http.createServer((req, res) => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      code: 200,
      data: {
        queryContext: { originalQuery: '测试' },
        webPages: {
          totalEstimatedMatches: 1,
          value: [{ name: '冒烟标题', url: 'https://example.com/smoke', siteName: '冒烟站', snippet: '冒烟片段' }],
        },
      },
    }));
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const port = srv.address().port;
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: ['dist/index.js'],
    cwd: ROOT,
    env: cleanEnv({ BOCHA_API_KEY: 'test-key', BOCHA_BASE_URL: `http://127.0.0.1:${port}` }),
  });
  const client = new Client({ name: 'bocha-mcp-test', version: '1.0.0' });
  await client.connect(transport);
  try {
    const { tools } = await client.listTools();
    assert.deepEqual(tools.map((t) => t.name).sort(), ['web_search']);
    const res = await client.callTool({ name: 'web_search', arguments: { query: '测试', count: 1 } });
    assert.equal(res.isError, undefined);
    const text = res.content.map((c) => c.text || '').join('\n');
    assert.match(text, /冒烟标题/);
    assert.match(text, /https:\/\/example\.com\/smoke/);
  } finally {
    await client.close();
    srv.close();
  }
});

test('MCP 冒烟：没配 BOCHA_API_KEY 时工具返回可操作错误', async () => {
  const env = cleanEnv({});
  delete env.BOCHA_API_KEY;
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: ['dist/index.js'],
    cwd: ROOT,
    env,
  });
  const client = new Client({ name: 'bocha-mcp-test-nokey', version: '1.0.0' });
  await client.connect(transport);
  try {
    const res = await client.callTool({ name: 'web_search', arguments: { query: '测试' } });
    assert.equal(res.isError, true);
    const text = res.content.map((c) => c.text || '').join('\n');
    assert.match(text, /BOCHA_API_KEY/);
    assert.match(text, /\.zcode\/config\.json/);
  } finally {
    await client.close();
  }
});
