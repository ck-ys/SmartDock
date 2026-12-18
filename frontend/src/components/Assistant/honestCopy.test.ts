import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildDockState } from './workspaceDock';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');

/** B4 诚实文案守卫：字符串里不再宣称「编辑原消息 / 服务端真编辑」，重试统一叫「再问一次」 */
describe('B4 诚实编辑 / 再问文案', () => {
  it('MsgFlow：用户气泡与选区条只写「复制到输入框」，旧「填入输入框编辑/编辑问题」不再出现', () => {
    const src = read('MsgFlow.vue');
    expect(src).not.toContain('填入输入框编辑');
    expect(src).not.toContain('把选中文字填入输入框');
    expect(src).not.toContain('aria-label="编辑问题"');
    expect(src).not.toContain('填入输入框');
    expect(src).toContain('title="复制到输入框"');
    expect(src).toContain('aria-label="复制到输入框"');
    expect(src).toContain('把选中文字复制到输入框');
    expect(src).toContain('copyQuestionToDraft');
  });

  it('TurnBlock：三个恢复按钮统一「再问一次」+ title/aria-label 说明按原问题重新生成', () => {
    const src = read('TurnBlock.vue');
    expect(src).not.toContain('>重新问一次<');
    expect(src).not.toContain('↻ 重新问一次');
    expect(src).not.toContain('↻ 重试');
    expect(src).not.toContain('title="重试：按原问题重新生成这轮回答"');
    expect(src).not.toContain('aria-label="重试"');
    expect(src.match(/再问一次/g)?.length ?? 0).toBeGreaterThanOrEqual(4);
    expect(src.match(/aria-label="再问一次"/g)?.length ?? 0).toBeGreaterThanOrEqual(4);
    expect(src).toContain('title="按原问题重新生成这轮回答"');
    // stopped 便条既有语义保留
    expect(src).toContain('已请求停止——正在跑的脚本可能继续跑完、结果稍后回');
    expect(src).toContain('继续说完');
  });

  it('workspaceDock：横幅动作标签统一「再问一次」，不出现旧标签', () => {
    const src = read('workspaceDock.ts');
    expect(src).not.toContain("label: '重试'");
    expect(src).not.toContain("label: '重新问一次'");
    expect(src).not.toContain("'重新问一次'");
    const copy = {
      quota: { text: '额度用完了', action: 'quota' as const },
      empty: { text: '空回答', action: 'retry' as const }
    };
    expect(buildDockState({ id: 'e1', question: 'q', phase: 'done', issueCode: 'quota', toolCalls: 0 }, copy)?.actions[0]?.label).toBe('再问一次');
    expect(buildDockState({ id: 'e2', question: 'q', phase: 'error', errorMsg: '失败' }, copy)?.actions[0]?.label).toBe('再问一次');
    expect(
      buildDockState({ id: 'e3', question: 'q', phase: 'error', rateLimited: true, retryAfterAt: 1 }, copy)?.actions[0]?.label
    ).toBe('再问一次');
  });
});

describe('沙箱 / HITL / 市场声明式边界文案', () => {
  it('两个宿主的 HITL 提示不再绝对化：默认先问档弹卡，其它档按运行模式档位放行', () => {
    for (const file of ['AssistantWorkspace.vue', 'AssistantDrawer.vue']) {
      const src = read(file);
      expect(src, file).toContain('默认「先问」档弹确认卡，其它档按运行模式档位放行');
      expect(src, file).not.toContain('涉及催办等会动真实数据的操作先弹确认卡');
      expect(src, file).not.toContain('催办等写操作先弹确认卡');
      expect(src, file).not.toContain('动真数据先确认');
    }
  });

  it('扩展市场页与详情抽屉写明只提供声明式资产，不提供可执行 / UI 代码插件运行时', () => {
    const root = path.resolve(HERE, '../../views/smartdock/agent/market');
    for (const file of ['index.vue', 'MarketDetailDrawer.vue']) {
      const src = fs.readFileSync(path.join(root, file), 'utf8');
      expect(src, file).toContain('声明式资产');
      expect(src, file).toContain('不提供可执行或 UI 代码插件运行时');
    }
  });
});
