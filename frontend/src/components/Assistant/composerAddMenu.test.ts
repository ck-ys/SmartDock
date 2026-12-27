import { describe, expect, it } from 'vitest';
import { conversationAddRows, fileAddRows } from './composerAddMenu';

/** Q10-14 + 面板「文件 / 会话」段候选整理纯函数 */
describe('composerAddMenu · + 面板文件/会话候选（Q10-14）', () => {
  it('文件：去重、按相对路径排序、最多 10 条；label 取文件名（最后一段），空路径忽略', () => {
    const files = [
      { path: 'b/notes.md', version: 2 },
      { path: 'a.md', version: 1 },
      { path: ' b/notes.md ', version: 3 },
      { path: '' },
      { path: 'z.txt' },
      { path: 'c/1.txt' },
      { path: 'c/2.txt' },
      { path: 'c/3.txt' },
      { path: 'c/4.txt' },
      { path: 'c/5.txt' },
      { path: 'c/6.txt' },
      { path: 'c/7.txt' }
    ];
    const rows = fileAddRows(files);
    expect(rows).toHaveLength(10);
    expect(rows.map((r) => r.path)).toEqual([
      'a.md',
      'b/notes.md',
      'c/1.txt',
      'c/2.txt',
      'c/3.txt',
      'c/4.txt',
      'c/5.txt',
      'c/6.txt',
      'c/7.txt',
      'z.txt'
    ].slice(0, 10));
    expect(rows[0]).toMatchObject({ label: 'a.md', version: 1 });
    expect(rows[1]).toMatchObject({ label: 'notes.md', version: 2 });
    expect(fileAddRows([{ path: 'dir/sub/report.txt' }])[0]).toMatchObject({
      label: 'report.txt',
      path: 'dir/sub/report.txt',
      version: null
    });
  });

  it('会话：排除当前会话、按最近消息时间降序（同时间按创建时间降序/标题）、最多 8 条、缺标题兜底', () => {
    const list = [
      { id: 1, threadId: 't1', title: '旧会话', lastMessageTime: '2026-12-20 10:00:00', createTime: '2026-12-01 10:00:00' },
      { id: 2, threadId: 't2', title: '最新会话', lastMessageTime: '2026-12-27 09:00:00', createTime: '2026-12-02 10:00:00' },
      { id: 3, threadId: 'cur', title: '当前会话', lastMessageTime: '2026-12-27 12:00:00', createTime: '2026-12-03 10:00:00' },
      { id: 4, threadId: 't3', title: null, lastMessageTime: '2026-12-27 09:00:00', createTime: '2026-12-04 10:00:00' },
      { id: 5, threadId: '', title: '无会话号', lastMessageTime: '2026-12-27 12:00:00' }
    ];
    const rows = conversationAddRows(list, 'cur');
    expect(rows.map((r) => r.threadId)).toEqual(['t3', 't2', 't1']);
    expect(rows[0].title).toBe('未命名会话');
    expect(rows[1].title).toBe('最新会话');
    expect(rows[2].title).toBe('旧会话');
  });

  it('会话：同时间按创建时间新的在前；超过 8 条截断', () => {
    const list = Array.from({ length: 10 }, (_, i) => ({
      id: i + 1,
      threadId: `t${i + 1}`,
      title: `会话 ${i + 1}`,
      lastMessageTime: '2026-12-27 09:00:00',
      createTime: `2026-12-${String(10 + i).padStart(2, '0')} 10:00:00`
    }));
    const rows = conversationAddRows(list, 'cur');
    expect(rows).toHaveLength(8);
    expect(rows[0].threadId).toBe('t10');
    expect(rows.map((r) => r.threadId)).toEqual(['t10', 't9', 't8', 't7', 't6', 't5', 't4', 't3']);
  });
});
