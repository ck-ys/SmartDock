# bocha-mcp

博查（Bocha）Web Search MCP server（stdio），给 ZCode / AI 助手当联网搜索工具用。

对应接口：`POST https://api.bocha.cn/v1/web-search`（请求头 `Authorization: Bearer {API KEY}`）。
凭据只写进 **gitignored** 的 `.zcode/config.json` → `mcp.servers.bocha.env`，绝不进 git。

## 工具清单

| 工具 | 权限 | 用途 |
|---|---|---|
| `web_search` | 只读（会按次计费） | 调用博查 Web Search API 联网搜索网页，返回标题 / 链接 / 站点 / 发布时间 / 摘要（可选 `summary` 长摘要） |

参数（与博查官方文档一致）：

| 参数 | 必填 | 说明 |
|---|---|---|
| `query` | 是 | 搜索词 |
| `freshness` | 否 | `noLimit`（默认）/ `oneDay` / `oneWeek` / `oneMonth` / `oneYear` / `YYYY-MM-DD` / `YYYY-MM-DD..YYYY-MM-DD` |
| `summary` | 否 | `true` 时返回网页文本摘要 `summary`（默认 `false`） |
| `include` | 否 | 限定网站范围，域名用 `\|` 或 `,` 分隔，最多 100 个 |
| `exclude` | 否 | 排除网站范围，域名用 `\|` 或 `,` 分隔，最多 100 个 |
| `count` | 否 | 返回条数 1–50，默认 10（实际可能少于指定数量） |

返回里把每条结果压成 `title` / `url` / `displayUrl` / `snippet` / `summary` / `siteName` / `siteIcon` / `datePublished` / `dateLastCrawled` / `cachedPageUrl` / `language`；`structuredContent` 同时给出 `query`、`totalEstimatedMatches`、`someResultsRemoved`、`results`。

> 注意：博查文档说明 `dateLastCrawled` 实际是 UTC+8 北京时间（接口标注成 Z），要时间优先用 `datePublished`。当前 Web Search API 暂不返回 videos。

错误码按文档翻成人话（带 `log_id`，不回显 API KEY）：400 参数缺失 / 401 API KEY 无效 / 403 余额不足 / 429 请求频率受限 / 500 服务端异常。

## 构建

`dist/` 与 `node_modules/` 不入 git，clone 后先构建一次（Node >= 20.19）：

```bash
cd tools/mcp/bocha-mcp
npm install
npm run build
npm test
```

## 接入 ZCode（在这里填 Key）

在仓库根 `.zcode/config.json`（gitignored）的 `mcp.servers` 下加一个 `bocha` 条目，把 `BOCHA_API_KEY` 换成你在博查开放平台（https://open.bocha.cn → API KEY 管理）拿到的 Key：

```json
{
  "mcp": {
    "servers": {
      "bocha": {
        "type": "stdio",
        "command": "node",
        "args": ["<仓库绝对路径>\\tools\\mcp\\bocha-mcp\\dist\\index.js"],
        "env": {
          "BOCHA_API_KEY": "<在这里填博查 API KEY>",
          "BOCHA_BASE_URL": "https://api.bocha.cn",
          "BOCHA_TIMEOUT_MS": "30000"
        }
      }
    }
  }
}
```

如果当前 ZCode 会话开在 worktree 里，不在主仓，就把同样的 `bocha` 条目加到该 worktree 根目录的 `.zcode/config.json` → `mcp.servers`（`args` 指向那份 worktree 里的 `dist/index.js`）；或按你惯用的全局配置 `~/.zcode/cli/config.json` → `mcp.servers.bocha` 放。

改完 `.zcode/config.json` 后**重新打开 / 重载 ZCode 会话**，工具列表里会出现 `mcp__bocha__web_search`。

## 环境变量

| 变量 | 缺省 | 说明 |
|---|---|---|
| `BOCHA_API_KEY` | 必填 | 博查 API KEY；缺失时工具调用会返回提示，不泄露 Key |
| `BOCHA_BASE_URL` | `https://api.bocha.cn` | 接口域名（测试时可指向本地桩） |
| `BOCHA_TIMEOUT_MS` | `30000` | 单次请求超时，1000–120000 |

## 计费提醒

博查官方定价：免费试用 1000 次、体验包 1000 次 3.6 元、超量 0.036 元/次（以 https://docs.bocha.cn/pricing 为准）。`web_search` 每次调用都会计一次费，`count` 只影响返回条数，不会按条计费。
