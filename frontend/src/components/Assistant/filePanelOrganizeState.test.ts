import { describe, expect, it } from 'vitest';
import { createFilePanelState, sandboxBadgeModel, sandboxLineModel } from './filePanel';
import type { WorkspaceFileVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * 文件面板 ↔ 对话卡片契约（契约 §1.1，沙箱板 Q1-1 / Q5-3）：
 * blockedPaths 改写/删除置灰原因、reviewTick/openReview 审查直达、Q5 文件栏小字状态映射。
 */
function file(path: string): WorkspaceFileVo {
  return { path, name: path.split('/').pop() ?? path, ext: 'md', bytes: 10, lines: 1, version: 1, modifiedAt: 1 };
}

function harness() {
  const p = createFilePanelState({ list: async () => [file('a.md')] });
  p.setThread('t1');
  return p;
}

describe('blockedPaths：被整理过的原路径 → 人话原因', () => {
  it('初始为空；改名/移动/删除写入与契约逐字一致的原因', () => {
    const p = harness();
    expect(p.state.blockedPaths).toEqual({});

    p.markFileRelocated('notes/a.md', 'notes/b.md', 'rename');
    expect(p.state.blockedPaths['notes/a.md']).toBe('已改名为 notes/b.md，无法回滚');

    p.markFileRelocated('notes/a.md', '归档/a.md', 'move');
    expect(p.state.blockedPaths['notes/a.md']).toBe('已移动到 归档/a.md，无法回滚');

    p.markFileDeleted('notes/a.md');
    expect(p.state.blockedPaths['notes/a.md']).toBe('已删除（回收站），无法回滚');

    expect(p.state.blockedPaths).toEqual({ 'notes/a.md': '已删除（回收站），无法回滚' });
  });

  it('多个路径各自记录；空路径忽略', () => {
    const p = harness();
    p.markFileRelocated('a.md', 'b.md', 'rename');
    p.markFileDeleted('c.md');
    p.markFileDeleted('');
    p.markFileRelocated('', 'x.md', 'move');
    expect(p.state.blockedPaths).toEqual({
      'a.md': '已改名为 b.md，无法回滚',
      'c.md': '已删除（回收站），无法回滚'
    });
  });

  it('清空 / 切会话会清空 blockedPaths；同一个会话重复设置不清空', () => {
    const p = harness();
    p.markFileDeleted('a.md');
    p.setThread('t1');
    expect(p.state.blockedPaths).toEqual({ 'a.md': '已删除（回收站），无法回滚' });

    p.setThread('t2');
    expect(p.state.blockedPaths).toEqual({});

    p.markFileRelocated('x.md', 'y.md', 'rename');
    p.clear();
    expect(p.state.blockedPaths).toEqual({});
  });
});

describe('reviewTick / openReview：TurnBlock 审查直达', () => {
  it('初始 reviewTick=0；openReview 置 open=true、mode=list（原为 null 时）并递增 reviewTick', () => {
    const p = harness();
    expect(p.state.reviewTick).toBe(0);
    expect(p.state.open).toBe(false);
    expect(p.state.mode).toBeNull();

    p.openReview();
    expect(p.state.open).toBe(true);
    expect(p.state.mode).toBe('list');
    expect(p.state.reviewTick).toBe(1);

    p.openReview();
    expect(p.state.reviewTick).toBe(2);
  });

  it('当前正预览文件时 openReview 不破坏现有预览（mode/path/version 原样）', () => {
    const p = harness();
    p.openSaved({ path: 'a.md', version: 2 });
    const openCount = p.state.openCount;

    p.openReview();

    expect(p.state.open).toBe(true);
    expect(p.state.mode).toBe('saved');
    expect(p.state.path).toBe('a.md');
    expect(p.state.version).toBe(2);
    expect(p.state.openCount).toBe(openCount);
    expect(p.state.reviewTick).toBe(1);
  });

  it('清空/切会话不把 reviewTick 归零（单调递增，便于组件识别新一次请求）', () => {
    const p = harness();
    p.openReview();
    p.clear();
    expect(p.state.reviewTick).toBe(1);
    p.setThread('t2');
    expect(p.state.reviewTick).toBe(1);
    p.openReview();
    expect(p.state.reviewTick).toBe(2);
  });
});

describe('Q5 文件栏小字状态映射（同源：state + canRunScripts + title/message）', () => {
  const base = {
    reasonCategory: 'NONE' as const,
    title: '运行环境可用',
    message: '现在可以运行脚本'
  };

  it('state=READY 且 canRunScripts=true → 现在可以运行脚本（title 属性放完整 message）', () => {
    expect(sandboxLineModel({ ...base, state: 'READY', canRunScripts: true })).toEqual({
      tone: 'ok',
      text: '现在可以运行脚本',
      title: '现在可以运行脚本'
    });
  });

  it('NOT_READY / ABNORMAL → 现在不能运行脚本：title；悬停 title 属性放 message 完整说明', () => {
    const off = sandboxLineModel({
      state: 'NOT_READY',
      canRunScripts: false,
      reasonCategory: 'DISABLED',
      title: '运行环境未开启',
      message: '这项需要运行环境；管理员开启后可以运行脚本'
    });
    expect(off).toEqual({
      tone: 'off',
      text: '现在不能运行脚本：运行环境未开启',
      title: '这项需要运行环境；管理员开启后可以运行脚本'
    });

    const abnormal = sandboxLineModel({
      state: 'ABNORMAL',
      canRunScripts: false,
      reasonCategory: 'CHECK_FAILED',
      title: '运行环境开了但当前不可用',
      message: '管理员已开启，但当前检测未通过'
    });
    expect(abnormal?.tone).toBe('off');
    expect(abnormal?.text).toBe('现在不能运行脚本：运行环境开了但当前不可用');
  });

  it('READY 但 canRunScripts=false 仍按不能运行（不单看 state 编状态）', () => {
    const off = sandboxLineModel({ ...base, state: 'READY', canRunScripts: false });
    expect(off?.tone).toBe('off');
    expect(off?.text).toBe('现在不能运行脚本：运行环境可用');
  });

  it('空返回值 / 未知状态 → null（界面不显示该行，绝不编状态）', () => {
    expect(sandboxLineModel(null)).toBeNull();
    expect(sandboxLineModel(undefined)).toBeNull();
    expect(sandboxLineModel({ ...base, state: 'WHATEVER' as any, canRunScripts: true })).toBeNull();
  });

  it('title 缺失时仍给「现在不能运行脚本」，title 属性回落 message', () => {
    const off = sandboxLineModel({
      state: 'NOT_READY',
      canRunScripts: false,
      reasonCategory: 'NOT_CONFIGURED',
      title: '',
      message: '管理员还没有配置运行环境'
    });
    expect(off).toEqual({ tone: 'off', text: '现在不能运行脚本', title: '管理员还没有配置运行环境' });
  });
});

describe('Q1 页签栏紧凑状态标签（2026-12-28 拍板 Q1 案 1，复用 sandboxLineModel 的 tone 判定）', () => {
  const base = { reasonCategory: 'NONE' as const, title: '运行环境可用', message: '现在可以运行脚本' };

  it('READY 且 canRunScripts=true → 沙箱可用，不显示去设置，title 用后端 message', () => {
    expect(sandboxBadgeModel({ ...base, state: 'READY', canRunScripts: true })).toEqual({
      tone: 'ok',
      text: '沙箱可用',
      title: '现在可以运行脚本',
      showSettings: false
    });
  });

  it('NOT_READY / ABNORMAL → 沙箱不可用，提供去设置，title 用后端 message', () => {
    const off = sandboxBadgeModel({
      state: 'NOT_READY',
      canRunScripts: false,
      reasonCategory: 'DISABLED',
      title: '运行环境未开启',
      message: '这项需要运行环境；管理员开启后可以运行脚本'
    });
    expect(off).toEqual({
      tone: 'off',
      text: '沙箱不可用',
      title: '这项需要运行环境；管理员开启后可以运行脚本',
      showSettings: true
    });
    expect(sandboxBadgeModel({ ...base, state: 'ABNORMAL', canRunScripts: false })?.showSettings).toBe(true);
  });

  it('空值 / 未知状态 → null（不渲染标签，不闪假状态）', () => {
    expect(sandboxBadgeModel(null)).toBeNull();
    expect(sandboxBadgeModel(undefined)).toBeNull();
    expect(sandboxBadgeModel({ ...base, state: 'WHATEVER' as any, canRunScripts: true })).toBeNull();
  });

  it('后端 title / message 都为空时 title 回落状态说明', () => {
    const off = sandboxBadgeModel({
      state: 'NOT_READY',
      canRunScripts: false,
      reasonCategory: 'NOT_CONFIGURED',
      title: '',
      message: ''
    });
    expect(off?.title).toBe('现在不能运行脚本');
  });
});
