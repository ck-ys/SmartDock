/**
 * Q10-16 / Q10-17 置顶与未读服务端同步接线守卫（读源码）：
 * - 服务端置顶：列表回包 isPinned 同步进 convPins；点置顶走 pinConversation 乐观更新，失败回滚 + 明确提示；
 * - 服务端未读：打开会话调 markConversationRead 并清本行未读点；列表行显示带文字的未读标记；筛选菜单可只看未读；
 * - 纯逻辑走 conversationSync.ts，不把判定散在模板里。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const drawer = read('AssistantDrawer.vue');
const pinsSrc = read('conversationPins.ts');
const apiSrc = fs
  .readFileSync(path.resolve(dir, '../../api/smartdock/assistant/index.ts'), 'utf8')
  .replace(/\r\n/g, '\n');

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

describe('Q10-16 服务端置顶同步接线', () => {
  it('conversationPins 提供 syncConvPins：去重写盘，未初始化键时不碰存储', () => {
    expect(pinsSrc).toContain('export function syncConvPins(');
    const fn = fnBody(pinsSrc, 'export function syncConvPins(');
    expect(fn).toContain('if (!PIN_KEY)');
    expect(fn).toContain('localStorage.setItem(PIN_KEY');
  });

  it('列表回包按 isPinned 同步 convPins（首屏与加载更多都同步）', () => {
    expect(ws).toContain("import { filterUnreadConversations, loadLocalUnread, mergeLocalUnread, pinnedIdsFromRows, rowIsPinned, rowIsUnread, saveLocalUnread } from './conversationSync';");
    expect(ws).toContain('syncConvPins(');
    expect(ws).toContain('syncPinsFromRows(head);');
    // 加载更多也按服务端字段同步
    const more = fnBody(ws, 'async function loadMoreConversations()', '/** 左侧列表的显式点击入口');
    expect(more).toContain('syncPinsFromRows(conversations.value);');
  });

  it('togglePin 走 pinConversation 服务端接口：先乐观更新行与置顶表，失败回滚并提示', () => {
    const fn = fnBody(ws, 'async function togglePin(c: AssistantConversation)', '/** 重命名');
    expect(fn).toContain('await pinConversation(c.id, next);');
    expect(fn).toContain("c.isPinned = next ? '1' : '0';");
    expect(fn).toContain('syncConvPins(');
    // 失败回滚到操作前
    expect(fn).toContain('syncConvPins(prevPins)');
    expect(fn).toContain("pushToast(next ? '置顶失败，请稍后再试' : '取消置顶失败，请稍后再试', 'err')");
    expect(apiSrc).toContain('export function pinConversation');
    expect(apiSrc).toContain('`/assistant/conversation/${id}/pin`');
  });

  it('GLM54 P2-5：抽屉置顶也走服务端 pinConversation（乐观 + 失败回滚），不再只写 localStorage', () => {
    expect(drawer).toContain('pinConversation');
    expect(drawer).not.toMatch(/import \{[^}]*toggleConvPin[^}]*\} from '\.\/conversationPins'/);
    const fn = fnBody(drawer, 'async function togglePin(c: FpConv)', 'async function archiveConv');
    expect(fn).toContain('await pinConversation(c.id, next);');
    expect(fn).toContain("c.isPinned = next ? '1' : '0';");
    expect(fn).toContain('syncConvPins(prevPins)');
    expect(fn).toContain("pushToast(next ? '置顶失败，请稍后再试' : '取消置顶失败，请稍后再试', 'err')");
    // 抽屉列表回包也按服务端 isPinned 同步（带存量迁移回调）
    const load = fnBody(drawer, 'async function loadFpConvs(', 'async function loadMoreFpConvs');
    expect(load).toContain('syncConvPins(pinnedIdsFromRows(head), (id) => pinConversation(id, true));');
  });

  it('GLM54 P2-5：工作台首屏同步带存量迁移回调（本地旧置顶补写服务端）', () => {
    const fn = fnBody(ws, 'function syncPinsFromRows(rows: AssistantConversation[])', 'function markOpenedRead');
    expect(fn).toContain('syncConvPins(pinnedIdsFromRows(rows), (id) => pinConversation(id, true));');
  });
});

describe('Q10-17 服务端未读同步接线', () => {
  it('打开会话调 markConversationRead 并把本行未读点清掉', () => {
    expect(apiSrc).toContain('export function markConversationRead');
    expect(apiSrc).toContain('`/assistant/conversation/${id}/read`');
    expect(ws).toContain('markConversationRead(c.id)');
    const fn = fnBody(ws, 'function markOpenedRead(c: AssistantConversation)');
    expect(fn).toContain('c.unread = false');
    expect(fn).toContain('markConversationRead(c.id)');
    const open = fnBody(ws, 'async function openConversation(c: AssistantConversation', '/** 批A：检测到自动压缩');
    // Q5-1 D14：已读必须等目标真正打开成功（applyHistory + openingGuard.commit）后再发
    expect(open).toContain('markOpenedRead(c);');
    expect(open.indexOf('markOpenedRead(c);')).toBeGreaterThan(open.indexOf('openingGuard.commit(mySeq);'));
    expect(open.slice(0, open.indexOf("interruptGuard.proceed('switch', c.threadId)"))).not.toContain('markOpenedRead(c);');
  });

  it('任务行显示未读标记（不只靠颜色：title/aria-label 写明未读），且当前选中行不显示', () => {
    expect(ws).toMatch(/v-if="[^"]*rowIsUnread\(c\)[^"]*selectedId[^"]*"[^>]*class="c-unread"[^>]*aria-label="未读"/);
    expect(ws).toContain('class="c-unread"');
    expect(ws).toContain('title="未读"');
  });

  it('筛选菜单增加「只看未读」，agentGroups 按服务端 unread 过滤，空态有对应文案', () => {
    const views = fnBody(ws, 'const TASK_VIEWS', 'const taskFilter = ref');
    expect(views).toContain("{ key: 'unread', label: '只看未读' }");
    const groups = fnBody(ws, 'const agentGroups = computed', '/* 项目工作区 F3');
    expect(groups).toContain("taskFilter.value === 'unread'");
    expect(groups).toContain('filterUnreadConversations(act)');
    expect(ws).toContain("taskFilter === 'unread' ? '没有未读任务'");
  });

  it('未读计数/筛选走纯函数模块 conversationSync.ts', () => {
    expect(ws).toContain("import { filterUnreadConversations, loadLocalUnread, mergeLocalUnread, pinnedIdsFromRows, rowIsPinned, rowIsUnread, saveLocalUnread } from './conversationSync';");
  });
});

describe('DSFlash D-06：标为未读本机持久化兜底（后端无反向接口）', () => {
  it('工作台按 identity:scope 读写本地未读集合、与列表回包合并，并明确提示仅本机生效', () => {
    expect(ws).toContain('loadLocalUnread');
    expect(ws).toContain('saveLocalUnread');
    expect(ws).toContain('mergeLocalUnread');
    const mark = fnBody(ws, 'function markConvUnread(c: AssistantConversation)');
    expect(mark).toContain('persistLocalUnread()');
    expect(mark).toContain('仅本机');
    const read = fnBody(ws, 'function markOpenedRead(c: AssistantConversation)');
    expect(read).toContain('localUnreadIds.delete');
    const parts = fnBody(ws, 'function unreadStoreParts()');
    expect(parts).toContain('${id.tenantId}:${id.userId}');
  });
});
