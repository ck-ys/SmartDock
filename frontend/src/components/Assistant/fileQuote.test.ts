import { describe, expect, it } from 'vitest';
import {
  composeSendTextWithQuotes,
  formatFileQuote,
  removeFileQuoteAt,
  upsertFileQuote
} from './fileQuote';

/**
 * 文件行「引用」纯函数（答案区板 Q5-1）：复用现有选区引用格式 `引用：「…」`；
 * 引用条只带路径（+ 可选版本），发送时拼到消息前面，不把整篇文件塞进去。
 */
describe('fileQuote 引用格式与发送拼接', () => {
  it('单条引用格式复用「引用：「…」」；带版本号时写在路径后', () => {
    expect(formatFileQuote({ path: 'notes/weekly-report.md', version: 3 })).toBe(
      '引用：「文件 notes/weekly-report.md（第 3 版）」'
    );
    expect(formatFileQuote({ path: 'plan.md' })).toBe('引用：「文件 plan.md」');
    expect(formatFileQuote({ path: 'plan.md', version: null })).toBe('引用：「文件 plan.md」');
  });

  it('发送时引用行在前、正文在后；无引用时不改正文；空正文也能单独发引用', () => {
    const q = [{ path: 'notes/weekly-report.md', version: 3 }];
    expect(composeSendTextWithQuotes('帮我改一下第 20 行', q)).toBe(
      '引用：「文件 notes/weekly-report.md（第 3 版）」\n帮我改一下第 20 行'
    );
    expect(composeSendTextWithQuotes('原文', [])).toBe('原文');
    expect(composeSendTextWithQuotes('', q)).toBe('引用：「文件 notes/weekly-report.md（第 3 版）」');
    expect(composeSendTextWithQuotes('', [])).toBe('');
  });

  it('多条引用按添加顺序各占一行', () => {
    const out = composeSendTextWithQuotes('一起看下', [
      { path: 'a.md', version: 1 },
      { path: 'b.md', version: 2 }
    ]);
    expect(out.split('\n')).toEqual([
      '引用：「文件 a.md（第 1 版）」',
      '引用：「文件 b.md（第 2 版）」',
      '一起看下'
    ]);
  });

  it('同一路径重复引用更新版本号不重复占条；不同路径追加；空路径忽略', () => {
    let list = upsertFileQuote([], { path: 'a.md', version: 1 });
    list = upsertFileQuote(list, { path: 'b.md', version: 2 });
    list = upsertFileQuote(list, { path: 'a.md', version: 3 });
    expect(list).toEqual([
      { path: 'a.md', version: 3 },
      { path: 'b.md', version: 2 }
    ]);
    expect(upsertFileQuote(list, { path: 'a.md', version: 3 })).toBe(list);
    expect(upsertFileQuote(list, { path: '' })).toBe(list);
    expect(upsertFileQuote([], { path: 'a.md' })).toEqual([{ path: 'a.md', version: null }]);
  });

  it('按序号移除引用；越界不报错返回原数组', () => {
    const list = [
      { path: 'a.md', version: 1 },
      { path: 'b.md', version: 2 }
    ];
    expect(removeFileQuoteAt(list, 0)).toEqual([{ path: 'b.md', version: 2 }]);
    expect(removeFileQuoteAt(list, 5)).toBe(list);
  });
});
