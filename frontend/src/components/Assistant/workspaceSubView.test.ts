/**
 * 子页交互回归守卫：
 * - 用户显式点「新任务」或左侧会话/项目任务时，必须从 /agent 子页切回聊天主区；
 * - 刷新子页、设置页往返、轮询等静默恢复只更新数据，不得 router.push('/agent') 把用户弹回工作台首页。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FILE = path.join(HERE, 'AssistantWorkspace.vue');
const SRC = fs.readFileSync(FILE, 'utf8');

function fnBody(start: string, end: string): string {
  const from = SRC.indexOf(start);
  const to = SRC.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return SRC.slice(from, to);
}

describe('AssistantWorkspace 显式动作切回聊天主区，静默恢复不弹离子页', () => {
  it('ensureChatView 只在 navigate 且处于子页时跳回 /agent', () => {
    const body = fnBody('async function ensureChatView', 'async function onNewSession');
    expect(body).toContain('if (navigate && subView.value)');
    expect(body).toContain("await router.push('/agent')");
  });

  it('「新任务」在确认中断与草稿后显式跳回 /agent', () => {
    const body = fnBody('async function onNewSession(', '/** 列表分页');
    expect(body).toContain("await interruptGuard.proceed('new')");
    expect(body).toContain("folderWorkspace.confirmDraftChange('new')");
    expect(body).toContain('await ensureChatView(true)');
  });

  it('左侧列表点击打开会话带 navigate=true；恢复正常路径按选项决定是否跳转', () => {
    const list = fnBody('function openFromList', '/** 打开会话');
    expect(list).toContain('openConversation(c, { navigate: true })');
    const body = fnBody('async function openConversation', '/** 批A：检测到自动压缩');
    expect(body).toContain('await ensureChatView(!!opts.navigate)');
  });

  it('静默自动恢复仍受 !subView.value 守卫，不自动弹回 /agent', () => {
    const body = fnBody('async function doLoadConversations', 'const loadingMore');
    expect(body).toContain('if (!subView.value && state.turns.length === 0 && !state.sending)');
  });

  it('restoreSession 在子页只恢复数据，不 router.push 弹回', () => {
    const body = fnBody('async function restoreSession', 'defineExpose({');
    expect(body).not.toContain("router.push('/agent')");
    expect(body).not.toContain('router.replace');
  });

  it('工作台整体只在明确的进入工作台动作里跳 /agent，子页恢复链路不跳', () => {
    const body = fnBody('async function handleScopeChange()', 'onMounted(async () =>');
    expect(body).not.toContain("router.push('/agent')");
  });
});
