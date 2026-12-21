import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 过程行时间线接线守卫（2026-12-20 拍板 Q1–Q7）：node 环境无 DOM，读源码钉住
 * 已拍板的长相/文案/删除项，防止被后续改动悄悄带回旧结构。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('TurnBlock 过程行时间线守卫', () => {
  const src = read('TurnBlock.vue');
  const timeline = read('turnTimeline.ts');

  it('旧结构已清除：无整轮统计行 / 中段折叠 / 另外 N 步 / 旧过程区包裹', () => {
    for (const gone of ['proc-stats', 'midfold', 'proc-wrap', 'fpeekrow', 'tpeek', '另外']) {
      expect(src, `TurnBlock.vue 不应再含旧结构标记 ${gone}`).not.toContain(gone);
    }
    expect(timeline).not.toContain("'layers'");
  });

  it('Q7-1 长相：过程行 14 号 / 行高 24 / #5a5a5a / 图标间距 8；时间线节奏 13（行高 24 + 13 = 37）', () => {
    const tl = src.match(/^\.tl \{([\s\S]*?)\n\}/m);
    expect(tl, '.tl 样式块应存在').toBeTruthy();
    expect(tl![1]).toContain('gap: 13px;');
    const prow = src.match(/^\.prow \{([\s\S]*?)\n\}/m);
    expect(prow, '.prow 样式块应存在').toBeTruthy();
    expect(prow![1]).toContain('gap: 8px;');
    expect(prow![1]).toContain('min-height: 24px;');
    expect(prow![1]).toContain('font-size: 14px;');
    expect(prow![1]).toContain('line-height: 24px;');
    expect(prow![1]).toContain('color: var(--dcs-text-secondary);');
    expect(prow![1]).toContain('color: var(--dcs-text-primary);');
  });

  it('Q7-1 图标：组行只按 铅笔(改文件) > 终端(执行) > 放大镜(查阅) 三选一', () => {
    const fn = timeline.slice(timeline.indexOf('export function groupIconKind'), timeline.indexOf('export function groupFailCount'));
    expect(fn).toContain("return 'pencil';");
    expect(fn).toContain("return 'terminal';");
    expect(fn).toContain("return 'search';");
    expect(fn).not.toContain('layers');
  });

  it('Q7-1 箭头悬停才出现（opacity 0 → hover/focus/open 1）', () => {
    expect(src).toMatch(/\.prow-chev \{[\s\S]{0,220}opacity: 0;/);
    expect(src).toMatch(/\.prow:hover \.prow-chev,\s*\.prow:focus-visible \.prow-chev,\s*\.prow\.is-open \.prow-chev \{\s*opacity: 1;/);
  });

  it('Q3-1 文件 chips：16px 文件图标 + 文件名正文色 + +N', () => {
    expect(src).toMatch(/\.fchip-ic \{[\s\S]{0,120}width: 16px;[\s\S]{0,80}height: 16px;/);
    expect(src).toMatch(/\.fchip-n \{[\s\S]{0,120}color: var\(--dcs-text-primary\);/);
    expect(src).toContain('class="fchip-more"');
    expect(src).toContain('fileChips(it).rest > 0');
  });

  it('Q5-1 明细：左导线 + 限高 504（约 16 行）内部滚动（组行与单步行同口径）', () => {
    const det = src.match(/^\.prow-detail \{([\s\S]*?)\n\}/m);
    expect(det, '.prow-detail 样式块应存在').toBeTruthy();
    expect(det![1]).toContain('border-left: 1px solid var(--dcs-border-color-light);');
    expect(det![1]).toContain('max-height: 504px;');
    expect(det![1]).toContain('overflow-y: auto;');
    expect(det![1]).toContain('overscroll-behavior: contain;');
    const singleDet = src.match(/> \.s-det \{([\s\S]*?)\n {4}\}/m);
    expect(singleDet, '单步行 .s-det 覆盖样式块应存在').toBeTruthy();
    expect(singleDet![1]).toContain('border-left: 1px solid var(--dcs-border-color-light);');
    expect(singleDet![1]).toContain('max-height: 504px;');
    expect(singleDet![1]).toContain('overflow-y: auto;');
  });

  it('Q5-1 失败自动展开：watch 时间线/phase/步骤状态触发并真的调用 autoOpenFailures，失败组与失败单步都默认打开并标红「N 步失败」', () => {
    expect(src).toContain('function autoOpenFailures()');
    expect(src).toContain("it.kind === 'group' && it.steps.some((st) => st.status === 'err')");
    expect(src).toMatch(/it\.kind === 'single' && it\.step\.status === 'err'[\s\S]{0,160}s\.set\(it\.step\.id, true\)/);
    // 多审测试有效性 F5：只查 watch 数组存在是假守卫——必须钉住回调真的调 nextTick(autoOpenFailures)
    expect(src).toMatch(
      /watch\(\s*\[timeline,\s*\(\) => props\.turn\.phase,\s*\(\) => props\.turn\.steps\.map\(\(s\) => s\.status\)\.join\(','\)\],\s*\(\) => \{\s*nextTick\(autoOpenFailures\);\s*\},\s*\{ immediate: true \}\s*\)/
    );
    expect(src).toContain('class="prow-fail"');
    expect(src).toContain('{{ groupFailCount(it.steps) }} 步失败');
  });

  it('Q6-1 运行中当前步骤：扫光类 + 去「已」；单步文件行运行中也走扫光；底部工作中保留', () => {
    expect(src).toContain('class="shimmer prow-main"');
    expect(src).toContain('@keyframes sd-row-shimmer');
    expect(src).toContain('animation: sd-row-shimmer');
    expect(src).toContain('v-if="live && !folded" class="proc-live"');
    expect(read('turnStats.ts')).toContain("const pre = opts?.running ? '' : '已';");
    // 多审 P1-1：运行态一律经 isStepRunning（live 门控），非直播相位不转圈不扫光
    expect(src).toMatch(/function isStepRunning\(s: AssistantStep\): boolean \{[\s\S]{0,260}return live\.value && s\.status === 'run';/);
    const fileRow = src.slice(src.indexOf("v-if=\"isFileRowStep(it.step)\""));
    expect(fileRow).toMatch(/v-if="isStepRunning\(it\.step\)"[\s\S]{0,120}shimmer prow-main[\s\S]{0,80}runningStepText\(it\.step\)/);
    expect(fileRow).toMatch(/v-else-if="it\.step\.status === 'run'"[\s\S]{0,120}prow-main[\s\S]{0,80}runningStepText\(it\.step\)/);
    expect(src).toMatch(/<IconSpan v-if="isStepRunning\(it\.step\)" name="loader-circle"/);
    expect(src).toContain('v-if="isStepRunning(it.step) && it.step.progress"');
    expect(src).toMatch(/function groupPausedStep\(it: \{ steps: AssistantStep\[\] \}\): AssistantStep \| undefined \{\s*return live\.value \? undefined : it\.steps\.find\(\(s\) => s\.status === 'run'\);/);
  });

  it('多审 P2-1/P2-3/P2-6/P2-4 接线守卫：组键无下标、全失败纯文件组不空 chips、子智能体不算可折叠、卡片带 data-step-id', () => {
    expect(timeline).toContain('gid: `g:${steps[0].id}`');
    expect(timeline).not.toContain('g:${i}:');
    expect(src).toContain('fileChips(it).shown.length && isPureFileGroup(it.steps)');
    expect(src).toContain("isPureFileGroup(it.steps) && groupFailCount(it.steps) > 0 ? '已修改 0 文件' : '工具'");
    expect(src).toMatch(/const hasProcess = computed\(\s*\(\) => live\.value \|\| timeline\.value\.some\(\(it\) => it\.kind !== 'text' && it\.kind !== 'subagent'\)\s*\);/);
    expect(src).toMatch(/<subagent-summary-row[\s\S]{0,220}:data-step-id="it\.step\.id"/);
    expect(src).toMatch(/<blocked-capability-card[\s\S]{0,220}:data-step-id="it\.step\.id"/);
    expect(src).toMatch(/<skill-install-confirm-card[\s\S]{0,240}:data-step-id="it\.step\.id"/);
    expect(read('MsgFlow.vue')).toContain('props.state.turns.findLastIndex((t) => t.steps.some((s) => s.id === stepId))');
  });

  it('Q1-1 正文段在时间线里渲染（v-html 走 segHtml/segStreamHtml），不再固定排最后', () => {
    expect(src).toContain("v-if=\"it.kind === 'text'\"");
    expect(src).toContain('buildTextSegViews({');
    expect(src).toContain("it.kind === 'group' && !folded");
    expect(src).toContain('const timeline = computed(() =>');
  });

  it('Q1-1 整轮收起保留正文与子智能体摘要，只藏过程行/思考/待办', () => {
    expect(src).toContain("v-else-if=\"it.kind === 'think' && !folded\"");
    expect(src).toContain("v-else-if=\"it.kind === 'todo' && !folded\"");
    expect(src).toContain('v-else-if="it.kind === \'subagent\'"');
    expect(src).not.toMatch(/v-else-if="it\.kind === 'subagent' && !folded"/);
  });

  it('Q4-1 待办行颜色翻转：待办 #5a5a5a 档、当前项/进度/箭头 #9e9e9e 档；TodoTrace 传 variant=todo', () => {
    const row = read('TraceRow.vue');
    expect(row).toMatch(/\.trow\.is-todo \.trow-cat \{\s*color: var\(--dcs-text-secondary\);/);
    expect(row).toMatch(
      /\.trow\.is-todo \.trow-main,\s*\.trow\.is-todo \.trow-meta,\s*\.trow\.is-todo \.trow-chev \{\s*color: var\(--color-foreground-subtlest, var\(--dcs-text-placeholder\)\);/
    );
    expect(read('TodoTrace.vue')).toContain('variant="todo"');
    // 过程行箭头同用最浅档（ZCode 箭头不抢正文色）
    expect(src).toMatch(/\.prow-chev \{[\s\S]{0,140}color: var\(--color-foreground-subtlest, var\(--dcs-text-placeholder\)\);/);
  });

  it('单步/明细字样：已读取/已写入/已编辑/已执行/已查阅/已搜索/已修改 与 已执行 1 命令', () => {
    for (const w of ["'已读取'", "'已写入'", "'已编辑'", "'已搜索'", "'已执行'", "'已查阅'", "'已修改'"]) {
      expect(timeline).toContain(w);
    }
    expect(timeline).toContain("'已执行 1 命令'");
    expect(timeline).toContain("'已查阅 1 项'");
    expect(timeline).toContain("'已修改 1 文件'");
    expect(timeline).toContain("return '修改';");
    expect(timeline).toContain("return '写入';");
    expect(timeline).toContain("return '读取';");
  });

  it('MsgFlow 跳步骤走 dcs-expand-row，并把 .prow/.kid 加入定位高亮', () => {
    const flow = read('MsgFlow.vue');
    expect(flow).toContain("new CustomEvent('dcs-expand-row', { detail: { stepId } })");
    expect(flow).toContain('.dcs-flow :deep(.prow.flash)');
    expect(flow).toContain('.dcs-flow :deep(.kid.flash)');
  });

  it('设置页开关文案改为「每一行默认展不展开明细」口径', () => {
    expect(read('../../views/smartdock/agent/settings.vue')).toContain(
      '助手查数据、调工具的过程行：开着默认摊开明细；关掉默认收起，点一下那一行再看。'
    );
    expect(read('../../views/smartdock/agent/settingsSearch.ts')).toContain(
      '助手查数据、调工具的过程行默认摊开或收起明细'
    );
  });

  it('Q6-1 运行中 edit_file 行差：版本接口没出数时按入参 old_text/new_text 算', () => {
    expect(src).toContain('function editArgsDiff(step: AssistantStep)');
    expect(src).toContain("if (step.name !== 'edit_file') {");
    expect(src).toContain('const dd = lineDiff(a.old_text, a.new_text);');
    expect(src).toContain("if (step.name === 'edit_file' && step.status === 'run') {");
  });
});
