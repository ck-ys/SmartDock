/**
 * Q10-10 / Q10-11 右栏多页签接线守卫（读源码）：
 * - Workspace 把计划目录传入两处右栏，监听计划卡点击总线打开详情页签；
 * - 文件打开 / 版本切换 / 恢复 / 返回都同步文件页签，不再只走单一预览态；
 * - WorkspaceSidePane 把文件/计划页签状态传给 buildSideTabs，并同步 FilePanel；
 * - PlanCard 紧凑模式可点击请求详情、完整详情模式列出全部步骤。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const pane = read('WorkspaceSidePane.vue');
const planCard = read('PlanCard.vue');

function fnBody(src: string, start: string, endMarker?: string): string {
  const at = src.indexOf(start);
  expect(at, `missing function: ${start}`).toBeGreaterThanOrEqual(0);
  const rest = src.slice(at);
  if (endMarker) {
    const end = rest.indexOf(endMarker);
    return end > 0 ? rest.slice(0, end) : rest;
  }
  const m = rest.match(/\n}/);
  return m && m.index !== undefined ? rest.slice(0, m.index + 2) : rest;
}

describe('Q10-10 / Q10-11 右栏多页签接线守卫', () => {
  it('Workspace 两处 workspace-side-pane 都传入 :plans="planDirectory"（桌面常驻 + 窄屏抽屉）', () => {
    expect(ws.match(/:plans="planDirectory"/g)?.length).toBe(2);
    expect(ws).toContain('const planDirectory = computed(() => collectPlanDirectory(state.turns));');
  });

  it('Workspace 监听 planOpenBus 打开计划详情页签（点击流内计划卡 → 右栏完整详情）', () => {
    expect(ws).toContain('planOpenBus.state.seq');
    const body = fnBody(ws, 'function openPlanDetail(item: PlanDirectoryItem)', '/** 摘要行');
    expect(body).toContain('ensureSidePaneOpen();');
    expect(body).toContain('siderTabs.openPlan(item.key');
    expect(ws).toContain('const item = planDirectory.value.find((p) => p.planId === planId);');
  });

  it('Workspace 文件打开 / 切版本 / 恢复都写文件页签；返回文件列表切回文件页签', () => {
    const helper = fnBody(ws, 'function openFileTab(path: string', '/** Q10-11');
    expect(helper).toContain('siderTabs.openFile(path');
    expect(helper).toContain('filePanel.openSaved({ path, version: version ?? null });');
    expect(fnBody(ws, 'function onFpPick(path: string)', '/** Q1')).toContain('openFileTab(path);');
    const ver = fnBody(ws, 'function onFpVersion(version: number)', 'function onFpDownload');
    expect(ver).toContain('openFileTab(path, version);');
    const back = fnBody(ws, 'function onFpBack()', 'function onFpVersion');
    expect(back).toContain('filePanel.openList();');
    expect(back).toContain("siderTabs.show('files');");
    const restore = fnBody(ws, 'async function onFpRestore()', '/** 批3.6');
    expect(restore).toContain('openFileTab(s.path);');
  });

  it('目录 / 子会话入口先打开右栏宿主；openCount 回调不把刚切到的目录/子会话/计划页签拉回文件', () => {
    const dirFn = fnBody(ws, 'function openSubagentDirectory()', '/** 右栏顶层');
    expect(dirFn).toContain('if (!filePanel.state.open) {');
    expect(dirFn).toContain('filePanel.openList();');
    expect(dirFn).toContain("siderTabs.show('directory');");
    const childFn = fnBody(ws, 'function onOpenSubagent(runId: string)', '/** 胶囊底部');
    expect(childFn).toContain('if (!filePanel.state.open) {');
    expect(childFn).toContain('filePanel.openList();');
    expect(childFn).toContain('siderTabs.showChild(runId');
    // onToggleFiles 显式切回文件页签，再 openList
    const toggle = fnBody(ws, 'function onToggleFiles()', 'function onFpPick');
    expect(toggle).toContain("siderTabs.show('files');");
    expect(toggle).toContain('filePanel.openList();');
    // openCount 监听对 directory / plans / plan: / child: 开豁免（仅 mode==='list' 时），避免覆盖紧接其后的目标页签
    const watchBlock = pane.slice(pane.indexOf('filePanel.state.openCount'));
    expect(watchBlock).toContain("openCount");
    expect(watchBlock).toContain("cur === 'directory'");
    expect(watchBlock).toContain("cur === 'plans'");
    expect(watchBlock).toContain("cur.startsWith('plan:')");
    expect(watchBlock).toContain("cur.startsWith('child:')");
    expect(watchBlock).toContain("st.mode === 'list' &&");
  });

  it('WorkspaceSidePane 把 showPlans / fileTabs / planTabs 传给 buildSideTabs，并同步文件页签与 FilePanel', () => {
    expect(pane).toContain('showPlans: planItems.value.length > 0');
    expect(pane).toContain('fileTabs: siderTabs.state.fileTabs');
    expect(pane).toContain('planTabs: siderTabs.state.planTabs');
    expect(pane).toContain('function syncFilePanelToActive()');
    const close = fnBody(pane, 'function closeTab(t: SideTabEntry)', 'function onOpenRun');
    expect(close).toContain('siderTabs.closeFileTab(t.path);');
    expect(close).toContain('siderTabs.closePlanTab(t.planKey);');
    expect(close).toContain('siderTabs.closeChild(t.runId);');
    expect(close).toContain('syncFilePanelToActive();');
    const watchOpenCount = pane.slice(pane.indexOf('filePanel.state.openCount'));
    expect(watchOpenCount).toContain('siderTabs.openFile(st.path, { version: st.version });');
    expect(pane).toContain('data-testid="plans-directory"');
    expect(pane).toContain('data-testid="plan-detail"');
  });

  it('PlanCard：紧凑态点击请求详情；完整详情态渲染全部步骤与中文状态（不只靠颜色）', () => {
    expect(planCard).toContain('requestPlanDetailOpen(String(props.plan?.planId');
    expect(planCard).toContain('full?: boolean;');
    expect(planCard).toContain('v-if="full"');
    expect(planCard).toMatch(/v-for="\(s, i\) in plan\.steps"[\s\S]*?class="pstep-full"/);
    expect(planCard).toContain('stepStateLabel');
    expect(planCard).toContain("done: '已完成'");
    expect(planCard).toContain('@click="onCardClick"');
  });

  it('DSFlash D-16：无 planId 的旧卡不挂按钮语义；计划目录空态说明历史不保留；详情查不到给兜底文案', () => {
    expect(planCard).toContain("const clickable = computed(() => !props.full && !!String(props.plan?.planId || '').trim());");
    expect(planCard).toContain(`:role="clickable ? 'button' : undefined"`);
    expect(planCard).toContain(':tabindex="clickable ? 0 : undefined"');
    expect(planCard).toContain(`:aria-label="clickable ? '查看计划详情' : undefined"`);
    expect(planCard).toContain('if (!clickable.value) return;');
    expect(pane).toContain('暂无计划（历史会话不保留计划步骤）');
    expect(pane).toContain('class="sp-plan-missing"');
    expect(pane).toContain('这条计划已不在当前会话里，请回到「计划」目录重新选择。');
  });
});
