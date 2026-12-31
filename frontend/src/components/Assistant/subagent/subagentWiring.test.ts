/**
 * WP-E 接线守卫（读源码断言）：
 * 主对话摘要行 / MsgFlow 透传 / Workspace 侧栏宿主与活动胶囊 / 只在 agent 工作台启用 /
 * FilePanel 嵌入模式 / 新组件只读与永不展开约束。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const workspace = read('../AssistantWorkspace.vue');
const msgFlow = read('../MsgFlow.vue');
const turnBlock = read('../TurnBlock.vue');
const filePanel = read('../FilePanel.vue');
const capsuleRow = read('../StatusCapsuleRow.vue');
const statusCapsules = read('../statusCapsules.ts');
const sidePane = read('../WorkspaceSidePane.vue');
const memberDrawer = read('../TeamMemberDrawer.vue');
const summaryRow = read('./SubagentSummaryRow.vue');
const childView = read('./SubagentChildView.vue');
const directoryPane = read('./SubagentDirectoryPane.vue');
const polling = read('./useSubagentPolling.ts');
const useAssistant = read('../useAssistant.ts');
const toolVerbs = read('../toolVerbs.ts');

const tplOf = (src: string) => src.slice(src.indexOf('<template>'), src.indexOf('<script'));

describe('WP-E 接线：TurnBlock dispatch_subagent → SubagentSummaryRow', () => {
  it('Q9-08：dispatch_subagent 一律渲染摘要行（不再限 subagentMode），且不进入普通工具组', () => {
    expect(turnBlock).toContain('import SubagentSummaryRow from');
    // Q9-08：时间线条目由 buildTimeline 产出 kind='subagent'（dispatch_subagent 无条件特殊，见 turnTimeline.test.ts），模板按 kind 渲染
    expect(turnBlock).toContain(`v-else-if="it.kind === 'subagent'"`);
    expect(turnBlock).toContain('v-bind="dispatchRowOf(it.step)"');
    expect(turnBlock).toContain('@open-subagent="(id) => emit(\'open-subagent\', id)"');
    expect(turnBlock).not.toContain('(props.subagentMode && s.name === \'dispatch_subagent\')');
    expect(turnBlock).toContain("s.name === 'todo_write' || s.name === 'dispatch_subagent'");
  });
  it('subagentMode 默认 false（保留宿主兼容，摘要行已不再依赖它）', () => {
    expect(turnBlock).toMatch(/\{\s*autoLoadDiffs: true, threadBusy: false, subagentMode: false\s*\}/);
    expect(turnBlock).toContain('subagentMode?: boolean;');
  });
  it('runId 从工具结果 JSON 解析，取不到时回退 args 的 name/task 静态展示', () => {
    expect(turnBlock).toContain('parseDispatchResult(step.resultFull || \'\')');
    expect(turnBlock).toContain('parseDispatchArgs(step.argsText || \'\')');
    expect(turnBlock).toMatch(/runId:\s*result\?\.runId/);
    expect(turnBlock).toMatch(/parseDispatchBrief\(step\.brief \|\| ''\)/);
    expect(turnBlock).toMatch(/name:\s*result\?\.name \|\| args\.name/);
    expect(turnBlock).toMatch(/task:\s*args\.task/);
  });
  it('对外声明 open-subagent 事件', () => {
    expect(turnBlock).toContain("'open-subagent': [runId: string];");
  });
});

describe('WP-E 接线：MsgFlow 透传 subagentMode 与 open-subagent', () => {
  it('TurnBlock 收到 subagentMode 并把 open-subagent 继续上抛', () => {
    expect(msgFlow).toContain(':subagent-mode="subagentMode"');
    expect(msgFlow).toContain('@open-subagent="(id) => emit(\'open-subagent\', id)"');
    expect(msgFlow).toContain('subagentMode?: boolean;');
    expect(msgFlow).toContain("'open-subagent': [runId: string];");
  });
});

describe('WP-E 接线：AssistantWorkspace 宿主', () => {
  it('只在 variant=agent 时传 subagentMode 与启用轮询；会话页线程传空停止轮询', () => {
    expect(workspace).toContain('const subagentThreadId = computed(() => (props.variant === \'agent\' ? state.threadId || \'\' : \'\'));');
    expect(workspace).toContain('const subagentPolling = useSubagentPolling(subagentThreadId);');
    expect(workspace).toContain(':subagent-mode="variant === \'agent\'"');
    expect(workspace).toContain('@open-subagent="onOpenSubagent"');
    expect((workspace.match(/:show-directory="variant === 'agent' \? undefined : false"/g) ?? []).length).toBe(2);
  });
  it('活动胶囊行接 open-subagent / stop-subagent / open-directory，胶囊数据带 subagentRuns', () => {
    expect(workspace).toContain('@open-subagent="onOpenSubagent"');
    expect(workspace).toContain('@stop-subagent="onStopSubagent"');
    expect(workspace).toContain('@open-directory="openSubagentDirectory"');
    expect(workspace).toContain('subagentRuns: subagentStore.allRuns()');
  });
  it('onOpenSubagent 先确保右栏宿主打开，再切到该 run 的只读页签；目录入口切到 directory', () => {
    expect(workspace).toMatch(/function onOpenSubagent\(runId: string\)[\s\S]*?if \(!filePanel\.state\.open\) \{\s*filePanel\.openList\(\);\s*\}[\s\S]*?siderTabs\.showChild\(runId/);
    expect(workspace).toMatch(/function openSubagentDirectory\(\)[\s\S]*?if \(!filePanel\.state\.open\) \{\s*filePanel\.openList\(\);\s*\}[\s\S]*?siderTabs\.show\('directory'\)/);
  });
  it('停止按钮调 stopSubagentRun，成功/失败 toast 人话，最后刷新目录', () => {
    expect(workspace).toMatch(/async function onStopSubagent\(runId: string, done\?: \(ok: boolean\) => void\)[\s\S]*?stopSubagentRun\(runId, state\.threadId\)[\s\S]*?ElMessage\.success\([\s\S]*?ElMessage\.error\([\s\S]*?subagentPolling\.refresh\(\)/);
  });
  it('dispatch_subagent 结果出现时按 runId 变化唤醒轮询（新建会话首轮 404 停表后仍能拉回运行态）', () => {
    expect(workspace).toContain('dispatchRunIdsFromTurns');
    const start = workspace.indexOf('const dispatchRunIds = computed(');
    const end = workspace.indexOf('function onOpenSubagent', start);
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    const wakeBlock = workspace.slice(start, end);
    expect(wakeBlock).toMatch(/dispatchRunIdsFromTurns\(state\.turns\)\.join\('\|'\)/);
    expect(wakeBlock).toMatch(/watch\(dispatchRunIds,\s*\(ids\)\s*=>\s*\{\s*if\s*\(ids\)\s*\{\s*subagentPolling\.refresh\(\);/);
  });
  it('宽屏常驻栏与窄屏抽屉都包 WorkspaceSidePane，抽屉宽 88%，FilePanel 走 #file 插槽（embedded + 受控 tab）', () => {
    expect((workspace.match(/<workspace-side-pane\b/g) ?? []).length).toBe(2);
    expect((workspace.match(/<template #file="\{ tab \}">/g) ?? []).length).toBe(2);
    expect(workspace).toContain('size="88%"');
    expect(workspace).not.toContain('size="86%"');
    const tags = workspace.match(/<file-panel\b[^>]*\/>/g) ?? [];
    expect(tags).toHaveLength(2);
    for (const tag of tags) {
      expect(tag).toContain('embedded');
      expect(tag).toContain(':tab="tab"');
      expect(tag).toContain('@update:tab="onSideTab"');
    }
    expect(workspace).toContain('@retry="subagentPolling.retryDirectory()"');
    expect(workspace).toContain('@load-more="onDirectoryLoadMore"');
    // 不得再把它直接接到 loadMoreEnded()：那会丢掉面板给的「请求结束」回调，按钮只能靠猜判断请求完了没有
    expect(workspace).not.toContain('@load-more="subagentPolling.loadMoreEnded()"');
  });
  it('目录「再显示」请求结束由宿主回调面板：onDirectoryLoadMore 无论请求完成或抛错都回调 done（审查回修 P2-1）', () => {
    expect((workspace.match(/@load-more="onDirectoryLoadMore"/g) ?? []).length).toBe(2);
    const start = workspace.indexOf('async function onDirectoryLoadMore(done?: () => void)');
    expect(start, 'onDirectoryLoadMore 签名带 done 回调').toBeGreaterThan(-1);
    const fn = workspace.slice(start, workspace.indexOf('/* =====', start));
    expect(fn).toMatch(/try\s*\{\s*await subagentPolling\.loadMoreEnded\(\);\s*\}\s*finally\s*\{\s*done\?\.\(\);\s*\}/);
    // 面板：load-more 事件带 done；忙碌标记只在回调（且令牌未变）或切换过滤时复位，不再靠监听属性变化去猜
    const pane = read('./SubagentDirectoryPane.vue');
    expect(pane).toContain("'load-more': [done: () => void];");
    expect(pane).toMatch(/emit\('load-more', \(\) => \{\s*if \(token === moreToken\) \{\s*moreBusy\.value = false;\s*\}\s*\}\);/);
    expect(pane).not.toMatch(/\(\) => \[props\.ended\.length, props\.endedTotal/);
    // 右栏壳原样转发回调
    expect(read('../WorkspaceSidePane.vue')).toContain(`@load-more="emit('load-more', $event)"`);
  });
  it('目录错误条的「重试」走 retryDirectory()：先清旧错误、置为加载中再重新读取；不再直接绑 refresh()（Q7-2 审查回修）', () => {
    expect((workspace.match(/@retry="subagentPolling\.retryDirectory\(\)"/g) ?? []).length).toBe(2);
    // 直接绑 refresh() 时，重试请求在飞期间旧错误条原样占着屏，再失败画面零变化，用户以为按钮没生效
    expect(workspace).not.toContain('@retry="subagentPolling.refresh()"');
    const polling = read('./useSubagentPolling.ts');
    // 去掉块注释再比：注释里提到的 setLoading 不算数
    const code = polling.replace(/\/\*[\s\S]*?\*\//g, '');
    const fn = (name: string): string => {
      const start = code.indexOf(`function ${name}(): void {`);
      expect(start, `${name} 存在`).toBeGreaterThan(-1);
      return code.slice(start, code.indexOf('\n  }', start) + 4);
    };
    // retryDirectory 整个函数从上到下只许是这三步：守卫 → 置加载中 → 重新读取（前后多一句、守卫少一半都算改坏）
    expect(fn('retryDirectory')).toMatch(
      /^function retryDirectory\(\): void \{\s*if \(!currentThread \|\| disposed\) \{\s*return;\s*\}\s*subagentStore\.setLoading\(true\);\s*refresh\(\);\s*\}\s*$/
    );
    // 普通 refresh() 里不许出现 setLoading（连引用都不许：先存进变量再调也算）——
    // 它还被「派出子智能体后唤醒轮询」「停止后刷新」「专家团状态变化」复用，在那里置 loading 会把「再显示」展开的条数收回去
    expect(fn('refresh')).not.toMatch(/\bsetLoading\b/);
  });
});

describe('WP-E 接线：FilePanel 嵌入模式（不把子智能体塞进 FilePanel 内部 activeTab）', () => {
  it('嵌入时不渲染自己的双页签条，改为受控 tab + update:tab', () => {
    expect(filePanel).toContain('<div v-if="!embedded" class="fp-tabs" role="group" aria-label="右侧面板页签">');
    expect(filePanel).toContain('embedded?: boolean;');
    expect(filePanel).toContain('tab?: \'files\' | \'review\';');
    expect(filePanel).toContain("'update:tab': [tab: 'files' | 'review'];");
    expect(filePanel).toMatch(/const activeTab = computed<'files' \| 'review'>\(\{[\s\S]*?props\.embedded \? \(props\.tab === 'review' \? 'review' : 'files'\) : innerTab\.value/);
    expect(filePanel).toMatch(/&\.is-embedded \{\r?\n\s*border-left: 0;\r?\n\s*\}/);
  });
  it('FilePanel 内不出现子智能体相关逻辑（子智能体由 WorkspaceSidePane 承担）', () => {
    expect(filePanel).not.toContain('subagent');
    expect(filePanel).not.toContain('Subagent');
  });
  it('WorkspaceSidePane 负责目录 / 子会话页签，并保留文件/审查插槽与关闭按钮', () => {
    expect(sidePane).toContain('<slot name="file" :tab="fileTab" />');
    expect(sidePane).toContain('<subagent-directory-pane');
    expect(sidePane).toContain('<subagent-child-view');
    expect(sidePane).toContain("'(min-width: 768px)'");
    expect(sidePane).toContain('buildSideTabs');
    expect(sidePane).toContain("emit('close')");
  });
});

describe('WP-E 约束：只读子会话无输入/无停止；摘要行永不展开；目录无输入/停止', () => {
  it('SubagentChildView 模板没有任何输入框/按钮/可编辑控件', () => {
    const tpl = tplOf(childView);
    expect(tpl).not.toMatch(/<input\b/i);
    expect(tpl).not.toMatch(/<textarea\b/i);
    expect(tpl).not.toMatch(/<select\b/i);
    expect(tpl).not.toMatch(/<button\b/i);
    expect(tpl).not.toContain('contenteditable');
    expect(childView).not.toContain('stopSubagentRun');
    expect(childView).not.toContain('open-subagent');
  });
  it('SubagentChildView 只读说明原文保留', () => {
    expect(childView).toContain('只读回看：子智能体自己设置待办、改文件的过程实时可见；没有输入框，不能替它改待办或停止，停止回主对话活跃中胶囊；手机档不提供子智能体目录。');
  });
  it('步骤行工具中文名与管理工具名册 / 后端元数据一致', () => {
    // 2026-12-27 对齐 ZCode 工作包 B：ACT 词典挪到 toolVerbs.ts 纯模块
    expect(toolVerbs).toContain("dispatch_subagent: '派发子智能体'");
    expect(toolVerbs).toContain("wait_subagents: '等待子智能体'");
  });
  it('活跃中胶囊子体行动作单行省略 + title 全量', () => {
    expect(capsuleRow).toContain(':title="d.text"');
    expect(capsuleRow).toMatch(/\.cap-li-main\.is-clickable\s+\.cap-dt\s*>\s*span\s*\{[^}]*text-overflow:\s*ellipsis/);
  });
  it('SubagentChildView diff 预览最多 12 行', () => {
    expect(childView).toContain('f.diff.slice(0, 12)');
  });
  it('SubagentSummaryRow 无展开箭头/无 aria-expanded，整行 role=button + Enter/Space', () => {
    const tpl = tplOf(summaryRow);
    expect(tpl).not.toContain('aria-expanded');
    expect(tpl).not.toContain('chevron');
    expect(tpl).not.toMatch(/IconSpan[^>]*name="(chevron|arrow)/);
    expect(summaryRow).toContain(":role=\"clickable ? 'button' : undefined\"");
    expect(summaryRow).toContain(":tabindex=\"clickable ? 0 : undefined\"");
    expect(summaryRow).toContain('@keydown.enter.prevent="onActivate"');
    expect(summaryRow).toContain('@keydown.space.prevent="onActivate"');
  });
  it('SubagentDirectoryPane 模板无输入框；除整行按钮/重试/再显示外无其它操作钮', () => {
    const tpl = tplOf(directoryPane);
    expect(tpl).not.toMatch(/<input\b/i);
    expect(tpl).not.toMatch(/<textarea\b/i);
    const buttons = tpl.match(/<button\b[^>]*class="([^"]+)"/g) ?? [];
    expect(buttons.length).toBeGreaterThan(0);
    for (const b of buttons) {
      expect(b).toMatch(/class="(sd-row|sd-retry|sd-more|sd-more)"/);
    }
    expect(tpl).not.toContain('停止');
  });
  it('轮询 composable：1000ms / hidden 暂停 / 卸载清理 / 失败静默 / 线程切换重置', () => {
    expect(polling).toContain("group: 'all'");
    expect(polling).toContain('1000');
    expect(polling).toContain("addEventListener('visibilitychange'");
    expect(polling).toContain("removeEventListener('visibilitychange'");
    expect(polling).toContain('onBeforeUnmount');
    expect(polling).toContain('afterSeq');
    expect(polling).toContain('siderTabs.reset()');
  });
  it('子会话宿主把详情加载态与错误传给 SubagentChildView（P1-01）', () => {
    expect(sidePane).toContain(':loading="activeChildLoading"');
    expect(sidePane).toContain(':error="activeChildError"');
    expect(memberDrawer).toContain(':loading="detailLoading"');
    expect(memberDrawer).toContain(':error="detailError"');
  });
  it('活动胶囊（statusCapsules）label「活跃中」/ 新「子智能体」胶囊 / 目录计数', () => {
    expect(statusCapsules).toContain("label: '活跃中'");
    expect(statusCapsules).toContain("label: '子智能体'");
    expect(statusCapsules).toContain('directoryCount');
    expect(capsuleRow).toContain("'open-subagent': [runId: string]");
    expect(capsuleRow).toContain("'stop-subagent': [runId: string, done: (ok: boolean) => void]");
    expect(capsuleRow).toContain("'open-directory': []");
    expect(capsuleRow).toContain('子智能体目录 ·');
  });
  it('停止请求结束由父组件回调胶囊行：成败都回调，失败才放开按钮（P2-14 失败路径）', () => {
    // 胶囊行：把 done 交给父组件；成功保持禁用（等状态变化），失败立刻放开
    expect(capsuleRow).toContain("emit('stop-subagent', runId, (ok: boolean) => {");
    expect(capsuleRow).toContain('if (ok || !stopping.value[runId]) {');
    // 父组件：模板直接把处理函数交给事件（包一层箭头会丢第二个参数）；finally 里无论成败都回调
    expect(tplOf(workspace)).toContain('@stop-subagent="onStopSubagent"');
    const start = workspace.indexOf('async function onStopSubagent(runId: string, done?: (ok: boolean) => void)');
    expect(start, 'onStopSubagent 签名带 done 回调').toBeGreaterThan(0);
    const fn = workspace.slice(start, workspace.indexOf('/* =====', start));
    expect(fn).toContain('ok = true;');
    expect(fn).toMatch(/\} finally \{\s*done\?\.\(ok\);\s*subagentPolling\.refresh\(\);/);
  });
});
