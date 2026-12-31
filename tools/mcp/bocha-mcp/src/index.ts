#!/usr/bin/env node
/**
 * bocha-mcp —— 博查 Web Search MCP server（stdio）
 *
 * 配置只来自环境变量（对应 gitignored 的 .zcode/config.json -> mcp.servers.bocha.env）：
 *   BOCHA_API_KEY     必填；在 https://open.bocha.cn 的 API KEY 管理页获取
 *   BOCHA_BASE_URL    可选，默认 https://api.bocha.cn
 *   BOCHA_TIMEOUT_MS  可选，默认 30000（1000–120000）
 *
 * 工具：
 *   web_search   调用博查 Web Search API（POST /v1/web-search）：需传 query，可选 freshness / summary / include / exclude / count
 *
 * 任何日志与返回都不包含 API KEY。
 */
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { loadConfig, describeConfig } from './config.js';
import { isValidFreshness, renderSearchText, searchWeb } from './bocha.js';

type ToolResult = {
  content: { type: 'text'; text: string }[];
  structuredContent?: Record<string, unknown>;
  isError?: boolean;
};

function errorResult(text: string, structured?: Record<string, unknown>): ToolResult {
  return {
    isError: true,
    content: [{ type: 'text', text }],
    ...(structured ? { structuredContent: structured } : {}),
  };
}

const server = new McpServer({ name: 'bocha', version: '1.0.0' });

server.tool(
  'web_search',
  '调用博查 Web Search API 联网搜索网页（POST /v1/web-search）。返回标题、链接、站点、发布时间、摘要；配合 summary=true 可返回更长的文本摘要。'
    + '\n需要先在 .zcode/config.json 的 mcp.servers.bocha.env.BOCHA_API_KEY 填博查 API KEY（在 https://open.bocha.cn 的 API KEY 管理页获取）。'
    + '\n每次调用按博查账户计费（官方定价：免费试用 1000 次，体验包 1000 次 3.6 元，超量 0.036 元/次）；count 最大 50、默认 10。'
    + '\n注意：博查返回的 dateLastCrawled 实际是 UTC+8 北京时间（接口标注为 Z），请优先使用 datePublished。',
  {
    query: z.string().min(1).describe('搜索词（必填）'),
    freshness: z
      .string()
      .optional()
      .refine((v) => v === undefined || isValidFreshness(v), {
        message: 'freshness 只能是 noLimit / oneDay / oneWeek / oneMonth / oneYear，或 YYYY-MM-DD、YYYY-MM-DD..YYYY-MM-DD',
      })
      .describe('时间范围：noLimit（默认）/ oneDay / oneWeek / oneMonth / oneYear / YYYY-MM-DD / YYYY-MM-DD..YYYY-MM-DD'),
    summary: z.boolean().optional().describe('是否返回文本摘要 summary（默认 false）'),
    include: z.string().optional().describe('只在这些网站内搜索：域名用 | 或 , 分隔，最多 100 个，例如 gov.cn|nhc.gov.cn'),
    exclude: z.string().optional().describe('排除这些网站：域名用 | 或 , 分隔，最多 100 个'),
    count: z.number().int().min(1).max(50).optional().describe('返回条数 1–50，默认 10（实际返回可能少于指定数量）'),
  },
  {
    readOnlyHint: true,
    destructiveHint: false,
    idempotentHint: true,
    openWorldHint: true,
  },
  async (args) => {
    const loaded = loadConfig();
    if (!loaded.ok) return errorResult(loaded.error);
    const cfg = loaded.config;
    const outcome = await searchWeb(cfg, args);
    if (!outcome.ok) {
      return errorResult(outcome.error, {
        ok: false,
        ...(outcome.status ? { status: outcome.status } : {}),
        ...(outcome.code ? { code: outcome.code } : {}),
        ...(outcome.logId ? { logId: outcome.logId } : {}),
        config: describeConfig(cfg),
      });
    }
    const data = outcome.data;
    return {
      content: [{ type: 'text', text: renderSearchText(data) }],
      structuredContent: {
        ok: true,
        query: data.query,
        ...(typeof data.totalEstimatedMatches === 'number'
          ? { totalEstimatedMatches: data.totalEstimatedMatches }
          : {}),
        ...(typeof data.someResultsRemoved === 'boolean'
          ? { someResultsRemoved: data.someResultsRemoved }
          : {}),
        count: data.results.length,
        results: data.results,
      },
    };
  },
);

async function main() {
  const transport = new StdioServerTransport();
  await server.connect(transport);
  const shutdown = () => process.exit(0);
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

main().catch((err) => {
  console.error('[bocha-mcp] fatal:', err);
  process.exit(1);
});
