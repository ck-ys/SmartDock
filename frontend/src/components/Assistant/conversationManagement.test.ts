import { describe, expect, it } from 'vitest';
import type { AssistantConversation } from '@/api/smartdock/assistant';
import {
  ARCHIVE_FILTER_ALL,
  ARCHIVE_FILTER_NONE,
  archiveEmptyText,
  archiveFilterFolderId,
  archiveFolderFilterValue,
  archiveMetaText,
  archiveProjectLabel,
  batchDeleteConfirm,
  canUseConversationManage,
  deleteAllArchivedConfirm,
  deleteConversationConfirm,
  filterArchiveRows,
  isArchiveUnassigned,
  pruneArchiveSelection,
  sortArchiveRows,
  toggleArchiveSelection
} from './conversationManagement';

const conv = (over: Partial<AssistantConversation> & { id: number | string }): AssistantConversation => ({
  id: over.id,
  threadId: `t-${over.id}`,
  title: `会话 ${over.id}`,
  lastMessageTime: '2026-12-01 10:00:00',
  status: 'ARCHIVED',
  ...over
});

describe('Q6 归档管理页纯逻辑', () => {
  it('项目标签：项目名 / 未知项目兜底 / 未归项目 / folderTask 标记', () => {
    const names = { '12': '会议纪要' };
    expect(archiveProjectLabel(conv({ id: 1, folderId: 12 }), names)).toBe('会议纪要');
    expect(archiveProjectLabel(conv({ id: 2, folderId: 34 }), names)).toBe('未命名项目');
    expect(archiveProjectLabel(conv({ id: 3, folderId: null }), names)).toBe('未归项目');
    expect(archiveProjectLabel(conv({ id: 4, folderId: null, folderTask: '1' }), names)).toBe('项目');
    expect(isArchiveUnassigned(conv({ id: 5, folderId: null }))).toBe(true);
    expect(isArchiveUnassigned(conv({ id: 6, folderId: null, folderTask: '1' }))).toBe(false);
    expect(isArchiveUnassigned(conv({ id: 7, folderId: 12 }))).toBe(false);
  });

  it('行副标题写项目 + 归档日期（优先 archivedAt，缺省回退 lastMessageTime）', () => {
    const names = { '12': '会议纪要' };
    expect(archiveMetaText(conv({ id: 1, folderId: 12, archivedAt: '2026-12-20 09:00:00' }), names)).toBe(
      '会议纪要 · 归档于 12-20'
    );
    expect(archiveMetaText(conv({ id: 2, folderId: null, archivedAt: '2026-12-15 09:00:00' }), names)).toBe(
      '未归项目 · 归档于 12-15'
    );
    expect(
      archiveMetaText(conv({ id: 3, folderId: null, lastMessageTime: '2026-12-12 08:00:00' }), names)
    ).toBe('未归项目 · 归档于 12-12');
  });

  it('项目筛选取值编解码与过滤：全部 / 指定项目 / 未归项目', () => {
    expect(archiveFilterFolderId(ARCHIVE_FILTER_ALL)).toBeNull();
    expect(archiveFilterFolderId(ARCHIVE_FILTER_NONE)).toBeNull();
    expect(archiveFolderFilterValue(12)).toBe('folder:12');
    expect(archiveFilterFolderId(archiveFolderFilterValue(12))).toBe('12');

    const rows = [
      conv({ id: 1, folderId: 12 }),
      conv({ id: 2, folderId: 34 }),
      conv({ id: 3, folderId: null }),
      conv({ id: 4, folderId: null, folderTask: '1' })
    ];
    expect(filterArchiveRows(rows, ARCHIVE_FILTER_ALL).map((r) => r.id)).toEqual([1, 2, 3, 4]);
    expect(filterArchiveRows(rows, archiveFolderFilterValue(12)).map((r) => r.id)).toEqual([1]);
    expect(filterArchiveRows(rows, ARCHIVE_FILTER_NONE).map((r) => r.id)).toEqual([3]);
  });

  it('按归档时间排序：最近归档倒序 / 最早归档正序；不改原数组；缺 archivedAt 回退 lastMessageTime', () => {
    const rows = [
      conv({ id: 1, archivedAt: '2026-12-18 09:00:00' }),
      conv({ id: 2, archivedAt: '2026-12-20 09:00:00' }),
      conv({ id: 3, lastMessageTime: '2026-12-15 09:00:00' })
    ];
    expect(sortArchiveRows(rows, 'archivedDesc').map((r) => r.id)).toEqual([2, 1, 3]);
    expect(sortArchiveRows(rows, 'archivedAsc').map((r) => r.id)).toEqual([3, 1, 2]);
    expect(rows.map((r) => r.id)).toEqual([1, 2, 3]);
  });

  it('多选开关与裁剪：按字符串 id 增删，只保留当前可见行', () => {
    expect(toggleArchiveSelection([], 1)).toEqual(['1']);
    expect(toggleArchiveSelection(['1'], 1)).toEqual([]);
    expect(toggleArchiveSelection(['1'], 2)).toEqual(['1', '2']);
    expect(pruneArchiveSelection(['1', '2', '3'], [{ id: 1 }, { id: 3 }])).toEqual(['1', '3']);
  });

  it('确认文案：单条写清标题，批量与全部写清条数；归档可恢复、删除不可恢复分开说清', () => {
    const one = deleteConversationConfirm('年度复盘会议纪要');
    expect(one.title).toBe('删除会话');
    expect(one.confirmButtonText).toBe('删除');
    expect(one.message).toContain('年度复盘会议纪要');
    expect(one.message).toContain('删除后不可恢复');
    expect(one.message).toContain('可随时恢复');
    expect(deleteConversationConfirm('   ').message).toContain('未命名会话');

    const batch = batchDeleteConfirm(3);
    expect(batch.message).toContain('3 个会话');
    expect(batch.message).toContain('删除后不可恢复');

    const all = deleteAllArchivedConfirm(12);
    expect(all.title).toBe('删除全部已归档');
    expect(all.confirmButtonText).toBe('删除全部');
    expect(all.message).toContain('12 个会话');
    expect(all.message).toContain('只删归档区里的会话');
    expect(all.message).toContain('正在进行的会话不受影响');
  });

  it('空态文案区分搜索 / 筛选 / 没有任何归档', () => {
    expect(archiveEmptyText('  周报 ', ARCHIVE_FILTER_ALL)).toBe('没有匹配「周报」的已归档会话');
    expect(archiveEmptyText('', archiveFolderFilterValue(12))).toBe('这个筛选下没有已归档的会话');
    expect(archiveEmptyText('', ARCHIVE_FILTER_ALL)).toBe('还没有已归档的会话');
  });

  it('契约 P2-4 权限组合：只 workspace 不放行；含 assistant:use 或超管放行', () => {
    expect(canUseConversationManage(['agentws:workspace:use'])).toBe(false);
    expect(canUseConversationManage(['agentws:workspace:use', 'smartdock:assistant:use'])).toBe(true);
    expect(canUseConversationManage(['smartdock:assistant:use'])).toBe(true);
    expect(canUseConversationManage(['*:*:*'])).toBe(true);
    expect(canUseConversationManage([])).toBe(false);
    expect(canUseConversationManage(null)).toBe(false);
  });
});
