/**
 * 收尾卡「已自动执行 N 项操作」每一项怎么显示、怎么撤（写文件总板 v1.2 Q7-1；第二轮多审 hy4fh P1-1 回修）。
 * 纯函数单测：不挂组件，只钉「哪种项画撤回按钮、哪种不画、悬停说明说什么」。
 */
import { describe, expect, it } from 'vitest';
import { autoDoneView, stripLedgerTail } from './autoDoneCard';

const VERBS = { write_file: '写文件', edit_file: '改文件', save_memory: '存记忆', create_task: '建任务' };

describe('收尾卡每一项怎么显示、怎么撤', () => {
  it('摘要去掉账本尾段：存记忆的「（记录 #id）」与写文件的「（文件 路径#vN）」都不上屏', () => {
    expect(stripLedgerTail('已写入 a.md（第 3 版，旧内容已留底）（文件 a.md#v3）')).toBe('已写入 a.md（第 3 版，旧内容已留底）');
    expect(stripLedgerTail('已记住一件事（记录 #501）')).toBe('已记住一件事');
    expect(stripLedgerTail('改了 notes/b.md（文件 notes/b.md#v12）')).toBe('改了 notes/b.md');
    expect(stripLedgerTail(undefined)).toBe('');
    expect(stripLedgerTail('正文里提到（文件 两个字）不算尾段')).toBe('正文里提到（文件 两个字）不算尾段');
  });

  it('覆盖已有文件的写 / 改：画撤回按钮，说明是恢复成改之前那一版', () => {
    const v = autoDoneView({ id: '12', toolName: 'edit_file', undo: 'restore', path: 'a.md' }, VERBS);
    expect(v).toMatchObject({ verb: '改文件', stuck: false, undo: 'restore', note: '' });
    expect(v.tooltip).toContain('恢复成改之前的那一版');
  });

  it('新建文件的写：画撤回按钮，说明是拿掉这个文件', () => {
    const v = autoDoneView({ id: '13', toolName: 'write_file', undo: 'remove', path: 'b.md' }, VERBS);
    expect(v).toMatchObject({ verb: '写文件', stuck: false, undo: 'remove' });
    expect(v.tooltip).toContain('拿掉这次新建的文件');
  });

  it('同一文件后面又改过：不画撤回按钮，行尾写「后面又被改过」，悬停给整句原因', () => {
    const v = autoDoneView(
      { id: '11', toolName: 'write_file', undo: 'none', reasonCode: 'superseded', reason: '这个文件在后面又被改过，不能只撤这一条；要退回请在文件栏的「历史版本」里挑一版恢复' },
      VERBS
    );
    expect(v.stuck).toBe(true);
    expect(v.note).toBe('后面又被改过');
    expect(v.tooltip).toContain('「历史版本」');
  });

  it('老形状（存记忆 / 建任务，不带 undo）：撤回说明一字不变', () => {
    expect(autoDoneView({ id: '1', toolName: 'save_memory' }, VERBS)).toMatchObject({
      verb: '存记忆',
      stuck: false,
      undo: 'task',
      tooltip: '撤销这条记忆：记忆页同步删除，审计页留「已撤回」记录'
    });
    expect(autoDoneView({ id: '2', toolName: 'create_task' }, VERBS).tooltip).toBe(
      '撤销这个任务草稿：草稿删除（已发布的不能撤），审计页留「已撤回」记录'
    );
  });

  it('动词表没登记的工具：英文直出（空格代替下划线），不空白', () => {
    expect(autoDoneView({ id: '3', toolName: 'some_new_tool' }, VERBS).verb).toBe('some new tool');
  });
});
