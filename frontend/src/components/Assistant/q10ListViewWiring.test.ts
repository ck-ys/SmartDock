/**
 * Q10-18 / Q10-19 / Q10-20 / Q10-24 任务列表接线守卫（读源码）：
 * - 右键/长按菜单：Teleport fixed 定位、五项复用现有处理函数、外部点击/ Esc 关闭、触摸长按计时且长按后不误触打开；
 * - 时间分组到周/月走纯函数 conversationTimeGroup，排序走服务端 sort 参数并重拉；
 * - 任务标题悬停看全文；行内重命名回车不冒泡；悬停操作按钮键盘焦点可见。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');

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

describe('Q10-18 会话右键/长按菜单接线', () => {
  it('任务行接右键与触摸长按：contextmenu 打开菜单，pointerdown/up/cancel 管长按，click 经长按防误触', () => {
    expect(ws).toContain('@contextmenu.prevent="openConvMenu($event, c)"');
    expect(ws).toContain('@pointerdown="onConvPointerDown($event, c)"');
    expect(ws).toContain('@pointerup="cancelConvLongPress"');
    expect(ws).toContain('@pointercancel="cancelConvLongPress"');
    expect(ws).toContain('@click="onConvItemClick(c)"');
  });

  it('菜单 Teleport 到 body：fixed 定位、五个动作按纯函数列表渲染、点选走统一分发', () => {
    expect(ws).toContain('<Teleport to="body">');
    expect(ws).toContain('role="menu"');
    expect(ws).toContain('aria-label="会话操作"');
    expect(ws).toContain('convMenuItemsFor(convMenu.c)');
    expect(ws).toContain('@click="onConvMenuAction(it.key)"');
    expect(ws).toContain("from './conversationMenu';");
    expect(ws).toContain('LONG_PRESS_MS,');
    expect(ws).toContain('clampConvMenuPosition,');
    expect(ws).toContain('convMenuItems,');
    expect(ws).toContain('type ConvMenuAction');
    const css = ws.slice(ws.indexOf('<style lang="scss" scoped>'));
    expect(css).toMatch(/\.conv-ctx\s*\{[^}]*position:\s*fixed/);
  });

  it('打开/关闭与复用既有处理：置顶 togglePin、重命名 startRename、归档 archiveConv、删除 deleteConv、标为未读', () => {
    const open = fnBody(ws, 'function openConvMenuAt(', 'function openConvMenu(');
    expect(open).toContain('clampConvMenuPosition(');
    expect(open).toContain("c.id === 'tmp'");
    const lp = fnBody(ws, 'function onConvPointerDown(', 'function onConvItemClick(');
    expect(lp).toContain('LONG_PRESS_MS');
    expect(lp).toContain('openConvMenuAt(');
    const act = fnBody(ws, 'function onConvMenuAction(', '/** 重命名');
    expect(act).toContain("case 'pin':");
    expect(act).toContain('void togglePin(c);');
    expect(act).toContain("case 'rename':");
    expect(act).toContain('startRename(c);');
    expect(act).toContain("case 'unread':");
    expect(act).toContain("case 'archive':");
    expect(act).toContain('void archiveConv(c);');
    expect(act).toContain("case 'delete':");
    expect(act).toContain('void deleteConv(c);');
  });

  it('外部点击与 Esc 关闭菜单：Esc 走既有分层（sessionMenuOpen），不落到停止生成', () => {
    const docDown = fnBody(ws, 'function onDocPointerDown(', 'const agentGroups = computed');
    expect(docDown).toContain('convMenu.value');
    expect(docDown).toContain('closeConvMenu()');
    const esc = fnBody(ws, 'function onPageEsc(e: KeyboardEvent)', 'watch(sideOpen');
    expect(esc).toContain('sessionMenuOpen: !!convMenu.value');
    expect(esc).toMatch(/case 'session-menu':\s*\n\s*closeConvMenu\(\);/);
  });
});

describe('Q10-19 时间分组到周/月 + 创建/更新时间排序接线', () => {
  it('分组走 conversationTimeGroup 纯函数；排序状态传给服务端列表并重拉', () => {
    expect(ws).toContain("from './conversationTimeGroup';");
    expect(ws).toContain('CONVERSATION_SORT_OPTIONS,');
    expect(ws).toContain('groupConversationsByTime,');
    expect(ws).toContain('type ConversationSortKey');
    const grouped = fnBody(ws, 'const grouped = computed', '// 搜到已归档的会话时自动展开归档组');
    expect(grouped).toContain('groupConversationsByTime(rest');
    expect(grouped).toContain('now: nowTick.value');
    expect(grouped).toContain('sort: convSort.value');
    expect(ws).toContain('const convSort = ref<ConversationSortKey>(\'lastMsgDesc\');');
    // 列表请求带 sort；切换排序强制重拉（页数回到 1）
    expect(ws).toContain("listConversations({ pageNum: 1, pageSize: 50, status: 'ALL', sort: convSort.value })");
    const loadMore = fnBody(ws, 'async function loadMoreConversations()', '/** 左侧列表的显式点击入口');
    expect(loadMore).toContain("listConversations({ pageNum: convPageNum.value, pageSize: 50, status: 'ALL', sort: convSort.value })");
    const pickSort = fnBody(ws, 'function pickSort(', 'function onDocPointerDown(');
    expect(pickSort).toContain('convSort.value = k;');
    expect(pickSort).toContain('convPageNum.value = 1;');
    expect(pickSort).toContain('convLoadInFlight = null;');
    expect(pickSort).toContain('void loadConversations();');
  });

  it('筛选菜单里有排序选项入口（按更新/创建时间，新/旧在前）', () => {
    expect(ws).toContain('v-for="s in CONVERSATION_SORT_OPTIONS"');
    expect(ws).toContain('@click="pickSort(s.key)"');
    expect(ws).toContain(':aria-checked="convSort === s.key"');
    expect(ws).toContain('role="menuitemradio"');
  });
});

describe('Q10-20 / Q10-24 标题全文与重命名/键盘焦点接线', () => {
  it('Q10-20 任务标题悬停显示完整标题（活动行与归档行都有）', () => {
    const matches = ws.match(/:title="displayTitle\(c\)"/g) ?? [];
    expect(matches.length).toBeGreaterThanOrEqual(2);
  });

  it('Q10-24 行内重命名回车阻止冒泡并阻止默认；悬停操作按钮键盘聚焦可见', () => {
    expect(ws).toContain('@keydown.enter.stop.prevent="saveRename(c)"');
    expect(ws).toContain('@keydown.esc.stop.prevent="renamingId = \'\'"');
    expect(ws).toMatch(/\.c-ops\s*\{[\s\S]*?button\s*\{[\s\S]*?&:focus-visible\s*\{/);
    expect(ws).toContain('&:focus-within .c-ops');
  });
});
