/**
 * Q5-1（D12 / D13 / D14 / D15 / D16）接线守卫（读源码 + 纯函数）：
 * - D12/D13：任务列表搜索框标明「在已加载的任务中查找」；收起搜索立即清空过滤词恢复已加载列表；
 * - D14：打开会话的已读（本地清点 + 服务端 last_read_at）等 applyHistory + commit 成功后再发，
 *   取消切换（中断确认 / 草稿确认）与加载失败都不发；
 * - D15：Ctrl+F 全部会话范围首次回车命中首项，之后回车向下 / Shift+回车向上；
 * - D16：项目「…」菜单内 Esc 由最内层消费，关菜单并把焦点还给「更多」按钮，不传到页面 Esc 分层。
 * 既有能力（全部会话标题检索、草稿保护、权限）保持原样。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const row = read('FolderProjectRow.vue');
const findSrc = read('conversationFind.ts');

function fnBody(src: string, start: string, endMarker?: string): string {
  const at = src.indexOf(start);
  expect(at, `missing: ${start}`).toBeGreaterThanOrEqual(0);
  const rest = src.slice(at);
  if (endMarker) {
    const end = rest.indexOf(endMarker);
    return end > 0 ? rest.slice(0, end) : rest;
  }
  const m = rest.match(/\n}/);
  return m && m.index !== undefined ? rest.slice(0, m.index + 2) : rest;
}

describe('Q5-1 D12 / D13：任务列表查找只查已加载内容，收起清过滤', () => {
  it('输入框占位与读屏名写「在已加载的任务中查找」，不再笼统写「搜索会话标题」（agent 壳）', () => {
    const agentBranch = ws.slice(ws.indexOf('<template v-if="variant === \'agent\'">'), ws.indexOf('<template v-else>'));
    expect(agentBranch).toContain('v-model="kw"');
    expect(agentBranch).toContain('placeholder="在已加载的任务中查找"');
    expect(agentBranch).toContain('aria-label="在已加载的任务中查找"');
    expect(agentBranch).not.toContain('placeholder="搜索会话标题"');
  });

  it('搜索按钮收起走 toggleTaskSearch：清空 kw（收起即恢复已加载列表，不增加后台请求）', () => {
    expect(ws).toContain('@click="toggleTaskSearch"');
    const fn = fnBody(ws, 'function toggleTaskSearch()');
    expect(fn).toContain('nextTaskSearchState(taskSearchOpen.value, kw.value)');
    expect(fn).toContain('taskSearchOpen.value = next.open');
    expect(fn).toContain('kw.value = next.kw');
    expect(fn).not.toContain('listConversations');
    // 纯函数本体在 conversationFind.ts
    expect(findSrc).toContain('export function nextTaskSearchState(');
    const pure = fnBody(findSrc, 'export function nextTaskSearchState(');
    expect(pure).toContain("kw: next ? kw : ''");
  });

  it('既有标题过滤与 Ctrl+F 全部会话标题检索原样保留', () => {
    expect(ws).toContain('const filtered = computed(() =>');
    expect(ws).toContain("(c.title ?? '').toLowerCase().includes(q)");
    const search = fnBody(ws, 'function runFindAllSearch()', 'function scheduleFindAllSearch()');
    expect(search).toContain('listConversations({');
    expect(search).toContain('keyword: q');
  });
});

describe('Q5-1 D15：Ctrl+F 首次回车命中首项', () => {
  it('stepFind 走 advanceFindIndex（首次确认落首项），首次状态随查询 / 范围 / 开关复位', () => {
    expect(ws).toContain(
      "import { advanceFindIndex, cycleFindIndex, findCountText, findTurnMatches, nextTaskSearchState, type FindScope } from './conversationFind';"
    );
    expect(ws).toContain('const findApplied = ref(false);');
    const step = fnBody(ws, 'function stepFind(delta: number)');
    expect(step).toContain('advanceFindIndex(findIndex.value, total, delta, findApplied.value)');
    expect(step).toContain('findIndex.value = next.index');
    expect(step).toContain('findApplied.value = next.applied');
    expect(step).toContain('applyFindCurrent()');
    expect(ws).toMatch(/watch\(findQuery, \(\) => \{\s*findIndex\.value = 0;\s*findApplied\.value = false;/);
    const scope = fnBody(ws, 'function pickFindScope(scope: FindScope)');
    expect(scope).toContain('findIndex.value = 0;');
    expect(scope).toContain('findApplied.value = false;');
    const open = fnBody(ws, 'function openFindBar()', 'function closeFindBar(');
    expect(open).toContain('findApplied.value = false;');
    const close = fnBody(ws, 'function closeFindBar()', 'async function runFindAllSearch()');
    expect(close).toContain('findApplied.value = false;');
    // 输入框回车仍走 stepFind；已确认后上下由纯函数处理
    expect(ws).toContain('@keydown.enter.prevent="stepFind($event.shiftKey ? -1 : 1)"');
    expect(findSrc).toContain('export function advanceFindIndex(');
  });
});

describe('Q5-1 D14：取消切换 / 加载失败不标已读，打开成功后才本地 + 远端标已读', () => {
  it('markOpenedRead 只在 applyHistory + openingGuard.commit 之后；确认分支前与失败分支都不调用', () => {
    const open = fnBody(ws, 'async function openConversation(c: AssistantConversation', '/** 批A：检测到自动压缩');
    const markAt = open.indexOf('markOpenedRead(c);');
    const proceedAt = open.indexOf("interruptGuard.proceed('switch', c.threadId)");
    const guardAt = open.indexOf("folderWorkspace.confirmDraftChange('switch')");
    const applyAt = open.indexOf('applyHistory(list, c.threadId, issueRows, c.id);');
    const commitAt = open.indexOf('openingGuard.commit(mySeq);');
    expect(markAt).toBeGreaterThanOrEqual(0);
    expect(proceedAt).toBeGreaterThanOrEqual(0);
    expect(guardAt).toBeGreaterThan(proceedAt);
    expect(applyAt).toBeGreaterThanOrEqual(0);
    expect(commitAt).toBeGreaterThan(applyAt);
    // 取消切换（中断确认 / 草稿确认）发生在前面：之前绝不能清未读 / 发已读请求
    expect(open.slice(0, proceedAt)).not.toContain('markOpenedRead(');
    expect(open.slice(0, guardAt)).not.toContain('markOpenedRead(');
    // 成功打开（commit）之后才标已读
    expect(markAt).toBeGreaterThan(commitAt);
    // 加载失败 catch 不标已读
    const catchAt = open.indexOf('} catch {', commitAt);
    expect(catchAt).toBeGreaterThan(commitAt);
    const finallyAt = open.indexOf('} finally {', catchAt);
    expect(open.slice(catchAt, finallyAt)).not.toContain('markOpenedRead');
    // markOpenedRead 自身保持本地清点 + 远端 markConversationRead
    const fn = fnBody(ws, 'function markOpenedRead(c: AssistantConversation)');
    expect(fn).toContain('c.unread = false');
    expect(fn).toContain('localUnreadIds.delete');
    expect(fn).toContain('markConversationRead(c.id)');
  });

  it('草稿保护与中断确认保持原顺序（先确认再开始加载）', () => {
    const open = fnBody(ws, 'async function openConversation(c: AssistantConversation', '/** 批A：检测到自动压缩');
    const proceedAt = open.indexOf("interruptGuard.proceed('switch', c.threadId)");
    const guardAt = open.indexOf("folderWorkspace.confirmDraftChange('switch')");
    const beginAt = open.indexOf('openingGuard.begin(c, c.id)');
    expect(proceedAt).toBeGreaterThanOrEqual(0);
    expect(guardAt).toBeGreaterThan(proceedAt);
    expect(beginAt).toBeGreaterThan(guardAt);
  });
});

describe('Q5-1 D16：项目菜单 Esc 最内层消费并回焦', () => {
  it('菜单容器接 onMenuKeydown；Esc preventDefault + stopPropagation + closeMenu(true)', () => {
    expect(row).toContain('@keydown="onMenuKeydown"');
    expect(row).not.toContain('@keydown.stop');
    const fn = fnBody(row, 'function onMenuKeydown(e: KeyboardEvent)');
    expect(fn).toContain("if (e.key === 'Escape')");
    expect(fn).toContain('e.preventDefault();');
    expect(fn).toContain('e.stopPropagation();');
    expect(fn).toContain('closeMenu(true);');
    // document 兜底监听在捕获阶段先吃掉并关闭，避免页面 Esc 分层先收到（如停流）
    const doc = fnBody(row, 'function onDocKey(e: KeyboardEvent)');
    expect(doc).toContain("if (e.key !== 'Escape' || !menuOpen.value)");
    expect(doc).toContain('e.preventDefault();');
    expect(doc).toContain('e.stopPropagation();');
    expect(doc).toContain('closeMenu(true);');
    expect(row).toMatch(/document\.addEventListener\('keydown', onDocKey, true\)/);
    expect(row).toMatch(/document\.removeEventListener\('keydown', onDocKey, true\)/);
  });
});
