#!/usr/bin/env node
/**
 * AGENTS.md 真话检查（批12 D6-Q6）。
 *
 * 只做三件机械核对，防止文档再次悄悄过期：
 *  1. `backend/pom.xml` 里 agentscope-bom 的真实版本，与 AGENTS.md 写的版本一致；
 *  2. `frontend/scripts/readme-screenshots.mjs` 的 want('NN') 块数，与 AGENTS.md 写的「重拍 N 张」一致；
 *  3. AGENTS.md 里带扩展名、带目录的完整路径真实存在（表里的相对路径按常见根解析）。
 *
 * 白名单只放三类：
 *  - 通配/模板片段（`*`、`<域>`、`{a,b}`、含空格/竖线）；
 *  - 外仓路径（外部智能体源码参照库，不在本仓）；
 *  - 本机 gitignored 目录（`.workshop/`、`.zcode/`），新克隆里本来就没有。
 *
 * 用法：`node frontend/scripts/check-agents-paths.mjs`
 * 退出码：0=全绿；1=有不确定项（逐条打印）。
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const AGENTS = fs.readFileSync(path.join(ROOT, 'AGENTS.md'), 'utf8');
const issues = [];

// ---------- 1. AgentScope BOM 版本 ----------
const pom = fs.readFileSync(path.join(ROOT, 'backend/pom.xml'), 'utf8');
const bomMatch = pom.match(/<artifactId>agentscope-bom<\/artifactId>\s*<version>([^<]+)<\/version>/);
const claimedVersion = AGENTS.match(
  /本仓\s*`backend\/pom\.xml`\s*钉的是\s*`agentscope-bom`\s*\*\*([^*]+)\*\*/
);
if (!bomMatch) {
  issues.push('backend/pom.xml 里找不到 agentscope-bom 的 version');
} else if (claimedVersion && claimedVersion[1].trim() !== bomMatch[1].trim()) {
  issues.push(`AGENTS 版本过期：文档=${claimedVersion[1].trim()}，pom=${bomMatch[1].trim()}`);
}

// ---------- 2. README 截图张数 ----------
const shotScript = fs.readFileSync(path.join(ROOT, 'frontend/scripts/readme-screenshots.mjs'), 'utf8');
const wantIds = new Set(
  [...shotScript.matchAll(/want\(\s*'(\d{2})'\s*\)/g)].map((m) => m[1])
);
const CN_NUM = { 一: 1, 二: 2, 两: 2, 三: 3, 四: 4, 五: 5, 六: 6, 七: 7, 八: 8, 九: 9, 十: 10 };
const claimedCount = AGENTS.match(/重拍\s*([一二三四五六七八九十两\d]+)\s*张/);
function parseCount(raw) {
  if (!raw) return NaN;
  if (/^\d+$/.test(raw)) return Number(raw);
  if (raw === '十') return 10;
  if (raw.startsWith('十')) return 10 + (CN_NUM[raw[1]] ?? 0);
  return CN_NUM[raw] ?? NaN;
}
if (claimedCount) {
  const n = parseCount(claimedCount[1]);
  if (n !== wantIds.size) {
    issues.push(`AGENTS 截图数量过期：文档=${claimedCount[0]}（${n}），脚本=${wantIds.size} 张`);
  }
}

// ---------- 3. 路径存在性 ----------
const RESOLVE_ROOTS = [
  ROOT,
  path.join(ROOT, 'frontend'),
  path.join(ROOT, 'frontend/src/views/smartdock'),
  path.join(ROOT, 'frontend/src/api/smartdock'),
  path.join(ROOT, 'backend'),
  path.join(ROOT, 'backend/ruoyi-modules/ruoyi-profile-engine/src/main/java/com/smartdock')
];
const EXTERNAL_PREFIXES = [
  'desktop/',
  'packages/',
  'apps/',
  'api/server/',
  'src/main/ai/',
  'sdk/',
  'app/',
  'backend/open_webui/',
  'src/providers/',
  'src/lib/components/chat'
];
const LOCAL_ONLY_PREFIXES = ['.workshop/', '.zcode/'];
const PATH_RE = /\.(vue|ts|js|mjs|java|sql|md|json|scss|css|html|xml|yml|ps1)$/i;

const seen = new Set();
for (const m of AGENTS.matchAll(/`([^`\n]+)`/g)) {
  const token = m[1].trim();
  if (seen.has(token)) continue;
  seen.add(token);
  // 只查像路径的 token：带 /、带已知扩展名；排除通配/模板/绝对路径/带空白的说明
  if (!token.includes('/') || !PATH_RE.test(token)) continue;
  if (/[*<>{}|:\s]/.test(token) || token.startsWith('/') || token.startsWith('~')) continue;
  if (EXTERNAL_PREFIXES.some((p) => token.startsWith(p))) continue;
  if (LOCAL_ONLY_PREFIXES.some((p) => token.startsWith(p))) continue;
  const found = RESOLVE_ROOTS.some((root) => fs.existsSync(path.join(root, token)));
  if (!found) {
    issues.push(`AGENTS 死路径：${token}`);
  }
}

// ---------- 输出 ----------
if (issues.length === 0) {
  console.log(`AGENTS 检查通过：版本 ${bomMatch?.[1] ?? '?'}、截图 ${wantIds.size} 张、路径全部存在`);
  process.exit(0);
}
console.error(`AGENTS 检查发现 ${issues.length} 处问题：`);
for (const issue of issues) {
  console.error(`- ${issue}`);
}
process.exit(1);
