import { describe, expect, it } from 'vitest';
import {
  DEFAULT_SHARE_EXPIRY_DAYS,
  DEFAULT_SHARE_PERMISSION,
  SHARE_EXPIRY_OPTIONS,
  SHARE_PERMISSIONS,
  buildShareCreatePayload,
  buildShareTurnsFromServer,
  canCreateShare,
  canRestoreShare,
  defaultShareSelection,
  publicShareCanImport,
  resolveShareLink,
  shareActionAvailability,
  sharePermissionLabel,
  shareScopeLabel,
  shareStatusLabel,
  type ShareTurnOption
} from './shareState';

const SERVER_TURNS = [
  { index: 0, messageId: 11, prompt: '第一问', summary: '第一答', completed: true },
  { index: 1, messageId: 13, prompt: '第二问', summary: '第二答还在写', completed: false },
  { index: 2, messageId: 14, prompt: '第三问', summary: '第三答', completed: true }
];
const UI_TURNS = [
  { id: 't1', msgId: 11, question: '第一问' },
  { id: 't2', msgId: 13, question: '第二问' },
  { id: 't3', msgId: 14, question: '第三问' }
];

describe('Q8 会话分享：权限 / 有效期选项', () => {
  it('访问权限三档且默认「凭链接导入并继续」；有效期含 1/7/30/90 天与永久，默认 7 天', () => {
    expect(SHARE_PERMISSIONS.map((p) => p.label)).toEqual(['仅自己', '凭链接查看', '凭链接导入并继续']);
    expect(SHARE_PERMISSIONS.map((p) => p.value)).toEqual(['private', 'view', 'import']);
    expect(DEFAULT_SHARE_PERMISSION).toBe('import');
    expect(SHARE_EXPIRY_OPTIONS.map((e) => e.value)).toEqual([1, 7, 30, 90, null]);
    expect(SHARE_EXPIRY_OPTIONS.map((e) => e.label)).toEqual(['1 天', '7 天', '30 天', '90 天', '永久']);
    expect(DEFAULT_SHARE_EXPIRY_DAYS).toBe(7);
  });
});

describe('Q8 会话分享：回合列表与选择摘要', () => {
  it('回合序号 / 可勾选 / 摘要都取服务端权威列表，界面回合只用来对出定位用 turnId', () => {
    const turns = buildShareTurnsFromServer(SERVER_TURNS, UI_TURNS);
    expect(turns.map((t) => t.index)).toEqual([0, 1, 2]);
    expect(turns.map((t) => t.turnId)).toEqual(['t1', 't2', 't3']);
    expect(turns.map((t) => t.completed)).toEqual([true, false, true]);
    expect(turns.map((t) => t.summary)).toEqual(['第一答', '第二答还在写', '第三答']);
    expect(defaultShareSelection(turns)).toEqual([0, 2]);
  });

  it('界面夹着 HITL 合成轮 / 发送失败轮 / 只加载了后段历史：服务端序号照旧，turnId 按 msgId 对回', () => {
    // 界面：t0(第 0 轮) + h1(合成轮，无 msgId) + t1(第 1 轮) + f1(失败发送轮，服务端没有) + t2(第 2 轮)
    const ui = [
      { id: 't0', msgId: 10, question: '第 0 轮' },
      { id: 'h1', msgId: null, question: '' },
      { id: 't1', msgId: 12, question: '第 1 轮' },
      { id: 'f1', msgId: null, question: '发失败了' },
      { id: 't2', msgId: 15, question: '第 2 轮' }
    ];
    const server = [
      { index: 0, messageId: 10, prompt: '第 0 轮', summary: '答 0', completed: true },
      { index: 1, messageId: 12, prompt: '第 1 轮', summary: '答 1', completed: true },
      { index: 2, messageId: 15, prompt: '第 2 轮', summary: '答 2', completed: true }
    ];
    const turns = buildShareTurnsFromServer(server, ui);
    expect(turns.map((t) => t.index)).toEqual([0, 1, 2]);
    expect(turns.map((t) => t.turnId)).toEqual(['t0', 't1', 't2']);
    // 部分选择第 1、2 轮：turnIndexes 必须是服务端序号 [1,2]，不是界面下标 [2,4]
    const payload = buildShareCreatePayload({
      conversationId: 9,
      permission: 'import',
      expiresInDays: 7,
      selectedTurnIndexes: [turns[1].index, turns[2].index],
      allCompletedIndexes: [0, 1, 2],
      confirmed: true
    });
    expect(payload?.turnIndexes).toEqual([1, 2]);
  });

  it('界面历史被截断只剩最近几轮：服务端 index 保留原值，turnId 对不上的为空串', () => {
    const server = [
      { index: 95, messageId: 901, prompt: '很早就问的', summary: '早答', completed: true },
      { index: 96, messageId: 905, prompt: '最近问的', summary: '近答', completed: true }
    ];
    const ui = [{ id: 'u-last', msgId: 905, question: '最近问的' }];
    const turns = buildShareTurnsFromServer(server, ui);
    expect(turns.map((t) => t.index)).toEqual([95, 96]);
    expect(turns.map((t) => t.turnId)).toEqual(['', 'u-last']);
  });

  it('msgId 缺失时按提问原文兜底对 turnId；摘要原样透传不二次截断', () => {
    const longSummary = '答'.repeat(120) + '…';
    const server = [
      { index: 0, messageId: null, prompt: '同一句', summary: longSummary, completed: true },
      { index: 1, messageId: '', prompt: '对不上', summary: '', completed: false }
    ];
    const ui = [
      { id: 'a', msgId: null, question: '同一句' },
      { id: 'b', msgId: null, question: '另一句' }
    ];
    const turns = buildShareTurnsFromServer(server, ui);
    expect(turns[0].turnId).toBe('a');
    expect(turns[0].summary).toBe(longSummary);
    expect(turns[1].turnId).toBe('');
  });

  it('空服务端列表 / 空界面列表都不炸', () => {
    expect(buildShareTurnsFromServer([], UI_TURNS)).toEqual([]);
    expect(buildShareTurnsFromServer(SERVER_TURNS, [])[0].turnId).toBe('');
  });

  it('全部已完成内容被选中显示「全部已完成内容 · N 轮」，部分选中显示「已选 N 轮」', () => {
    expect(shareScopeLabel(2, 2)).toBe('全部已完成内容 · 2 轮');
    expect(shareScopeLabel(1, 2)).toBe('已选 1 轮');
    expect(shareScopeLabel(0, 2)).toBe('已选 0 轮');
  });
});

describe('Q8 会话分享：生成门禁', () => {
  it('未勾选「确认无敏感信息」不能生成', () => {
    expect(canCreateShare({ confirmed: false, selectedCount: 2 })).toBe(false);
    expect(canCreateShare({ confirmed: true, selectedCount: 2 })).toBe(true);
  });

  it('没有选中任何轮次 / 正在提交 也不能生成', () => {
    expect(canCreateShare({ confirmed: true, selectedCount: 0 })).toBe(false);
    expect(canCreateShare({ confirmed: true, selectedCount: 2, submitting: true })).toBe(false);
  });

  it('全选时省略 turnIndexes（契约：空 = 全部已完成）；只选部分时发送按下标排序的数组', () => {
    const all = buildShareCreatePayload({
      conversationId: 99,
      title: ' 催办提醒草稿 ',
      permission: 'import',
      expiresInDays: 7,
      selectedTurnIndexes: [2, 0],
      allCompletedIndexes: [0, 2],
      confirmed: true
    });
    expect(all).toEqual({
      conversationId: 99,
      title: '催办提醒草稿',
      permission: 'import',
      expiresInDays: 7,
      confirmedNoSensitive: true
    });

    const part = buildShareCreatePayload({
      conversationId: '99',
      title: '标题',
      permission: 'view',
      expiresInDays: null,
      selectedTurnIndexes: [2],
      allCompletedIndexes: [0, 2],
      confirmed: true
    });
    expect(part).toEqual({
      conversationId: '99',
      title: '标题',
      permission: 'view',
      turnIndexes: [2],
      confirmedNoSensitive: true
    });
    expect(part && 'expiresInDays' in part).toBe(false);
  });

  it('未确认 / 未选内容时 payload 为 null（不发请求）', () => {
    expect(
      buildShareCreatePayload({
        conversationId: 1,
        permission: 'import',
        expiresInDays: 7,
        selectedTurnIndexes: [0],
        allCompletedIndexes: [0],
        confirmed: false
      })
    ).toBeNull();
    expect(
      buildShareCreatePayload({
        conversationId: 1,
        permission: 'import',
        expiresInDays: 7,
        selectedTurnIndexes: [],
        allCompletedIndexes: [0],
        confirmed: true
      })
    ).toBeNull();
  });

  it('标题留空时不发 title 字段', () => {
    const payload = buildShareCreatePayload({
      conversationId: 5,
      title: '   ',
      permission: 'import',
      expiresInDays: 7,
      selectedTurnIndexes: [0],
      allCompletedIndexes: [0],
      confirmed: true
    });
    expect(payload).not.toBeNull();
    expect(payload && 'title' in payload).toBe(false);
  });
});

describe('Q8 会话分享：管理状态与公开页权限', () => {
  it('状态优先判定：已撤销 > 已过期 > 有效', () => {
    expect(shareStatusLabel({ revoked: true, expired: true })).toBe('已撤销');
    expect(shareStatusLabel({ revoked: false, expired: true })).toBe('已过期');
    expect(shareStatusLabel({ revoked: false, expired: false })).toBe('有效');
    expect(shareStatusLabel({})).toBe('有效');
  });

  it('操作可用性：有效可停止/删除，已撤销且未过期可恢复，过期不可恢复', () => {
    expect(shareActionAvailability({ revoked: false, expired: false })).toEqual({
      canRevoke: true,
      canRestore: false,
      canDelete: true
    });
    expect(shareActionAvailability({ revoked: true, expired: false })).toEqual({
      canRevoke: false,
      canRestore: true,
      canDelete: true
    });
    expect(shareActionAvailability({ revoked: true, expired: true }).canRestore).toBe(false);
    expect(shareActionAvailability({ revoked: false, expired: true })).toEqual({
      canRevoke: false,
      canRestore: false,
      canDelete: true
    });
    expect(canRestoreShare({ revoked: true, expired: false })).toBe(true);
    expect(canRestoreShare({ revoked: true, expired: true })).toBe(false);
  });

  it('权限为 view 的公开页不显示导入按钮；只有 import 可导入', () => {
    expect(publicShareCanImport('view')).toBe(false);
    expect(publicShareCanImport('private')).toBe(false);
    expect(publicShareCanImport(undefined)).toBe(false);
    expect(publicShareCanImport('import')).toBe(true);
  });

  it('权限中文名映射；未知值按仅查看兜底', () => {
    expect(sharePermissionLabel('private')).toBe('仅自己');
    expect(sharePermissionLabel('view')).toBe('凭链接查看');
    expect(sharePermissionLabel('import')).toBe('凭链接导入并继续');
    expect(sharePermissionLabel('other')).toBe('凭链接查看');
  });
});

describe('Q8 会话分享：回合选择纯操作', () => {
  const turn = (index: number, completed = true): ShareTurnOption => ({
    index,
    turnId: 't' + index,
    prompt: '问' + index,
    summary: '答' + index,
    completed
  });

  it('全选 / 取消全选 / 半选补齐只作用于可选（已完成）回合', () => {
    const list = [turn(0), turn(1, false), turn(2)];
    expect(defaultShareSelection(list)).toEqual([0, 2]);
  });
});

describe('Q8 会话分享：链接用哪个地址', () => {
  it('后端给的地址与当前站点同源就用它；不同源（代理 / 内网地址）按本站拼 /s/令牌', () => {
    expect(resolveShareLink('https://dock.example.com/s/abc123', 'abc123', 'https://dock.example.com')).toBe(
      'https://dock.example.com/s/abc123'
    );
    expect(resolveShareLink('https://dock.example.com/s/abc123', 'abc123', 'https://dock.example.com/')).toBe(
      'https://dock.example.com/s/abc123'
    );
    expect(resolveShareLink('https://other.example.invalid:8090/s/abc123', 'abc123', 'https://dock.example.com')).toBe(
      'https://dock.example.com/s/abc123'
    );
  });

  it('后端没给地址、或给了非法地址：都按本站拼；令牌做地址编码', () => {
    expect(resolveShareLink('', 'a/b', 'https://dock.example.com')).toBe('https://dock.example.com/s/a%2Fb');
    expect(resolveShareLink('不是地址', 'abc', 'https://dock.example.com')).toBe('https://dock.example.com/s/abc');
    expect(resolveShareLink(undefined, 'abc', 'https://dock.example.com')).toBe('https://dock.example.com/s/abc');
  });
});
