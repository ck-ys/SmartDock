/**
 * Q4 回归守卫：/agent 子页（自动化/能力中心等）点开会话/恢复会话/新建会话只恢复会话数据，
 * 不得 router.push('/agent') 把用户弹回工作台首页。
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

describe('AssistantWorkspace 子页不弹回 /agent（Q4）', () => {
  it('onNewSession 不再因 subView 跳回 /agent', () => {
    // 项目工作区 F6：onNewSession 增加可选 payload 参数（{ folderId }），起点标记改为带括号前缀
    const body = fnBody('async function onNewSession(', '/** 列表分页');
    expect(body).not.toContain("router.push('/agent')");
  });

  it('openConversation 不再因 subView 跳回 /agent（临时行/在飞/正常路径均不跳）', () => {
    const body = fnBody('async function openConversation', '/** 批A：检测到自动压缩');
    expect(body).not.toContain("router.push('/agent')");
    expect(body).not.toContain('subView.value) router.push');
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
