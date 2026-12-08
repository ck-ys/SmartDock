import { describe, expect, it } from 'vitest';
import {
  buildFileTree,
  defaultExpanded,
  displayWidth,
  resetSessionOpened,
  sessionOpenedAtOf,
  shouldClip,
  TREE_CLIP_BUDGET,
  type FileTreeDir
} from './fileTree';

/**
 * 文件栏树形（运行环境与文档工具链板 R6-1，2026-12-08）：
 * 扁平 paths + 目录清单 → 树；顶层目录默认展开、二级收起；「刚由助手新建」只认
 * createdByAssistant 且建立时间晚于本会话首次打开；空目录也显示（标「空」）；
 * 中文名与长名在 300px 容器里走截断（省略号 + title 全名，不溢出）。
 */
function dir(partial: Partial<FileTreeDir> & { path: string }): FileTreeDir {
  return {
    files: 0,
    dirs: 0,
    createdByAssistant: false,
    createdAt: String(1700000000000),
    ...partial
  };
}

describe('文件栏树形（fileTree）', () => {
  const FILES = ['季度总结.md', 'scripts/run.py', 'scripts/sub/next.py'];

  it('扁平 paths + 目录清单 → 树（目录在前，子项归位）', () => {
    const tree = buildFileTree(
      FILES.map((path) => ({ path })),
      [
        dir({ path: 'scripts', files: 2, dirs: 1, createdByAssistant: true }),
        dir({ path: 'scripts/sub', files: 1 })
      ],
      0
    );
    expect(tree.map((n) => `${n.kind}:${n.label}`)).toEqual(['dir:scripts', 'file:季度总结.md']);
    const scripts = tree[0];
    expect(scripts.depth).toBe(0);
    expect(scripts.children.map((c) => `${c.kind}:${c.label}`)).toEqual(['dir:sub', 'file:run.py']);
    const sub = scripts.children[0];
    expect(sub.depth).toBe(1);
    expect(sub.children.map((c) => c.label)).toEqual(['next.py']);
  });

  it('默认展开一级：顶层目录在展开集里，二级不在', () => {
    const tree = buildFileTree(
      FILES.map((path) => ({ path })),
      [
        dir({ path: 'scripts', createdByAssistant: true }),
        dir({ path: 'scripts/sub' }),
        dir({ path: 'docs' })
      ],
      0
    );
    const expanded = defaultExpanded(tree);
    expect(expanded.has('scripts')).toBe(true);
    expect(expanded.has('docs')).toBe(true);
    expect(expanded.has('scripts/sub')).toBe(false);
  });

  it('「刚由助手新建」只认 createdByAssistant 且晚于本会话首次打开', () => {
    const openedAt = 1700000000000;
    const tree = buildFileTree(
      [{ path: 'scripts/a.py' }, { path: 'userdir/x.md' }],
      [
        dir({ path: 'scripts', createdByAssistant: true, createdAt: String(openedAt + 100) }),
        dir({ path: 'userdir', createdByAssistant: false, createdAt: String(openedAt + 100) }),
        dir({ path: '旧目录', createdByAssistant: true, createdAt: String(openedAt - 100) })
      ],
      openedAt
    );
    const byLabel = new Map(tree.map((n) => [n.label, n]));
    expect(byLabel.get('scripts')?.justCreated).toBe(true);
    expect(byLabel.get('userdir')?.justCreated).toBe(false, '用户建的不出徽章');
    expect(byLabel.get('旧目录')?.createdByAssistant).toBe(true);
    expect(byLabel.get('旧目录')?.justCreated).toBe(false, '早于本会话首次打开的不出徽章（不是永远标）');
  });

  it('空目录也显示，标 empty', () => {
    const tree = buildFileTree([{ path: 'a.md' }], [dir({ path: '空文件夹' })], 0);
    const emptyDir = tree.find((n) => n.kind === 'dir');
    expect(emptyDir?.empty).toBe(true);
    expect(emptyDir?.children.length).toBe(0);
  });

  it('会话打开时刻按会话记：文件栏关掉再开不重置，重新打开会话才重置', async () => {
    const thread = 'th-' + Math.random().toString(36).slice(2);
    const first = sessionOpenedAtOf(thread);
    // 文件栏组件重建后再取：还是同一次打开的时刻（否则「关着文件栏让助手建目录」永远看不到徽章）
    expect(sessionOpenedAtOf(thread)).toBe(first);
    await new Promise((r) => setTimeout(r, 5));
    // 重新打开会话：算新的一次
    resetSessionOpened(thread);
    const second = sessionOpenedAtOf(thread);
    expect(second).toBeGreaterThan(first);
    // 另一个会话互不影响
    const other = 'th-' + Math.random().toString(36).slice(2);
    expect(sessionOpenedAtOf(other)).toBeGreaterThan(0);
    expect(sessionOpenedAtOf(thread)).toBe(second);
  });

  it('中文名与长名在 300px 容器下走截断（短名不截）', () => {
    expect(displayWidth('ab')).toBe(2);
    expect(displayWidth('季度')).toBe(4);
    expect(shouldClip('a.md')).toBe(false);
    expect(shouldClip('季度')).toBe(false);
    // 300px / 13px 字号 ≈ 22 个全角位：中文名按 2 计，超过预算才截
    const longName = '季度预算汇总表（华东大区含子公司的合并口径）.md';
    expect(displayWidth(longName)).toBeGreaterThan(TREE_CLIP_BUDGET);
    expect(shouldClip(longName)).toBe(true);
    const tree = buildFileTree([{ path: longName }], [], 0);
    expect(tree[0].clipped).toBe(true);
    expect(tree[0].label).toBe(longName);
  });
});
