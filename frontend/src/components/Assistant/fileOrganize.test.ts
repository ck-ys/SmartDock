import { describe, expect, it } from 'vitest';
import { BusinessError } from '@/utils/businessError';
import {
  DELETE_CONFIRM_HINT,
  ORGANIZE_BUSY_TITLE,
  baseNameOf,
  descendantPaths,
  dirNameOf,
  formatTrashTime,
  isPathAffectedByDelete,
  isTrashExpired,
  organizeErrorMessage,
  renamedPath,
  trashExpiryText,
  trashRemainingDays,
  validateMoveTarget,
  validateNewFolderPath,
  validateRenameName
} from './fileOrganize';

/**
 * 会话文件整理纯函数（沙箱板 Q1-1，2026-12-17）：
 * 新建文件夹路径 / 重命名单段名 / 移动目标 / 回收站到期文案 / 操作错误归一。
 * 前端先拦下非法输入，不把明显不合法的请求发给后端。
 */
describe('新建文件夹路径校验', () => {
  it('合法的相对路径：允许中文、多级、去掉首尾空白与末尾斜杠', () => {
    expect(validateNewFolderPath('归档/2026')).toEqual({ ok: true, path: '归档/2026' });
    expect(validateNewFolderPath('  归档/2026/  ')).toEqual({ ok: true, path: '归档/2026' });
    expect(validateNewFolderPath('docs\\reports')).toEqual({ ok: true, path: 'docs/reports' });
  });

  it('空、绝对路径、带 .. 或 .、空目录名都拦下并给人话提示', () => {
    for (const bad of ['', '   ']) {
      const r = validateNewFolderPath(bad);
      expect(r.ok).toBe(false);
      if (r.ok === false) expect(r.message).toContain('请输入文件夹路径');
    }
    for (const bad of ['/etc', '\\root', 'C:/tmp', 'D:\\work']) {
      const r = validateNewFolderPath(bad);
      expect(r.ok, bad).toBe(false);
      if (r.ok === false) expect(r.message).toContain('相对路径');
    }
    for (const bad of ['..', '../x', 'a/../b', './x', 'a/./b']) {
      const r = validateNewFolderPath(bad);
      expect(r.ok, bad).toBe(false);
      if (r.ok === false) expect(r.message).toContain('.');
    }
    for (const bad of ['a//b', 'a//b/c']) {
      const r = validateNewFolderPath(bad);
      expect(r.ok, bad).toBe(false);
      if (r.ok === false) expect(r.message).toContain('空');
    }
  });
});

describe('重命名单段名边界', () => {
  it('单段名字合法（去掉首尾空白）', () => {
    expect(validateRenameName('周报.md')).toEqual({ ok: true, name: '周报.md' });
    expect(validateRenameName('  新名字.md ')).toEqual({ ok: true, name: '新名字.md' });
  });

  it('空名、带 / 或 \\、. / ..、含 .. 都拦下', () => {
    expect(validateRenameName('').ok).toBe(false);
    expect(validateRenameName('   ').ok).toBe(false);
    for (const bad of ['a/b', 'a\\b', '/a', 'a/']) {
      const r = validateRenameName(bad);
      expect(r.ok, bad).toBe(false);
      if (r.ok === false) expect(r.message).toContain('/');
    }
    for (const bad of ['.', '..', 'a..b', '..hidden']) {
      const r = validateRenameName(bad);
      expect(r.ok, bad).toBe(false);
      if (r.ok === false) expect(r.message).toContain('..');
    }
  });

  it('路径拼装：保留所在目录，根目录文件只剩新名字', () => {
    expect(renamedPath('notes/a.md', 'b.md')).toBe('notes/b.md');
    expect(renamedPath('a.md', 'b.md')).toBe('b.md');
    expect(baseNameOf('notes/a.md')).toBe('a.md');
    expect(baseNameOf('a.md')).toBe('a.md');
    expect(dirNameOf('notes/a.md')).toBe('notes');
    expect(dirNameOf('a.md')).toBe('');
  });
});

describe('移动目标校验', () => {
  it('移动到子目录；空串 = 会话根目录', () => {
    expect(validateMoveTarget('notes/a.md', '归档')).toEqual({ ok: true, targetDir: '归档', newPath: '归档/a.md' });
    expect(validateMoveTarget('notes/a.md', '')).toEqual({ ok: true, targetDir: '', newPath: 'a.md' });
    expect(validateMoveTarget('notes/a.md', '   ')).toEqual({ ok: true, targetDir: '', newPath: 'a.md' });
    expect(validateMoveTarget('notes', '归档/2026')).toEqual({
      ok: true,
      targetDir: '归档/2026',
      newPath: '归档/2026/notes'
    });
  });

  it('不能移进自己 / 自己的子目录；不能移到同一目录（空操作）', () => {
    for (const target of ['notes', 'notes/sub', 'notes/sub/deep']) {
      const r = validateMoveTarget('notes', target);
      expect(r.ok, target).toBe(false);
      if (r.ok === false) expect(r.message).toContain('自己');
    }
    const same = validateMoveTarget('notes/a.md', 'notes');
    expect(same.ok).toBe(false);
    if (same.ok === false) expect(same.message).toContain('已经在这个目录');
    expect(validateMoveTarget('notes', '').ok).toBe(false);
  });

  it('前缀相同的另一个目录不算子目录；非法目标路径同样拦下', () => {
    expect(validateMoveTarget('notes', 'notes2').ok).toBe(true);
    expect(validateMoveTarget('notes', 'notes2/a').ok).toBe(true);
    expect(validateMoveTarget('notes/a.md', '/abs').ok).toBe(false);
    expect(validateMoveTarget('notes/a.md', '../x').ok).toBe(false);
  });
});

describe('删除影响范围', () => {
  it('descendantPaths 只列真正在目录下的文件，不误伤同前缀目录', () => {
    const paths = ['notes/a.md', 'notes/sub/b.md', 'notes2/c.md', 'top.md'];
    expect(descendantPaths(paths, 'notes')).toEqual(['notes/a.md', 'notes/sub/b.md']);
    expect(descendantPaths(paths, 'notes/a.md')).toEqual([]);
    expect(descendantPaths(paths, '')).toEqual([]);
  });

  it('isPathAffectedByDelete：自身与子文件算，同前缀不算', () => {
    expect(isPathAffectedByDelete('notes/a.md', 'notes/a.md')).toBe(true);
    expect(isPathAffectedByDelete('notes/sub/b.md', 'notes')).toBe(true);
    expect(isPathAffectedByDelete('notes2/c.md', 'notes')).toBe(false);
    expect(isPathAffectedByDelete('notes', 'notes/a.md')).toBe(false);
  });
});

describe('回收站到期文案', () => {
  const NOW = Date.UTC(2026, 11, 17, 4, 0, 0);
  const DAY = 24 * 60 * 60 * 1000;

  it('剩余天数向上取整；过期返回 0 天', () => {
    expect(trashRemainingDays(NOW + 3 * DAY, NOW)).toBe(3);
    expect(trashRemainingDays(NOW + 2 * DAY + 1, NOW)).toBe(3);
    expect(trashRemainingDays(NOW + 1000, NOW)).toBe(1);
    expect(trashRemainingDays(NOW, NOW)).toBe(0);
    expect(trashRemainingDays(NOW - 1, NOW)).toBe(0);
  });

  it('过期判定与文案：剩余 N 天可恢复 / 已过期，不能恢复', () => {
    expect(isTrashExpired(NOW + 3 * DAY, NOW)).toBe(false);
    expect(isTrashExpired(NOW, NOW)).toBe(true);
    expect(isTrashExpired(NOW - 1, NOW)).toBe(true);
    expect(trashExpiryText(NOW + 3 * DAY, NOW)).toBe('还剩 3 天可恢复');
    expect(trashExpiryText(NOW + 1000, NOW)).toBe('还剩 1 天可恢复');
    expect(trashExpiryText(NOW - 1, NOW)).toBe('已过期，不能恢复');
  });

  it('删除 / 到期时间按北京时间展示', () => {
    // UTC 2026-12-17 16:30 = 北京时间 2026-12-18 00:30
    expect(formatTrashTime(Date.UTC(2026, 11, 17, 16, 30))).toBe('2026-12-18 00:30');
    expect(formatTrashTime(0)).toBe('—');
    expect(formatTrashTime(Number.NaN)).toBe('—');
  });
});

describe('操作错误归一', () => {
  it('后端 HTTP 错误：取 response.data.msg', () => {
    expect(
      organizeErrorMessage({ response: { status: 400, data: { msg: '同名文件或文件夹已存在' } } }, '操作失败')
    ).toBe('同名文件或文件夹已存在');
  });

  it('业务错误（BusinessError）：用它的 message（后端人话）', () => {
    const e = new BusinessError(400, '原位置已有同名文件，先改名或移走后再恢复');
    expect(organizeErrorMessage(e, '恢复失败')).toBe('原位置已有同名文件，先改名或移走后再恢复');
  });

  it('空白 msg、axios 英文、断网、空值：用兜底文案', () => {
    expect(organizeErrorMessage({ response: { data: { msg: '   ' } }, message: 'Request failed with status code 400' }, '保存失败')).toBe('保存失败');
    expect(organizeErrorMessage(new Error('Network Error'), '保存失败')).toBe('保存失败');
    expect(organizeErrorMessage(undefined, '保存失败')).toBe('保存失败');
    expect(organizeErrorMessage('boom', '保存失败')).toBe('保存失败');
  });
});

describe('常量文案', () => {
  it('运行中禁用 title 与删除确认文案与工单一致', () => {
    expect(ORGANIZE_BUSY_TITLE).toBe('助手正在运行，结束前不能整理文件');
    expect(DELETE_CONFIRM_HINT).toBe('移入回收站，30 天内可恢复');
  });
});
