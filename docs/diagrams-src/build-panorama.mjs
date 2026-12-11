#!/usr/bin/env node
/**
 * 产品全景图生成器：同一份布局，输出明暗两版。
 * 布局是手排的（Mermaid 的自动布局在这种「上接入 / 中双引擎 / 下底座」的结构上会把箭头压在一起），
 * 所以把坐标与文案集中在这里，改图只改这份数据。
 */
import { writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const out = resolve(here, "../images");

const LIGHT = {
  bg: "#ffffff",
  inkFill: "#111827", inkText: "#ffffff",
  baseFill: "#111827", baseText: "#ffffff",
  plainFill: "#ffffff", plainStroke: "#111827", plainText: "#111827",
  muted: "#6b7280", faint: "#9ca3af",
  coral: "#e5533d", coralSoft: "#ffe4de",
  arrow: "#111827",
};
const DARK = {
  bg: "#0b1220",
  inkFill: "#f8fafc", inkText: "#0b1220",
  baseFill: "#1e293b", baseText: "#f8fafc",
  plainFill: "#111827", plainStroke: "#334155", plainText: "#f8fafc",
  muted: "#94a3b8", faint: "#64748b",
  coral: "#ff5a3c", coralSoft: "#2a1210",
  arrow: "#94a3b8",
};

function render(p) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1280 520" width="1280" height="520" role="img" aria-label="SmartDock 产品全景：智能体工作台、管理台与业务系统三个入口；AI 助手引擎与用户画像引擎在同一进程内互不依赖；平台底座承托；工具 SPI 与业务事件是两条连接线">
  <defs>
    <marker id="pa-ar" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0L10 5L0 10Z" fill="${p.arrow}"/></marker>
    <marker id="pa-ar-c" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0L10 5L0 10Z" fill="${p.coral}"/></marker>
  </defs>
  <rect width="1280" height="520" fill="${p.bg}"/>

  <rect x="48" y="28" width="300" height="62" rx="10" fill="${p.inkFill}"/>
  <text x="198" y="66" text-anchor="middle" font-size="22" font-weight="600" fill="${p.inkText}" font-family="Segoe UI,Microsoft YaHei">智能体工作台</text>

  <rect x="372" y="28" width="210" height="62" rx="10" fill="${p.plainFill}" stroke="${p.plainStroke}" stroke-width="2.2"/>
  <text x="477" y="66" text-anchor="middle" font-size="22" fill="${p.plainText}" font-family="Segoe UI,Microsoft YaHei">管理台</text>

  <rect x="906" y="28" width="326" height="62" rx="10" fill="${p.plainFill}" stroke="${p.plainStroke}" stroke-width="2.2"/>
  <text x="1069" y="66" text-anchor="middle" font-size="22" fill="${p.plainText}" font-family="Segoe UI,Microsoft YaHei">业务系统</text>

  <rect x="48" y="168" width="500" height="150" rx="12" fill="${p.plainFill}" stroke="${p.plainStroke}" stroke-width="2.6"/>
  <text x="76" y="208" font-size="24" font-weight="700" fill="${p.plainText}" font-family="Segoe UI,Microsoft YaHei">AI 助手引擎</text>
  <text x="76" y="242" font-size="18" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">AgentScope · ReAct 工具循环 · 技能三层装载</text>
  <text x="76" y="272" font-size="18" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">工具 SPI 接入业务能力 · 写操作先确认再执行</text>

  <rect x="590" y="168" width="642" height="150" rx="12" fill="${p.plainFill}" stroke="${p.plainStroke}" stroke-width="2.6"/>
  <text x="618" y="208" font-size="24" font-weight="700" fill="${p.plainText}" font-family="Segoe UI,Microsoft YaHei">用户画像引擎</text>
  <text x="618" y="242" font-size="18" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">通用事件协议 · 身份图谱 · 评分模型 / RFM / 分群</text>
  <text x="618" y="272" font-size="18" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">会话重建 · 日汇总 · 快照链可追溯</text>

  <rect x="48" y="396" width="1184" height="66" rx="10" fill="${p.baseFill}"/>
  <text x="640" y="437" text-anchor="middle" font-size="19" fill="${p.baseText}" font-family="Segoe UI,Microsoft YaHei">平台底座：多租户 · 权限 · 计费 · 审计 · 文件安全 · 调度 · 监控</text>

  <line x1="198" y1="90" x2="198" y2="162" stroke="${p.arrow}" stroke-width="2.4" marker-end="url(#pa-ar)"/>
  <text x="212" y="134" font-size="16" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">REST / SSE 会话与工作区</text>

  <line x1="477" y1="90" x2="477" y2="162" stroke="${p.arrow}" stroke-width="2" stroke-dasharray="6 5" marker-end="url(#pa-ar)"/>
  <text x="470" y="118" text-anchor="end" font-size="16" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">配置技能 / 模型 / 权限</text>

  <path d="M548 236 L568 236 L568 108 L1069 108 L1069 90" fill="none" stroke="${p.coral}" stroke-width="3" marker-end="url(#pa-ar-c)"/>
  <text x="700" y="98" font-size="17" font-weight="600" fill="${p.coral}" font-family="Segoe UI,Microsoft YaHei">工具 SPI：把业务能力接进来</text>

  <line x1="1069" y1="90" x2="1069" y2="162" stroke="${p.arrow}" stroke-width="2.4" marker-end="url(#pa-ar)"/>
  <text x="1083" y="134" font-size="16" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">业务事件</text>

  <text x="48" y="344" font-size="16" fill="${p.muted}" font-family="Segoe UI,Microsoft YaHei">同一进程、同一套权限与租户；两套引擎互不依赖，靠业务事件连接。</text>
  <text x="48" y="496" font-size="15" fill="${p.faint}" font-family="Segoe UI,Microsoft YaHei">图例：实线 = 请求 / 事件；虚线 = 配置；珊瑚 = 扩展点。点开看分层与判定顺序 → docs/architecture.md</text>
</svg>
`;
}

writeFileSync(join(out, "panorama.svg"), render(LIGHT), "utf8");
writeFileSync(join(out, "panorama-dark.svg"), render(DARK), "utf8");
console.log("ok  panorama.svg / panorama-dark.svg");
