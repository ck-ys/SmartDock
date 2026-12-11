import { describe, expect, it } from 'vitest';
import { collectTurnFiles, lineDiff, sumDiffs, toDiffView, TURN_FILE_TOOLS } from './turnFiles';

/**
 * 本轮文件改动（2026-12-11 文件改动摘要拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1）。
 * 纯函数：归组不重复、取最早版本当基线、行差只算真实增删；算不了就 null，不编数字。
 */
function step(
  name: string,
  result: unknown,
  status = 'ok',
  argsText = ''
): { name: string; status: string; resultFull: string; brief: string; argsText: string } {
  return { name, status, resultFull: typeof result === 'string' ? result : JSON.stringify(result), brief: '', argsText };
}

function write(path: string, version?: number, extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { ok: true, path, version, bytes: 100, lines: 10, ...extra };
}

describe('collectTurnFiles 归组', () => {
  it('没有写文件步骤时返回空，不画空卡', () => {
    expect(collectTurnFiles([])).toEqual({ files: [], failed: 0 });
    expect(collectTurnFiles(undefined)).toEqual({ files: [], failed: 0 });
  });

  it('认三类写文件工具，别的不算；失败步骤计入 failed 但不算改动', () => {
    const { files, failed } = collectTurnFiles([
      step('read_file', write('notes/a.md', 1)),
      step('write_file', write('notes/a.md', 2)),
      step('edit_file', write('notes/b.md', 3)),
      step('doc_toolbox', write('out/report.xlsx', 1, { lines: 0 })),
      step('write_file', '{"ok":false,"message":"磁盘满了"}', 'err')
    ]);
    expect(TURN_FILE_TOOLS).toEqual(['write_file', 'edit_file', 'doc_toolbox']);
    expect(files.map((f) => f.path)).toEqual(['notes/a.md', 'notes/b.md', 'out/report.xlsx']);
    expect(failed).toBe(1);
  });

  it('同一路径写多次只留一条：第一次当基线，最后一次给大小，writes 计次数', () => {
    const { files } = collectTurnFiles([
      step('write_file', write('notes/a.md', 2, { lines: 10 })),
      step('edit_file', write('notes/a.md', 3, { lines: 12 })),
      step('edit_file', write('notes/a.md', 4, { lines: 14 }))
    ]);
    expect(files).toHaveLength(1);
    expect(files[0].writes).toBe(3);
    expect(files[0].first.version).toBe(2);
    expect(files[0].last.version).toBe(4);
    expect(files[0].last.lines).toBe(14);
  });

  it('新建 / 已有 / 版本未知三态分开，不拿 1 当默认', () => {
    const { files } = collectTurnFiles([
      step('write_file', write('new.md', 1)),
      step('write_file', write('old.md', 5)),
      step('write_file', { ok: true, path: 'unknown.md' })
    ]);
    const by = Object.fromEntries(files.map((f) => [f.path, f.created]));
    expect(by).toEqual({ 'new.md': true, 'old.md': false, 'unknown.md': null });
  });

  it('版本倒退（HITL 续跑把旧步骤追加到尾部）：first 换小版、last 留大版、created 跟着重算', () => {
    const { files } = collectTurnFiles([step('write_file', write('a.md', 3)), step('edit_file', write('a.md', 2))]);
    expect(files[0].first.version).toBe(2);
    expect(files[0].last.version).toBe(3);
    expect(files[0].created).toBe(false);
    expect(files[0].writes).toBe(2);

    const created = collectTurnFiles([step('write_file', write('b.md', 2)), step('edit_file', write('b.md', 1))]).files[0];
    expect(created.first.version).toBe(1);
    expect(created.last.version).toBe(2);
    expect(created.created).toBe(true);
  });

  it('结果可能是再包一层的 JSON 字符串（历史回放），也要认得出来', () => {
    const { files } = collectTurnFiles([step('write_file', JSON.stringify(JSON.stringify(write('notes/a.md', 2))))]);
    expect(files).toHaveLength(1);
    expect(files[0].path).toBe('notes/a.md');
  });

  it('历史回放 brief 被截断（前 120 字）：已完整出现的字段照样认，没出现的字段不编', () => {
    const full = '{"ok":true,"path":"notes/a.md","name":"a.md","version":2,"bytes":100,"lines":10';
    const { files } = collectTurnFiles([step('write_file', full)]);
    expect(files).toHaveLength(1);
    expect(files[0].path).toBe('notes/a.md');
    expect(files[0].first.version).toBe(2);
    expect(files[0].last.bytes).toBe(100);
    expect(files[0].created).toBe(false);

    const cutBeforeVersion = '{"ok":true,"path":"notes/a.md","name":"a.md","version":';
    const second = collectTurnFiles([step('write_file', cutBeforeVersion)]).files[0];
    expect(second.path).toBe('notes/a.md');
    expect(second.first.version).toBeUndefined();
    expect(second.created).toBeNull();

    expect(collectTurnFiles([step('write_file', '{"ok":false,"path":"x.md"}')]).files).toEqual([]);
    expect(collectTurnFiles([step('write_file', '写入完成：notes/a.md')]).files).toEqual([]);
  });

  it('失败步骤即使返回了 ok:true 形状也不算改动（状态优先）', () => {
    const { files, failed } = collectTurnFiles([step('edit_file', write('notes/a.md', 2), 'err'), step('write_file', '', 'run')]);
    expect(files).toEqual([]);
    expect(failed).toBe(1);
  });

  it('文档工具箱的只读动作失败不算「写入失败」，写动作失败才算', () => {
    const readFail = collectTurnFiles([
      step('doc_toolbox', { ok: false, message: '读不了' }, 'err', '{"action":"read_text","source":"a.pdf"}')
    ]);
    expect(readFail.failed).toBe(0);
    const writeFail = collectTurnFiles([
      step('doc_toolbox', { ok: false, message: '写不了' }, 'err', '{"action":"replace_text","source":"a.docx"}')
    ]);
    expect(writeFail.failed).toBe(1);
  });
});

describe('lineDiff 行差', () => {
  it('完全相同（含 CRLF 与末尾换行差异）算 0 增 0 删', () => {
    expect(lineDiff('a\nb\nc\n', 'a\r\nb\r\nc')).toEqual({ added: 0, removed: 0, capped: false });
  });

  it('空文件写入 = 全部新增；清空 = 全部删除', () => {
    expect(lineDiff('', 'a\nb\n')).toEqual({ added: 2, removed: 0, capped: false });
    expect(lineDiff('a\nb\n', '')).toEqual({ added: 0, removed: 2, capped: false });
  });

  it('只改中间两行：头尾相同的不算增删', () => {
    const oldText = ['# 周报', '第一段', '旧内容 1', '旧内容 2', '结尾', ''].join('\n');
    const newText = ['# 周报', '第一段', '新内容 1', '新内容 2', '新增一行', '结尾', ''].join('\n');
    expect(lineDiff(oldText, newText)).toEqual({ added: 3, removed: 2, capped: false });
  });

  it('重复行按出现次数算，不把移动过的行重复计数', () => {
    expect(lineDiff('a\nb\na\n', 'a\na\nb\n')).toEqual({ added: 1, removed: 1, capped: false });
  });

  it('大文件超过上限时不逐行比，返回 capped 和 null（不编数字）', () => {
    const many = Array.from({ length: 3001 }, (_, i) => `line ${i}`).join('\n');
    expect(lineDiff(many, many + '\ntail')).toEqual({ added: null, removed: null, capped: true });
  });

  it('字符总量超上限时连行都不切，直接判 capped', () => {
    expect(lineDiff('x'.repeat(1_500_001), 'y')).toEqual({ added: null, removed: null, capped: true });
  });
});

describe('sumDiffs 合计', () => {
  it('只合计有数字的，null 单独计数，不把算不出的当 0', () => {
    expect(sumDiffs([{ added: 3, removed: 1 }, { added: null, removed: null }, { added: 2, removed: 0 }])).toEqual({
      added: 5,
      removed: 1,
      unknown: 1
    });
  });
});

describe('toDiffView 状态映射', () => {
  it('capped 不冒充 ok：转成 na 并给「大文件未逐行比」', () => {
    expect(toDiffView({ added: null, removed: null, capped: true })).toEqual({
      status: 'na',
      note: '大文件（超过 3000 行或字符上限），未逐行比'
    });
  });

  it('有真实数字才转 ok', () => {
    expect(toDiffView({ added: 5, removed: 1, capped: false })).toEqual({
      status: 'ok',
      diff: { added: 5, removed: 1, capped: false }
    });
  });
});
