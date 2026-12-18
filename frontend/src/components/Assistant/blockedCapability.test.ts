import { describe, expect, it } from 'vitest';
import {
  BLOCKED_CAPABILITY_TOOL,
  blockedCardOfStep,
  blockedNeedOfStep,
  canSubmitNeed,
  needButtonText,
  nextNeedState,
  parseBlockedCapabilityResult
} from './blockedCapability';

/**
 * 被挡说明卡（沙箱拍板 Q2 案 2 / 契约 §1-C）纯函数测试：
 * 解析工具返回 JSON（A/B/C）、缺字段/坏 JSON 回退 null、从工具参数取 need、
 * 按钮提交状态机（防重复点击 / 成功「已登记」/ 失败「重试」）。
 */
const A_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: true,
  state: 'A',
  title: '这项需要运行环境',
  reason: '原因：运行环境还没开启（管理员还没打开运行环境）',
  outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
  buttonLabel: '我需要这个能力',
  message: '已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。'
});

const B_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: true,
  state: 'B',
  title: '这项需要运行环境',
  reason: '原因：管理员已开启，但当前检测未通过（不可用）',
  outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
  buttonLabel: '我需要这个能力',
  message: '已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。'
});

const C_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: false,
  state: 'C',
  title: '运行环境当前可用',
  reason: '',
  outlets: [],
  buttonLabel: '',
  message: '现在可以运行脚本，无需登记，直接使用运行脚本工具即可。'
});

function parseJson(text: string): Record<string, unknown> {
  return JSON.parse(text) as Record<string, unknown>;
}

describe('parseBlockedCapabilityResult：契约 JSON 解析', () => {
  it('A 状态（没开）：返回 blocked 卡数据，三条出路原样保留', () => {
    const parsed = parseBlockedCapabilityResult(A_JSON);
    expect(parsed).toEqual({
      kind: 'blocked',
      card: {
        state: 'A',
        title: '这项需要运行环境',
        reason: '原因：运行环境还没开启（管理员还没打开运行环境）',
        outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
        buttonLabel: '我需要这个能力'
      }
    });
  });

  it('B 状态（开了但不可用）：原因照后端原文，不自己改写', () => {
    const parsed = parseBlockedCapabilityResult(B_JSON);
    expect(parsed?.kind).toBe('blocked');
    if (parsed?.kind !== 'blocked') return;
    expect(parsed.card.state).toBe('B');
    expect(parsed.card.reason).toBe('原因：管理员已开启，但当前检测未通过（不可用）');
  });

  it('C 状态（开且可用）：识别为 available，调用方回退普通工具步骤', () => {
    expect(parseBlockedCapabilityResult(C_JSON)).toEqual({ kind: 'available' });
  });

  it('后端双层编码 JSON（parse 一次得字符串）仍能解析', () => {
    const parsed = parseBlockedCapabilityResult(JSON.stringify(A_JSON));
    expect(parsed?.kind).toBe('blocked');
  });

  it('坏 JSON / 空串 / 数组 / null 不崩，返回 null', () => {
    expect(parseBlockedCapabilityResult('')).toBeNull();
    expect(parseBlockedCapabilityResult('not json')).toBeNull();
    expect(parseBlockedCapabilityResult('[1,2,3]')).toBeNull();
    expect(parseBlockedCapabilityResult('null')).toBeNull();
  });

  it('字段缺失或类型不对一律回退 null（不渲染半张卡）', () => {
    const base = parseJson(A_JSON);
    const badCases: Array<Record<string, unknown>> = [
      { ...base, title: '' },
      { ...base, reason: '' },
      { ...base, buttonLabel: '' },
      { ...base, outlets: [] },
      { ...base, outlets: ['ok', 3] },
      { ...base, tool: 'other_tool' },
      { ...base, ok: false },
      { ...base, recorded: false },
      { ...base, state: 'D' },
      { ...base, state: 'C' }
    ];
    for (const c of badCases) {
      expect(parseBlockedCapabilityResult(JSON.stringify(c))).toBeNull();
    }
    const { title: _title, ...noTitle } = base;
    expect(parseBlockedCapabilityResult(JSON.stringify(noTitle))).toBeNull();
    const { outlets: _outlets, ...noOutlets } = base;
    expect(parseBlockedCapabilityResult(JSON.stringify(noOutlets))).toBeNull();
  });

  it('C 状态缺 ok/tool 或 recorded 不是 false 时不算 available', () => {
    const c = parseJson(C_JSON);
    expect(parseBlockedCapabilityResult(JSON.stringify({ ...c, ok: false }))).toBeNull();
    expect(parseBlockedCapabilityResult(JSON.stringify({ ...c, recorded: true }))).toBeNull();
    expect(parseBlockedCapabilityResult(JSON.stringify({ ...c, tool: 'x' }))).toBeNull();
  });
});

describe('blockedCardOfStep / blockedNeedOfStep：按步骤识别', () => {
  it('只认 report_blocked_capability 工具名 + 合法 A/B 结果', () => {
    expect(BLOCKED_CAPABILITY_TOOL).toBe('report_blocked_capability');
    expect(blockedCardOfStep({ name: 'report_blocked_capability', resultFull: A_JSON })?.state).toBe('A');
    expect(blockedCardOfStep({ name: 'report_blocked_capability', resultFull: B_JSON })?.state).toBe('B');
    expect(blockedCardOfStep({ name: 'other_tool', resultFull: A_JSON })).toBeNull();
    expect(blockedCardOfStep({ name: 'report_blocked_capability', resultFull: C_JSON })).toBeNull();
    expect(blockedCardOfStep({ name: 'report_blocked_capability', resultFull: '{}' })).toBeNull();
    expect(blockedCardOfStep(null)).toBeNull();
  });

  it('need 取工具参数 need；缺失 / 非 JSON / 非字符串回空串', () => {
    expect(blockedNeedOfStep({ argsText: JSON.stringify({ need: '按公式重算销售表' }) })).toBe('按公式重算销售表');
    expect(blockedNeedOfStep({ argsText: '{"need":""}' })).toBe('');
    expect(blockedNeedOfStep({ argsText: '{"other":1}' })).toBe('');
    expect(blockedNeedOfStep({ argsText: '{bad' })).toBe('');
    expect(blockedNeedOfStep({ argsText: '' })).toBe('');
    expect(blockedNeedOfStep(null)).toBe('');
  });
});

describe('按钮提交状态机（防重复点击 / 内联状态）', () => {
  it('idle → click → sending；sending 期间再点无效；ok → done；done 后不再提交', () => {
    expect(canSubmitNeed('idle')).toBe(true);
    expect(nextNeedState('idle', 'click')).toBe('sending');
    expect(canSubmitNeed('sending')).toBe(false);
    expect(nextNeedState('sending', 'click')).toBe('sending');
    expect(nextNeedState('sending', 'ok')).toBe('done');
    expect(canSubmitNeed('done')).toBe(false);
    expect(nextNeedState('done', 'click')).toBe('done');
    expect(nextNeedState('done', 'fail')).toBe('done');
  });

  it('失败进入 error 可重试；非 sending 收到 ok/fail 不改状态', () => {
    expect(nextNeedState('sending', 'fail')).toBe('error');
    expect(canSubmitNeed('error')).toBe(true);
    expect(nextNeedState('error', 'click')).toBe('sending');
    expect(nextNeedState('idle', 'ok')).toBe('idle');
    expect(nextNeedState('idle', 'fail')).toBe('idle');
  });

  it('按钮文字：默认用后端 buttonLabel；成功「已登记」；失败「重试」', () => {
    expect(needButtonText('idle', '我需要这个能力')).toBe('我需要这个能力');
    expect(needButtonText('sending', '我需要这个能力')).toBe('我需要这个能力');
    expect(needButtonText('done', '我需要这个能力')).toBe('已登记');
    expect(needButtonText('error', '我需要这个能力')).toBe('重试');
  });
});
