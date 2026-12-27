/**
 * 聊天区几何接线守卫。
 * 2026-12-15 Q10-1：对齐 ZCode 原始几何（会话列 1152 / 输入壳 1136 / 轮正文 1104）。
 * 2026-12-22 视觉改版：工作台长答案横跨整块面板，阅读列收窄到 840——
 *   草稿列 720；有轮次后列 856、输入壳/正文同宽 840（列宽 − 16）；
 *   390 手机：输入 374（左右 8）、正文 358（左右 16）、
 *   顶栏 44 / 子标题 48 / 侧栏任务行 32 / 列表头 28。
 *
 * 这些数分布在三个文件里（Workspace / agent 页 / Composer），靠测试钉住，
 * 改回固定 672 或把 `&.ws-in-agent` 写成 `.ws-in-agent`（同一元素永不命中）都会红。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const ws = read('AssistantWorkspace.vue');
const agentPage = read('../../views/smartdock/agent/index.vue');
const composer = read('Composer.vue');
const msgFlow = read('MsgFlow.vue');
const pwdNotice = read('../PwdChangeGate/DefaultPwdNotice.vue');
const capsuleRow = read('StatusCapsuleRow.vue');

describe('桌面几何：草稿 720 / 会话 856 / 输入壳与正文 840', () => {
  it('列宽按有无轮次切换 720 ↔ 856，并传给 Composer', () => {
    expect(ws).toContain('const agentColMax = computed(() => (state.turns.length > 0 ? 856 : 720));');
    expect(ws).toContain(':col-max="variant === \'agent\' ? agentColMax : undefined"');
  });
  it('输入 dock 左右 8、底部 16；会话态输入壳 = 列宽 − 16', () => {
    expect(ws).toMatch(/:deep\(\.dcs-comp\.full\)\s*\{\s*padding:\s*8px 8px 16px;/);
    expect(ws).toContain('max-width: calc(var(--dcs-col-max, 856px) - 16px);');
  });
  it('轮正文与输入壳同宽 840（列宽 − 16，不再额外内缩 24）', () => {
    expect(ws).not.toContain('max-width: calc(var(--dcs-col-max, 1152px) - 48px);');
    expect(ws).toContain('max-width: calc(var(--dcs-col-max, 856px) - 16px);');
  });
  it('工作台不挂右侧统计面板，避免 --sp-strip 把列宽挤成 1024', () => {
    expect(ws).toMatch(/<stat-panel\s+v-if="state\.turns\.length > 0 && variant !== 'agent'"/);
  });
  it('用户气泡上限 576（窄屏收边）', () => {
    expect(msgFlow).toContain('max-width: min(576px, 88%);');
    expect(msgFlow).toContain('max-width: min(576px, 82%);');
  });
  it('Composer 仍是输入区 40–160 / 工具条 28（ZCode 源码值）', () => {
    expect(composer).toContain('min-height: 40px;');
    expect(composer).toContain('max-height: 160px;');
  });
  it('胶囊行/错误横幅与输入壳同宽（列宽 − 16），不再沿用旧的 672/900 上限', () => {
    expect(capsuleRow).toContain('max-width: calc(var(--dcs-col-max, 720px) - 16px);');
    expect(ws).toMatch(/\.ws-dock-banner \{[\s\S]{0,220}max-width: calc\(var\(--dcs-col-max, 856px\) - 16px\);/);
  });
  it('胶囊行居中、弹层在行中间向上展开（对齐 ZCode justify-center 几何）', () => {
    expect(capsuleRow).toMatch(/\.status-caps \{[\s\S]{0,260}justify-content: center;/);
    expect(capsuleRow).toMatch(/\.cap-pop \{[\s\S]{0,260}left: 50%;[\s\S]{0,100}transform: translateX\(-50%\);/);
  });
  it('Q9 行内操作保留重命名 / 置顶 / 归档三件（Q9 重做不能丢旧能力）', () => {
    expect(ws).toContain('title="重命名" aria-label="重命名" @click.stop="startRename(c)"');
    expect(ws).toContain('@click.stop="togglePin(c)"');
    expect(ws).toContain('title="归档" aria-label="归档" @click.stop="archiveConv(c)"');
  });
  it('气泡复制有局域网 http 降级（execCommand copy）', () => {
    expect(msgFlow).toContain("document.execCommand('copy')");
  });
});

describe('Q8/Q10 手机档 390：顶栏 44 / 输入 374 / 正文 358 / 列表行 32 / 头部 28', () => {
  it('Q7-1 取消全宽顶栏：标题条在会话面板内 48px，主区高度只按提示条扣', () => {
    expect(agentPage).not.toContain('class="ag-top"');
    expect(agentPage).toContain('height: calc(100dvh - var(--notice-h, 0px));');
    expect(agentPage).not.toMatch(/\.ag-top/);
    expect(ws).toMatch(/\.main \.main-hd\.ag-main-hd \{[\s\S]{0,120}height: 48px;/);
    expect(ws).toMatch(/\.main\.ag-empty \.main-hd\.ag-main-hd \{[^}]*position: absolute;/);
  });
  it('手机档主区输入/正文由 Workspace 按 8/16 接管，且选择器是 &.ws-in-agent（防同元素编译失效）', () => {
    expect(ws).toMatch(/&\.ws-in-agent :deep\(\.dcs-flow\.full\)\s*\{\s*padding:\s*16px 16px 16px;/);
    expect(ws).not.toMatch(/^\s*\.ws-in-agent :deep\(\.dcs-flow\.full\)/m);
  });
  it('抽屉宽 min(28rem, 88vw)；任务行 32 / 列表头 28 / 分区头 28 / 关闭钮 32', () => {
    expect(ws).toContain('width: min(28rem, 88vw);');
    expect(ws).toMatch(/&\.ws-in-agent \.side-close \{\s*width: 32px;\s*height: 32px;/);
    expect(ws).toMatch(/&\.ws-in-agent \.ag-list-hd \{\s*height: 28px;/);
    expect(ws).toMatch(/&\.ws-in-agent \.ag-task-sec-hd \{\s*height: 28px;/);
  });
  it('手机档提示条压成一行 34px（不再折行把会话高度算错）', () => {
    expect(pwdNotice).toMatch(/@media \(max-width: 992px\) \{[\s\S]{0,160}\.dpn \{\s*height: 34px;[\s\S]{0,200}white-space: nowrap;/);
    expect(pwdNotice).toContain('text-overflow: ellipsis;');
  });
});

describe('多轮审核回修守卫（2026-12-15）', () => {
  const icons = read('icons.ts');
  const capsuleRow = read('StatusCapsuleRow.vue');
  const turnBlock = read('TurnBlock.vue');
  it('会话态排队条与输入壳同宽（列宽 − 16）', () => {
    expect(ws).toContain('.main.ag-has-turns :deep(.dcs-comp.full .queue-bar)');
  });
  it('「进行中」筛选只认真实运行态，不把 30 分钟内已完成会话算进来', () => {
    expect(ws).toContain("const list = act.filter((c) => rowStatus(c) === 'answering');");
    expect(ws).not.toContain("rowStatus(c) === 'answering' || isActive(c)");
  });
  it('缺失图标补齐（任务折叠箭头 / Excel 导出）', () => {
    expect(icons).toContain("'chevron-right':");
    expect(icons).toContain("'grid':");
  });
  it('dock 横幅覆盖限流/空回答/停止/中断，并隐藏重复内联错误卡', () => {
    expect(ws).toContain('buildDockState(state.turns[state.turns.length - 1], ASSISTANT_ISSUE_COPY)');
    expect(ws).toContain(':hide-last-error="!!dockSource"');
    expect(ws).toContain('runDockAction(a.key)');
  });
  it('文件胶囊弹层带扩展名图标与「查看全部文件」', () => {
    expect(capsuleRow).toContain(':src="fileIconUrl(d.path)"');
    expect(capsuleRow).toContain('openAllFiles');
    expect(capsuleRow).toContain('查看全部文件');
  });
  it('停止便条在 dock 接管时隐藏；失败命令显示失败图标', () => {
    expect(turnBlock).toContain(`v-if="turn.phase === 'stopped' && !hideErrorCard"`);
    // 2026-12-20 过程行时间线（Q7）：图标改由 singleIconName()/kidIconName() 统一决定，
    // 规则不变——命令（exec 类）成功行画 terminal、失败行画 circle-x（红）。
    // 两条路径都必须「先判失败」再判 exec，否则失败命令会被画成终端图标（多审回归席 P2）
    // Q9-03：失败判定之后新增了已拒绝 / 已停止的中性分支，仍须排在 exec 之前
    const singleFn = turnBlock.slice(turnBlock.indexOf('function singleIconName'), turnBlock.indexOf('function singleIconName') + 900);
    expect(singleFn).toMatch(/if \(s\.status === 'err'\) \{\s*return 'circle-x';\s*\}[\s\S]*?const cat = toolCategory\(s\.name\);\s*if \(cat === 'exec'\) \{\s*return 'terminal';/);
    const kidFn = turnBlock.slice(turnBlock.indexOf('function kidIconName'), turnBlock.indexOf('function kidIconName') + 900);
    expect(kidFn).toMatch(/if \(s\.status === 'err'\) \{\s*return 'circle-x';\s*\}[\s\S]*?if \(toolCategory\(s\.name\) === 'exec'\) \{\s*return 'terminal';/);
  });
  it('顶栏不再显示调试用的 thread 编号标签', () => {
    expect(ws).not.toContain('thread {{ selected.threadId');
  });
  it('工作台日期分组标题对齐 ZCode：纯文字，不做胶囊/边框/阴影/箭头/计数/左侧引导线', () => {
    const m = ws.match(/\.dcs-as-session\.ws-in-agent \.grp \{([\s\S]*?)\n\}/);
    expect(m).toBeTruthy();
    expect(m![1]).toContain('background: transparent;');
    expect(m![1]).toContain('border: 0;');
    expect(m![1]).toContain('box-shadow: none;');
    expect(m![1]).not.toContain('border-left:');
    expect(ws).not.toContain('.dcs-as-session.ws-in-agent .grp-count');
    expect(ws).not.toContain('.dcs-as-session.ws-in-agent .grp-items');
    const agentGroup = ws.match(/<template v-if="variant === 'agent'">\s*<!--[^>]*-->\s*<span class="grp-name">\{\{ g\.key \}\}<\/span>\s*<\/template>/);
    expect(agentGroup, '工作台分组头应只剩 grp-name 纯文字').toBeTruthy();
  });
});

describe('右栏宿主几何（WP-E：抽屉 86% → 88%，其余断点不动）', () => {
  it('窄屏右栏抽屉宽度 size="88%"（原 86%）', () => {
    expect(ws).toContain('size="88%"');
    expect(ws).not.toContain('size="86%"');
  });
  it('≥1280 常驻右栏 400px 与 ≤992 左栏历史抽屉断点不变', () => {
    expect(ws).toContain("window.matchMedia('(min-width: 1280px)')");
    expect(ws).toContain('width: var(--fp-w, 400px);');
    expect(ws).toContain("window.matchMedia('(max-width: 992px)')");
    expect(ws).toContain('width: min(28rem, 88vw);');
  });
  it('宽屏常驻栏与窄屏抽屉都包 WorkspaceSidePane，两个 file-panel 以 embedded + 受控 tab 嵌在 #file 插槽', () => {
    const panes = ws.match(/<workspace-side-pane\b/g) ?? [];
    expect(panes).toHaveLength(2);
    const slots = ws.match(/<template #file="\{ tab \}">/g) ?? [];
    expect(slots).toHaveLength(2);
    const tags = ws.match(/<file-panel\b[^>]*\/>/g) ?? [];
    expect(tags).toHaveLength(2);
    for (const tag of tags) {
      expect(tag).toMatch(/\sembedded[\s>]/);
      expect(tag).toContain(':tab="tab"');
      expect(tag).toContain('@update:tab="onSideTab"');
    }
  });
});
